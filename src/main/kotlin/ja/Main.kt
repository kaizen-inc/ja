package ja

import ja.gh.GhApiException
import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.PrintHelpMessage
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.core.CliktError
import com.github.ajalt.clikt.core.parse
import com.github.ajalt.clikt.core.findOrSetObject
import com.github.ajalt.clikt.core.UsageError
import ja.cli.ApplyCommand
import ja.cli.PlanCommand
import ja.cli.VerifyCommand
import ja.config.ConfigException
import ja.gh.GhNotFoundException
import ja.gh.GitException
import ja.gh.ScopeException
import kotlin.system.exitProcess
import com.github.ajalt.clikt.core.subcommands
import ja.cli.AuthCommand
import com.github.ajalt.clikt.parameters.options.flag
import ja.gh.GhLocator
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.path
import java.nio.file.Path
import java.util.Properties

object AppVersion {
    private val props = Properties().apply {
        AppVersion::class.java.getResourceAsStream("/ja-version.properties")!!.use { load(it) }
    }
    val app: String = props.getProperty("app.version")
    val gh: String = props.getProperty("gh.version")
}

class Ja : CliktCommand(name = "ja") {
    override val invokeWithoutSubcommand = true
    override fun help(context: Context) = "Set up GitHub repos and orgs to the kaizen-inc standard."

    val standardFile: Path? by option("--standard", help = "Use this standard file instead of the built-in one")
        .path(mustExist = true, canBeDir = false)

    val version: Boolean by option("--version", help = "Show ja and bundled gh versions").flag()

    override fun run() {
        currentContext.findOrSetObject { ja.cli.RootOptions(standardFile) }
        if (version) {
            echo("ja ${AppVersion.app}")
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

fun buildCli() = Ja().subcommands(
    AuthCommand(), PlanCommand(), ApplyCommand(), VerifyCommand(), ja.cli.ImportCommand(), ja.cli.ExceptCommand(), ja.cli.CreateCommand(),
)

private fun signInProblem(e: GhApiException) =
    e.status == 401 || e.message.orEmpty().let { "auth login" in it || "not logged" in it.lowercase() }

/** Exit code for an error that escaped a command (see the design's exit-code table). */
fun exitCodeFor(e: Throwable): Int = when (e) {
    is ScopeException -> 3
    is GhApiException -> if (signInProblem(e)) 3 else 1
    is ConfigException, is GhNotFoundException, is GitException -> 2
    else -> 1
}

/** Runs the CLI and returns the exit code (see the design's exit-code table). */
fun runCli(args: Array<String>): Int {
    val cli = buildCli()
    return try {
        cli.parse(args)
        0
    } catch (e: CliktError) {
        cli.echoFormattedHelp(e)
        if (e is UsageError) 2 else e.statusCode
    } catch (e: ScopeException) {
        val s = e.missing.sorted().joinToString(",")
        System.err.println("ja: Missing token scopes: $s. Run: ja auth refresh -s $s")
        3
    } catch (e: ConfigException) {
        System.err.println("ja: ${e.message}"); 2
    } catch (e: GhNotFoundException) {
        System.err.println("ja: ${e.message}"); 2
    } catch (e: GitException) {
        System.err.println("ja: ${e.message}"); 2
    } catch (e: GhApiException) {
        System.err.println("ja: GitHub said: ${e.message}")
        if (signInProblem(e)) System.err.println("ja: Not signed in. Run: ja auth login")
        exitCodeFor(e)
    }
}

fun main(args: Array<String>) {
    exitProcess(runCli(args))
}
