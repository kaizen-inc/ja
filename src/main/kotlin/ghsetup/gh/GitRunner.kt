package ghsetup.gh

import java.nio.file.Path

/** Runs the system git in [dir]. Any failure throws [GitException] carrying git's stderr. */
class GitRunner(private val exec: ProcessExecutor, val dir: Path) {
    private fun git(vararg args: String, check: Boolean = true): ProcResult {
        val r = try {
            exec.run(listOf("git") + args, cwd = dir)
        } catch (e: java.io.IOException) {
            throw GitException("git is not installed or not on PATH: ${e.message}")
        }
        if (check && r.exitCode != 0) {
            throw GitException("git ${args.joinToString(" ")} failed: ${(r.stderr.ifBlank { r.stdout }).trim()}")
        }
        return r
    }

    fun isRepo(): Boolean =
        git("rev-parse", "--show-toplevel", check = false).let {
            it.exitCode == 0 && Path.of(it.stdout.trim()).toRealPath() == dir.toRealPath()
        }

    fun init(branch: String) { git("init", "-b", branch) }

    fun currentBranch(): String? =
        git("symbolic-ref", "--short", "-q", "HEAD", check = false).takeIf { it.exitCode == 0 }?.stdout?.trim()

    fun hasCommits(): Boolean = git("rev-parse", "--verify", "-q", "HEAD", check = false).exitCode == 0

    fun status(): List<String> =
        git("status", "--porcelain=v1", "-uall").stdout.lines().filter { it.length > 3 }.map { it.substring(3) }

    fun addAll() { git("add", "-A") }

    fun commit(message: String) {
        val email = git("config", "user.email", check = false).stdout.trim()
        if (email.isEmpty()) {
            git("-c", "user.name=ghsetup", "-c", "user.email=ghsetup@users.noreply.github.com", "commit", "-m", message)
        } else {
            git("commit", "-m", message)
        }
    }

    fun branch(name: String) {
        if (git("rev-parse", "--verify", "-q", "refs/heads/$name", check = false).exitCode != 0) git("branch", name)
    }

    fun remoteUrl(name: String = "origin"): String? =
        git("remote", "get-url", name, check = false).takeIf { it.exitCode == 0 }?.stdout?.trim()

    fun addRemote(name: String, url: String) { git("remote", "add", name, url) }

    /** Pushes with [credentials] git options (see [credentialArgs]) ahead of the push command. */
    fun push(remote: String, refs: List<String>, credentials: List<String> = emptyList()) {
        git(*(credentials + listOf("push", remote) + refs).toTypedArray())
    }

    companion object {
        /** git options that make the bundled gh the only credential helper, so a push uses ghsetup's sign-in. */
        fun credentialArgs(gh: Path): List<String> =
            listOf("-c", "credential.helper=", "-c", "credential.helper=!'${gh.toString().replace('\\', '/')}' auth git-credential")
    }
}
