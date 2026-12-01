package app.edroid.data.install.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import rikka.shizuku.Shizuku
import java.io.File
import java.io.FileInputStream
import kotlin.coroutines.resume

/** Package name of the Shizuku manager app. */
const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

/** Request code for [Shizuku.requestPermission]. */
private const val PERMISSION_REQUEST_CODE = 4101

/** Bumped when [ShellInstallService] changes so Shizuku restarts a stale service. */
private const val SERVICE_VERSION = 1

/** Stable user service tag; the class name is not stable under R8. */
private const val SERVICE_TAG = "installer"

/** Chunk size when streaming the APK into the pipe. */
private const val COPY_BUFFER_BYTES = 64 * 1024

/** How long to wait for Shizuku to start the user service. */
private const val BIND_TIMEOUT_MS = 15_000L

/** Code reported when the Shizuku side fails before `pm` produces output. */
private const val SHIZUKU_ERROR_CODE = "SHIZUKU_ERROR"

/** Whether Shizuku can be used by this app. */
sealed interface ShizukuStatus {

    /** The Shizuku app is not installed. */
    data object NotInstalled : ShizukuStatus

    /** Shizuku is installed but its service is not running. */
    data object NotRunning : ShizukuStatus

    /** The running Shizuku is too old (pre-v11). */
    data object Unsupported : ShizukuStatus

    /** Shizuku is running and this app has not been granted access yet. */
    data object PermissionNeeded : ShizukuStatus

    /** The user denied access with "don't ask again"; it must be re-enabled inside Shizuku. */
    data object PermissionDenied : ShizukuStatus

    /** Shizuku is running and access is granted. */
    data object Ready : ShizukuStatus
}

/**
 * Installs APKs as the shell user through a Shizuku user service running `pm install`,
 * the same path as `adb install`. Safe to construct on the main thread.
 */
class ShizukuInstaller(private val context: Context) {

    private val _status = MutableStateFlow(computeStatus())

    /** Current Shizuku availability; recomputed on binder, permission and [refresh] events. */
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    init {
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener { refresh() }
        Shizuku.addRequestPermissionResultListener { _, _ -> refresh() }
    }

    /** Recomputes [status]; call when the screen resumes. */
    fun refresh() {
        _status.value = computeStatus()
    }

    /** Asks Shizuku to show its permission prompt for this app. */
    fun requestPermission() {
        runCatching { Shizuku.requestPermission(PERMISSION_REQUEST_CODE) }
        refresh()
    }

    /** Streams [apk] into `pm install` and reports progress in 0..1; cancelling aborts the install. */
    suspend fun install(apk: File, onProgress: (Float) -> Unit): PmResult {
        val args = Shizuku.UserServiceArgs(ComponentName(context.packageName, ShellInstallService::class.java.name))
            .tag(SERVICE_TAG)
            .processNameSuffix(SERVICE_TAG)
            .daemon(false)
            .version(SERVICE_VERSION)
        var connection: ServiceConnection? = null

        return try {
            val (bound, service) = withTimeout(BIND_TIMEOUT_MS) { bind(args) }
            connection = bound

            val sink = service.begin(pmInstallArgs(apk.length(), Build.VERSION.SDK_INT))
            withContext(Dispatchers.IO) { pipe(apk, sink, onProgress) }

            parsePmResult(service.finish())
        } catch (e: RemoteException) {
            PmResult.Failure(SHIZUKU_ERROR_CODE, e.message)
        } catch (e: IllegalStateException) {
            PmResult.Failure(SHIZUKU_ERROR_CODE, e.message)
        } catch (e: SecurityException) {
            PmResult.Failure(SHIZUKU_ERROR_CODE, e.message)
        } finally {
            connection?.let { runCatching { Shizuku.unbindUserService(args, it, true) } }
        }
    }

    /** Binds the user service and suspends until it connects; returns the connection and its interface. */
    private suspend fun bind(args: Shizuku.UserServiceArgs): Pair<ServiceConnection, IShellInstaller> =
        suspendCancellableCoroutine { continuation ->
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                    if (continuation.isActive) continuation.resume(this to IShellInstaller.Stub.asInterface(binder))
                }

                override fun onServiceDisconnected(name: ComponentName) = Unit
            }

            Shizuku.bindUserService(args, connection)
            continuation.invokeOnCancellation { runCatching { Shizuku.unbindUserService(args, connection, true) } }
        }

    /** Copies [apk] into [sink] in chunks, honouring cancellation, and closes [sink] at the end. */
    private suspend fun pipe(apk: File, sink: ParcelFileDescriptor, onProgress: (Float) -> Unit) {
        val total = apk.length().coerceAtLeast(1L).toFloat()
        val buffer = ByteArray(COPY_BUFFER_BYTES)
        var copied = 0L

        ParcelFileDescriptor.AutoCloseOutputStream(sink).use { out ->
            FileInputStream(apk).use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break

                    out.write(buffer, 0, read)
                    copied += read
                    onProgress(copied / total)
                }
            }
        }
    }

    /** Derives the status from the Shizuku binder, version and permission state. */
    private fun computeStatus(): ShizukuStatus = runCatching {
        when {
            !Shizuku.pingBinder() -> if (isShizukuInstalled()) ShizukuStatus.NotRunning else ShizukuStatus.NotInstalled
            Shizuku.isPreV11() -> ShizukuStatus.Unsupported
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> ShizukuStatus.Ready
            Shizuku.shouldShowRequestPermissionRationale() -> ShizukuStatus.PermissionDenied
            else -> ShizukuStatus.PermissionNeeded
        }
    }.getOrElse { if (isShizukuInstalled()) ShizukuStatus.NotRunning else ShizukuStatus.NotInstalled }

    /** Whether the Shizuku manager app is installed. */
    private fun isShizukuInstalled(): Boolean =
        runCatching { context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0) }.isSuccess
}
