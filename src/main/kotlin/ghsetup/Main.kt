package ghsetup

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.PrintHelpMessage
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.core.main
import com.github.ajalt.clikt.core.subcommands
import ghsetup.cli.AuthCommand
import com.github.ajalt.clikt.parameters.options.flag
import ghsetup.gh.GhLocator
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.path
import java.nio.file.Path
import java.util.Properties

object AppVersion {
    private val props = Properties().apply {
        AppVersion::class.java.getResourceAsStream("/ghsetup-version.properties")!!.use { load(it) }
    }
    val app: String = props.getProperty("app.version")
    val gh: String = props.getProperty("gh.version")
}

class Ghsetup : CliktCommand(name = "ghsetup") {
    override val invokeWithoutSubcommand = true
    override fun help(context: Context) = "Set up GitHub repos and orgs to the kaizen-inc standard."

    val standardFile: Path? by option("--standard", help = "Use this standard file instead of the built-in one")
        .path(mustExist = true, canBeDir = false)

    val version: Boolean by option("--version", help = "Show ghsetup and bundled gh versions").flag()

    override fun run() {
        if (version) {
            echo("ghsetup ${AppVersion.app}")
            val gh = GhLocator.locate(GhLocator.appHome())
            val p = ProcessBuilder(gh.toString(), "--version").redirectErrorStream(true).start()
            val first = p.inputStream.bufferedReader().readLine().orEmpty()
            p.waitFor()
            echo(first)
            throw ProgramResult(0)
        }
        if (currentContext.invokedSubcommand == null) throw PrintHelpMessage(currentContext)
    }
}

fun main(args: Array<String>) = Ghsetup().subcommands(AuthCommand()).main(args)
