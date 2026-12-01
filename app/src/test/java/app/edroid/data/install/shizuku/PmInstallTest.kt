package app.edroid.data.install.shizuku

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PmInstallTest {

    @Test
    fun `success line parses as success`() {
        assertEquals(PmResult.Success, parsePmResult("Success\n"))
    }

    @Test
    fun `success amid other lines parses as success`() {
        assertEquals(PmResult.Success, parsePmResult("Performing Streamed Install\nSuccess\n"))
    }

    @Test
    fun `failure with message splits code and message`() {
        val output = "Failure [INSTALL_FAILED_UPDATE_INCOMPATIBLE: Existing package signatures do not match]"

        assertEquals(
            PmResult.Failure("INSTALL_FAILED_UPDATE_INCOMPATIBLE", "Existing package signatures do not match"),
            parsePmResult(output),
        )
    }

    @Test
    fun `failure without message has a null message`() {
        assertEquals(PmResult.Failure("INSTALL_FAILED_ABORTED", null), parsePmResult("Failure [INSTALL_FAILED_ABORTED]"))
    }

    @Test
    fun `empty output is an unknown failure`() {
        assertEquals(PmResult.Failure(PM_UNKNOWN_CODE, null), parsePmResult(""))
    }

    @Test
    fun `garbage output is an unknown failure carrying the text`() {
        assertEquals(PmResult.Failure(PM_UNKNOWN_CODE, "boom"), parsePmResult("  boom \n"))
    }

    @Test
    fun `bypass flag is absent before API 34`() {
        assertArrayEquals(arrayOf("install", "-S", "1234"), pmInstallArgs(1234L, 33))
    }

    @Test
    fun `bypass flag is present from API 34`() {
        assertArrayEquals(
            arrayOf("install", "-S", "1234", "--bypass-low-target-sdk-block"),
            pmInstallArgs(1234L, 34),
        )
    }
}
