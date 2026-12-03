import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.net.URI
import java.security.MessageDigest

plugins {
    kotlin("jvm") version "2.0.21"
    application
}

val ghVersion: String by project

repositories { mavenCentral() }

dependencies {
    implementation("com.github.ajalt.clikt:clikt:5.0.1")
    implementation(platform("com.fasterxml.jackson:jackson-bom:2.18.2"))
    implementation("com.fasterxml.jackson.module:jackson-module-kotlin")
    implementation("com.fasterxml.jackson.dataformat:jackson-dataformat-yaml")
    testImplementation(kotlin("test-junit5"))
    testImplementation(platform("org.junit:junit-bom:5.11.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }

application {
    mainClass.set("ghsetup.MainKt")
    applicationName = "ghsetup"
}

tasks.processResources {
    inputs.property("appVersion", project.version.toString())
    inputs.property("ghVersion", ghVersion)
    filesMatching("ghsetup-version.properties") {
        expand("appVersion" to project.version.toString(), "ghVersion" to ghVersion)
    }
}

tasks.test { useJUnitPlatform() }

// ---- Bundled gh -------------------------------------------------------------
// Downloads the pinned gh release for four platforms, verifies each archive against
// the release's checksums file, and lays the binaries out as gh/<platform>/gh[.exe].

val ghAssets = mapOf(
    "windows-amd64" to "gh_${ghVersion}_windows_amd64.zip",
    "darwin-amd64" to "gh_${ghVersion}_macOS_amd64.zip",
    "darwin-arm64" to "gh_${ghVersion}_macOS_arm64.zip",
    "linux-amd64" to "gh_${ghVersion}_linux_amd64.tar.gz",
)
val ghCache = layout.buildDirectory.dir("gh-cache")
val ghBundle = layout.buildDirectory.dir("gh-bundle")

fun sha256(f: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    f.inputStream().use { s ->
        val buf = ByteArray(1 shl 16)
        while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
}

fun download(url: String, to: File) {
    to.parentFile.mkdirs()
    val tmp = File(to.path + ".part")
    URI(url).toURL().openStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
    if (!tmp.renameTo(to)) { to.delete(); tmp.renameTo(to) }
}

val fetchGh by tasks.registering {
    group = "build"
    description = "Downloads and verifies the bundled gh $ghVersion binaries."
    inputs.property("ghVersion", ghVersion)
    outputs.dir(ghBundle)
    doLast {
        val base = "https://github.com/cli/cli/releases/download/v$ghVersion"
        val cache = ghCache.get().asFile
        val sumsFile = File(cache, "gh_${ghVersion}_checksums.txt")
        if (!sumsFile.exists()) download("$base/${sumsFile.name}", sumsFile)
        val sums = sumsFile.readLines().filter { it.isNotBlank() }
            .associate { line -> line.trim().split(Regex(" +")).let { it[1] to it[0] } }
        val bundle = ghBundle.get().asFile
        bundle.deleteRecursively()
        ghAssets.forEach { (platform, asset) ->
            val expected = sums[asset] ?: throw GradleException("gh release $ghVersion has no asset $asset")
            val file = File(cache, asset)
            if (!file.exists() || sha256(file) != expected) download("$base/$asset", file)
            val actual = sha256(file)
            if (actual != expected) throw GradleException("Checksum mismatch for $asset: expected $expected, got $actual")
            val tree = if (asset.endsWith(".zip")) zipTree(file) else tarTree(resources.gzip(file))
            copy {
                from(tree) { include("**/bin/gh", "**/bin/gh.exe") }
                eachFile { path = name }
                includeEmptyDirs = false
                into(File(bundle, "gh/$platform"))
            }
            if (platform == "linux-amd64") copy {
                from(tree) { include("**/LICENSE") }
                eachFile { path = name }
                includeEmptyDirs = false
                into(File(bundle, "gh"))
            }
        }
        ghAssets.keys.forEach { p ->
            val exe = File(bundle, "gh/$p/" + if (p.startsWith("windows")) "gh.exe" else "gh")
            if (!exe.exists()) throw GradleException("gh binary missing after extraction: $exe")
        }
        if (!File(bundle, "gh/LICENSE").exists()) throw GradleException("gh LICENSE missing after extraction")
    }
}

distributions {
    main {
        contents {
            from(fetchGh) {
                filesMatching("**/gh/*/gh") { permissions { unix("rwxr-xr-x") } }
            }
        }
    }
}

tasks.distTar {
    compression = Compression.GZIP
    archiveExtension.set("tgz")
}

val distSha256 by tasks.registering {
    group = "distribution"
    description = "Writes the .sha256 file next to the .tgz distribution."
    dependsOn(tasks.distTar)
    doLast {
        val tgz = tasks.distTar.get().archiveFile.get().asFile
        File(tgz.path + ".sha256").writeText("${sha256(tgz)}  ${tgz.name}\n")
    }
}

tasks.named<JavaExec>("run") {
    dependsOn(fetchGh)
    val os = System.getProperty("os.name").lowercase()
    val arch = if (System.getProperty("os.arch").lowercase() in setOf("aarch64", "arm64")) "arm64" else "amd64"
    val platform = when {
        os.startsWith("windows") -> "windows-amd64"
        os.startsWith("mac") -> "darwin-$arch"
        else -> "linux-amd64"
    }
    val exe = if (platform.startsWith("windows")) "gh.exe" else "gh"
    environment("GHSETUP_GH", ghBundle.get().file("gh/$platform/$exe").asFile.path)
}
