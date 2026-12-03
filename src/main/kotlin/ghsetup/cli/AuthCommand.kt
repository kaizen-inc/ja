package ghsetup.cli

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.multiple
import ghsetup.gh.GhClient
import ghsetup.gh.GhLocator
import ghsetup.gh.SystemExecutor

/** Builds a GhClient over the bundled gh. */
object GhFactory {
    fun client(): GhClient = GhClient(GhLocator.locate(GhLocator.appHome()), SystemExecutor())
}

class AuthCommand : CliktCommand(name = "auth") {
    override fun help(context: Context) = "Sign in to GitHub with the bundled gh (login, status, refresh)."
    override fun run() = Unit

    init {
        subcommands(Pass("login"), Pass("status"), Pass("refresh"))
    }

    private class Pass(private val sub: String) : CliktCommand(name = sub) {
        override val treatUnknownOptionsAsArgs = true
        override fun help(context: Context) = "Runs `gh auth $sub` with the bundled gh."
        val rest by argument().multiple()
        override fun run() {
            throw ProgramResult(GhFactory.client().passthrough(listOf("auth", sub) + rest))
        }
    }
}
