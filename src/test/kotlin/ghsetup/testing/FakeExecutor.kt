package ghsetup.testing

import ghsetup.gh.ProcResult
import ghsetup.gh.ProcessExecutor
import java.nio.file.Path

data class Call(val cmd: List<String>, val stdin: String?, val cwd: Path?)

/** A ProcessExecutor that answers from a handler and records every call. */
class FakeExecutor(private val handler: (Call) -> ProcResult) : ProcessExecutor {
    val calls = mutableListOf<Call>()

    override fun run(cmd: List<String>, stdin: String?, cwd: Path?): ProcResult {
        val call = Call(cmd, stdin, cwd)
        calls += call
        return handler(call)
    }

    override fun runInteractive(cmd: List<String>): Int {
        calls += Call(cmd, null, null)
        return handler(Call(cmd, null, null)).exitCode
    }

    companion object {
        fun always(result: ProcResult) = FakeExecutor { result }
        fun failing() = FakeExecutor { throw AssertionError("gh must not be called: ${it.cmd}") }
    }
}
