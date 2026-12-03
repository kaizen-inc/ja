package ghsetup.gh

import java.nio.file.Path
import java.util.concurrent.CompletableFuture

data class ProcResult(val exitCode: Int, val stdout: String, val stderr: String)

interface ProcessExecutor {
    fun run(cmd: List<String>, stdin: String? = null, cwd: Path? = null): ProcResult
    /** Runs with the terminal attached (for interactive gh auth). */
    fun runInteractive(cmd: List<String>): Int
}

class SystemExecutor : ProcessExecutor {
    override fun run(cmd: List<String>, stdin: String?, cwd: Path?): ProcResult {
        val pb = ProcessBuilder(cmd)
        if (cwd != null) pb.directory(cwd.toFile())
        val p = pb.start()
        val out = CompletableFuture.supplyAsync { p.inputStream.readBytes().toString(Charsets.UTF_8) }
        val err = CompletableFuture.supplyAsync { p.errorStream.readBytes().toString(Charsets.UTF_8) }
        p.outputStream.use { os -> if (stdin != null) os.write(stdin.toByteArray(Charsets.UTF_8)) }
        val code = p.waitFor()
        return ProcResult(code, out.get(), err.get())
    }

    override fun runInteractive(cmd: List<String>): Int =
        ProcessBuilder(cmd).inheritIO().start().waitFor()
}
