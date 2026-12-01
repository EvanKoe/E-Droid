package app.edroid.data.install.shizuku

import android.os.ParcelFileDescriptor
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/** Command that is run as the shell user. */
private const val PM_COMMAND = "pm"

/**
 * Shizuku user service running as shell (uid 2000). Pumps a pipe into the stdin of `pm install`
 * so the app can stream an APK without the file being readable by the shell user.
 *
 * Instantiated by name inside Shizuku's process; keep the no-arg constructor and the proguard rule.
 */
class ShellInstallService : IShellInstaller.Stub() {

    private var process: Process? = null
    private var pump: Thread? = null
    private var reader: Thread? = null
    private val output = StringBuffer()

    /** Stops the running process, if any, and ends the service process. */
    override fun destroy() {
        process?.destroyForcibly()
        exitProcess(0)
    }

    /** Starts `pm` with [pmArgs] and returns the write end of the pipe feeding its stdin. */
    @Synchronized
    override fun begin(pmArgs: Array<String>): ParcelFileDescriptor {
        check(process?.isAlive != true) { "An install is already running" }

        output.setLength(0)

        val started = ProcessBuilder(listOf(PM_COMMAND) + pmArgs).redirectErrorStream(true).start()
        val (readEnd, writeEnd) = ParcelFileDescriptor.createPipe().let { it[0] to it[1] }

        process = started
        pump = thread(name = "pm-stdin") {
            ParcelFileDescriptor.AutoCloseInputStream(readEnd).use { input ->
                started.outputStream.use { sink -> input.copyTo(sink) }
            }
        }
        reader = thread(name = "pm-output") {
            started.inputStream.bufferedReader().use { output.append(it.readText()) }
        }

        return writeEnd
    }

    /** Blocks until `pm` exits and returns its combined stdout and stderr. */
    override fun finish(): String {
        val running = checkNotNull(process) { "No install was started" }

        pump?.join()
        running.waitFor()
        reader?.join()

        return output.toString()
    }
}
