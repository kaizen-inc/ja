package ghsetup.gh

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createFile
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class GhLocatorTest {
    @Test fun `maps os and arch`() {
        assertEquals("windows-amd64", GhLocator.platformDir("Windows 11", "amd64"))
        assertEquals("darwin-arm64", GhLocator.platformDir("Mac OS X", "aarch64"))
        assertEquals("darwin-amd64", GhLocator.platformDir("Mac OS X", "x86_64"))
        assertEquals("linux-amd64", GhLocator.platformDir("Linux", "amd64"))
    }

    @Test fun `unsupported platform names the supported ones`() {
        val e = assertFailsWith<GhNotFoundException> { GhLocator.platformDir("Linux", "arm") }
        assertContains(e.message!!, "windows-amd64, darwin-amd64, darwin-arm64, linux-amd64")
    }

    @Test fun `env override wins`(@TempDir d: Path) {
        val gh = d.resolve("gh.exe").also { it.createFile() }
        assertEquals(gh, GhLocator.locate(null, mapOf("GHSETUP_GH" to gh.toString())))
    }

    @Test fun `bundled path under home`(@TempDir d: Path) {
        val gh = d.resolve("gh/linux-amd64/gh").also { it.parent.createDirectories(); it.createFile() }
        assertEquals(gh, GhLocator.locate(d, emptyMap(), "Linux", "amd64"))
    }

    @Test fun `missing bundle fails, never falls back to PATH`(@TempDir d: Path) {
        assertFailsWith<GhNotFoundException> { GhLocator.locate(d, emptyMap(), "Linux", "amd64") }
    }
}
