package ghsetup.cli

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.core.requireObject
import com.github.ajalt.clikt.parameters.groups.OptionGroup
import com.github.ajalt.clikt.parameters.groups.provideDelegate
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.multiple
import com.github.ajalt.clikt.parameters.options.option
import ghsetup.areas.Areas
import ghsetup.config.Standard
import ghsetup.config.StandardLoader
import ghsetup.engine.Engine
import ghsetup.gh.GhClient
import ghsetup.model.DiffOptions
import ghsetup.model.Filter
import ghsetup.model.Plan
import ghsetup.model.PlanRenderer
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/** Options set on the root command, shared with subcommands. */
class RootOptions(val standardFile: Path?) {
    fun standard(): Standard = standardFile?.let { StandardLoader.fromFile(it) } ?: StandardLoader.builtIn()
}

class FilterOptions : OptionGroup("Filters") {
    val org by option("--org", help = "Only this org")
    val repo by option("--repo", help = "Only this repo (name, or org/name)")
    val area by option("--area", help = "Only this area, e.g. labels")

    fun filter(): Filter {
        val r = repo
        return if (r != null && r.contains('/')) Filter(r.substringBefore('/'), r.substringAfter('/'), area)
        else Filter(org, r, area)
    }
}

class DiffFlags : OptionGroup("Diff options") {
    val prune by option("--prune", help = "Delete items that exist on GitHub but not in the standard").flag()
    val rotate by option("--rotate", help = "Re-set this secret's value (repeatable)").multiple()
    fun options() = DiffOptions(prune, rotate.toSet())
}

abstract class EngineCommand(name: String) : CliktCommand(name) {
    protected val root by requireObject<RootOptions>()
    protected val filters by FilterOptions()
    protected fun engine(gh: GhClient = GhFactory.client()) = Engine(gh, root.standard(), Areas.all())

    protected fun printPlan(plan: Plan, gh: GhClient) {
        echo(PlanRenderer.text(plan))
        gh.rateRemaining()?.let { echo("API calls remaining: $it") }
    }
}

class PlanCommand : EngineCommand("plan") {
    override fun help(context: Context) = "Show how GitHub differs from the standard. Changes nothing."
    private val flags by DiffFlags()
    private val json by option("--json", help = "Print the plan as JSON").flag()

    override fun run() {
        val gh = GhFactory.client()
        val plan = engine(gh).plan(filters.filter(), flags.options())
        val out = Path.of("out").also { it.createDirectories() }
        val file = out.resolve("plan-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".json")
        file.writeText(PlanRenderer.json(plan))
        if (json) echo(PlanRenderer.json(plan)) else printPlan(plan, gh)
        echo("Plan saved to $file")
        throw ProgramResult(if (plan.actionable.isEmpty()) 0 else 1)
    }
}

class ApplyCommand : EngineCommand("apply") {
    override fun help(context: Context) = "Change GitHub to match the standard. Needs --yes."
    private val flags by DiffFlags()
    private val yes by option("--yes", help = "Confirm that the plan was reviewed").flag()

    override fun run() {
        if (!yes) {
            echo("Refusing to apply without --yes. Run plan first.", err = true)
            throw ProgramResult(2)
        }
        val gh = GhFactory.client()
        val e = engine(gh)
        val plan = e.plan(filters.filter(), flags.options())
        printPlan(plan, gh)
        if (plan.actionable.isEmpty()) { echo("Nothing to apply."); throw ProgramResult(0) }
        val results = e.apply(plan)
        echo(PlanRenderer.text(results))
        throw ProgramResult(if (results.all { it.ok }) 0 else 1)
    }
}

class VerifyCommand : EngineCommand("verify") {
    override fun help(context: Context) = "Re-read GitHub and confirm it matches the standard."
    override fun run() {
        val gh = GhFactory.client()
        val plan = engine(gh).plan(filters.filter())
        printPlan(plan, gh)
        throw ProgramResult(if (plan.actionable.isEmpty()) 0 else 1)
    }
}
