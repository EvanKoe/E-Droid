package app.edroid.data.install.shizuku

/** First API level whose `pm install` knows [BYPASS_LOW_TARGET_SDK_FLAG]. */
private const val BYPASS_MIN_SDK = 34

/** Shell-only `pm install` flag that lifts the "built for an older version of Android" block. */
private const val BYPASS_LOW_TARGET_SDK_FLAG = "--bypass-low-target-sdk-block"

/** Code reported when `pm` output matches neither success nor the known failure shape. */
const val PM_UNKNOWN_CODE = "UNKNOWN"

/** Matches `Failure [INSTALL_FAILED_X]` and `Failure [INSTALL_FAILED_X: message]`. */
private val FAILURE_REGEX = Regex("""Failure\s*\[([A-Za-z0-9_]+)(?::\s*(.*))?]""")

/** Outcome of a `pm install` run. */
sealed interface PmResult {

    /** `pm` reported `Success`. */
    data object Success : PmResult

    /** `pm` refused the install; [code] is e.g. `INSTALL_FAILED_UPDATE_INCOMPATIBLE`. */
    data class Failure(val code: String, val message: String?) : PmResult
}

/** Builds the `pm` arguments that stream an APK of [sizeBytes] over stdin on API level [sdkInt]. */
fun pmInstallArgs(sizeBytes: Long, sdkInt: Int): Array<String> = buildList {
    add("install")
    add("-S")
    add(sizeBytes.toString())
    if (sdkInt >= BYPASS_MIN_SDK) add(BYPASS_LOW_TARGET_SDK_FLAG)
}.toTypedArray()

/** Parses the combined output of `pm install` into a [PmResult]. */
fun parsePmResult(output: String): PmResult {
    val lines = output.lines().map { it.trim() }

    if (lines.any { it == "Success" }) return PmResult.Success

    val match = lines.firstNotNullOfOrNull { FAILURE_REGEX.find(it) }
        ?: return PmResult.Failure(PM_UNKNOWN_CODE, output.trim().ifEmpty { null })

    return PmResult.Failure(match.groupValues[1], match.groupValues[2].trim().ifEmpty { null })
}
