package ghsetup.gh

import java.nio.file.Path
import java.nio.file.Paths
import kotlin.io.path.exists
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

/** Finds the gh binary bundled with ghsetup. Never falls back to a gh on PATH. */
object GhLocator {
    private val SUPPORTED = listOf("windows-amd64", "darwin-amd64", "darwin-arm64", "linux-amd64")

    fun platformDir(osName: String, osArch: String): String {
        val os = osName.lowercase()
        val osPart = when {
            os.startsWith("windows") -> "windows"
            os.startsWith("mac") || os.startsWith("darwin") -> "darwin"
            os.startsWith("linux") -> "linux"
            else -> null
        }
        val archPart = when (osArch.lowercase()) {
            "amd64", "x86_64" -> "amd64"
            "aarch64", "arm64" -> "arm64"
            else -> null
        }
        val dir = if (osPart != null && archPart != null) "$osPart-$archPart" else null
        if (dir == null || dir !in SUPPORTED) {
            throw GhNotFoundException(
                "Unsupported platform: $osName/$osArch. Bundled gh supports ${SUPPORTED.joinToString(", ")}."
            )
        }
        return dir
    }

    fun locate(
        home: Path?,
        env: Map<String, String> = System.getenv(),
        osName: String = System.getProperty("os.name"),
        osArch: String = System.getProperty("os.arch"),
    ): Path {
        env["GHSETUP_GH"]?.takeIf { it.isNotBlank() }?.let { override ->
            val p = Paths.get(override)
            if (!p.isRegularFile()) throw GhNotFoundException("GHSETUP_GH points at $override, which is not a file.")
            return p
        }
        val dir = platformDir(osName, osArch)
        if (home == null) {
            throw GhNotFoundException("Bundled gh not found: ghsetup is not running from its distribution folder. Set GHSETUP_GH for development.")
        }
        val windows = dir.startsWith("windows")
        val gh = home.resolve("gh").resolve(dir).resolve(if (windows) "gh.exe" else "gh")
        if (!gh.exists()) throw GhNotFoundException("Bundled gh not found at $gh. Reinstall ghsetup.")
        if (!windows) gh.toFile().let { if (!it.canExecute()) it.setExecutable(true, false) }
        return gh
    }

    /** The distribution folder (the parent of lib/) when running from an installed ghsetup, else null. */
    fun appHome(): Path? {
        val location = GhLocator::class.java.protectionDomain?.codeSource?.location ?: return null
        val jar = runCatching { Paths.get(location.toURI()) }.getOrNull() ?: return null
        val lib = jar.parent ?: return null
        return if (lib.name == "lib" && jar.name.endsWith(".jar")) lib.parent else null
    }
}
