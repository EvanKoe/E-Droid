package app.edroid.ui.installer

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.edroid.EDroidApp
import app.edroid.data.github.ApkInfo
import app.edroid.data.github.readApkInfo
import app.edroid.data.install.installedVersionNameNow
import app.edroid.data.install.shizuku.PmResult
import app.edroid.data.install.shizuku.ShizukuInstaller
import app.edroid.data.install.shizuku.ShizukuStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** An APK the user picked, copied to the cache and read. */
data class PickedApk(
    val info: ApkInfo,
    val sizeBytes: Long,
    /** Version name of the same package already on the device, or null when it is not installed. */
    val installedVersionName: String?,
)

/** What the installer is doing with the picked APK. */
sealed interface Phase {
    /** Nothing running; either no APK is picked or it waits for Install. */
    data object Idle : Phase

    /** Copying the picked file and reading its manifest. */
    data object Reading : Phase

    /** Streaming the APK to the package manager; [progress] is 0..1. */
    data class Installing(val progress: Float) : Phase

    /** The package manager accepted the APK. */
    data object Done : Phase

    /** The picked file is unreadable or not an APK. */
    data object Invalid : Phase

    /** The package manager refused the install with [code], optionally explained by [message]. */
    data class Failed(val code: String, val message: String?) : Phase
}

/** What can still be done with the file the user picked, once its install succeeded. */
enum class SourceFile {
    /** Nothing to offer: no install finished yet, or the file's provider cannot delete it. */
    Unavailable,

    /** The install is done and the provider lets EDroid delete the file. */
    Deletable,

    /** The user had the file deleted. */
    Deleted,

    /** Deleting the file was attempted and refused. */
    DeleteFailed,
}

/** Immutable snapshot of everything the APK installer screen renders. */
data class ApkInstallerUiState(
    val shizuku: ShizukuStatus = ShizukuStatus.NotRunning,
    val picked: PickedApk? = null,
    val phase: Phase = Phase.Idle,
    val sourceFile: SourceFile = SourceFile.Unavailable,
)

/** Holds the APK installer state: the picked file, the Shizuku status and the running install. */
class ApkInstallerViewModel(
    private val shizukuInstaller: ShizukuInstaller,
    private val context: Context,
) : ViewModel() {

    private val picked = MutableStateFlow<PickedApk?>(null)
    private val phase = MutableStateFlow<Phase>(Phase.Idle)
    private val sourceFile = MutableStateFlow(SourceFile.Unavailable)
    private val _fileDeleted = Channel<Unit>(Channel.CONFLATED)

    /** Fires once each time the picked file is deleted, so the screen can confirm it without replaying on rotation. */
    val fileDeleted: Flow<Unit> = _fileDeleted.receiveAsFlow()
    private var job: Job? = null

    /** The document the picked APK was copied from, kept so it can be deleted after the install. */
    private var sourceUri: Uri? = null

    /** Single state stream the screen collects. */
    val uiState: StateFlow<ApkInstallerUiState> = combine(shizukuInstaller.status, picked, phase, sourceFile) { shizuku, pickedApk, current, source ->
        ApkInstallerUiState(shizuku, pickedApk, current, source)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), ApkInstallerUiState())

    /**
     * Copies the document at [uri] to the cache and reads its manifest; a newer pick supersedes a running one.
     */
    fun pick(uri: Uri) {
        if (phase.value is Phase.Installing) {
            return
        }

        job?.cancel()
        sourceUri = uri
        sourceFile.value = SourceFile.Unavailable
        phase.value = Phase.Reading
        job = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { copyAndRead(uri) }
                picked.value = result
                phase.value = if (result == null) Phase.Invalid else Phase.Idle
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Could not read $uri", e)
                picked.value = null
                phase.value = Phase.Invalid
            }
        }
    }

    /**
     * Installs the picked APK; ignored unless Shizuku is ready and no install is running.
     */
    fun install() {
        val apk = picked.value ?: return
        val current = phase.value

        if (shizukuInstaller.status.value != ShizukuStatus.Ready || current is Phase.Installing || current is Phase.Reading) {
            return
        }

        phase.value = Phase.Installing(0f)
        job = viewModelScope.launch {
            try {
                val result = shizukuInstaller.install(cacheFile()) { progress -> phase.update { if (it is Phase.Installing) Phase.Installing(progress) else it } }

                phase.value = when (result) {
                    PmResult.Success -> {
                        deleteCopy()

                        if (withContext(Dispatchers.IO) { canDeleteSource() }) {
                            sourceFile.value = SourceFile.Deletable
                        }

                        Phase.Done
                    }

                    is PmResult.Failure -> Phase.Failed(result.code, result.message)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Installing ${apk.info.packageName} failed", e)
                phase.value = Phase.Failed(UNKNOWN_CODE, e.message)
            }
        }
    }

    /**
     * Forgets the picked APK and deletes its cached copy; ignored while installing.
     */
    fun clear() {
        if (phase.value is Phase.Installing) {
            return
        }

        job?.cancel()
        picked.value = null
        sourceUri = null
        sourceFile.value = SourceFile.Unavailable
        phase.value = Phase.Idle
        viewModelScope.launch(Dispatchers.IO) { deleteCopy() }
    }

    /**
     * Deletes the file the installed APK was picked from; ignored unless that was offered.
     */
    fun deleteSource() {
        val uri = sourceUri ?: return

        if (sourceFile.value != SourceFile.Deletable && sourceFile.value != SourceFile.DeleteFailed) {
            return
        }

        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) {
                runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
                    .onFailure { Log.w(TAG, "Could not delete $uri", it) }
                    .getOrDefault(false)
            }

            sourceFile.value = if (deleted) SourceFile.Deleted else SourceFile.DeleteFailed

            if (deleted) {
                _fileDeleted.trySend(Unit)
            }
        }
    }

    /**
     * Whether the picked document's provider says it can be deleted. Runs on IO.
     */
    private fun canDeleteSource(): Boolean {
        val uri = sourceUri ?: return false

        return runCatching {
            context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use { cursor ->
                cursor.moveToFirst() && cursor.getInt(0) and DocumentsContract.Document.FLAG_SUPPORTS_DELETE != 0
            }
        }.getOrNull() ?: false
    }

    /**
     * Asks Shizuku for permission to run installs.
     */
    fun requestPermission() = shizukuInstaller.requestPermission()

    /**
     * Re-reads the Shizuku state, so installing or starting it is noticed when the screen resumes.
     */
    fun refreshShizuku() = shizukuInstaller.refresh()

    /**
     * Streams [uri] into the cache copy and parses it; null when it is not an APK. Runs on IO.
     */
    private suspend fun copyAndRead(uri: Uri): PickedApk? {
        val target = cacheFile()
        target.parentFile?.mkdirs()

        val input = context.contentResolver.openInputStream(uri) ?: return null
        input.use { source ->
            target.outputStream().use { sink ->
                val buffer = ByteArray(BUFFER_BYTES)

                while (true) {
                    val read = source.read(buffer)
                    if (read < 0) {
                        break
                    }

                    sink.write(buffer, 0, read)
                    currentCoroutineContext().ensureActive()
                }
            }
        }

        val info = context.readApkInfo(target)
        if (info == null) {
            target.delete()
            return null
        }

        return PickedApk(info, target.length(), context.installedVersionNameNow(info.packageName))
    }

    /**
     * The one cache file a picked APK is copied to; a new pick overwrites it.
     */
    private fun cacheFile() = File(File(context.cacheDir, CACHE_DIR), CACHE_FILE)

    /**
     * Removes the cached copy, if any.
     */
    private fun deleteCopy() {
        cacheFile().delete()
    }

    companion object {
        /** Log tag. */
        private const val TAG = "ApkInstallerViewModel"

        /** How long state flows stay hot after the last subscriber leaves. */
        private const val STOP_TIMEOUT_MS = 5_000L

        /** Chunk size, in bytes, used when copying the picked file. */
        private const val BUFFER_BYTES = 64 * 1024

        /** Cache sub-folder holding the picked APK. */
        private const val CACHE_DIR = "picked"

        /** Name of the cached copy. */
        private const val CACHE_FILE = "picked.apk"

        /** Code shown when the failure came from an exception, not from the package manager. */
        private const val UNKNOWN_CODE = "UNKNOWN"

        /** Builds the ViewModel from the application's container. */
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as EDroidApp
                ApkInstallerViewModel(app.container.shizukuInstaller, app)
            }
        }
    }
}
