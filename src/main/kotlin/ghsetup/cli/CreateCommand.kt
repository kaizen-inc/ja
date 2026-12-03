package ghsetup.cli

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.ProgramResult
import com.github.ajalt.clikt.core.requireObject
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.optional
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.types.path
import ghsetup.areas.Area
import ghsetup.areas.Areas
import ghsetup.areas.FilesArea
import ghsetup.areas.RepoInfo
import ghsetup.areas.asList
import ghsetup.config.ConfigException
import ghsetup.config.RepoExceptions
import ghsetup.config.Standard
import ghsetup.engine.Discovery
import ghsetup.engine.Engine
import ghsetup.gh.GhClient
import ghsetup.gh.GitRunner
import ghsetup.gh.SystemExecutor
import ghsetup.model.ApplyResult
import ghsetup.model.ChangeKind
import ghsetup.model.Filter
import ghsetup.model.Plan
import ghsetup.model.PlanRenderer
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.io.path.writeText

data class CreateOptions(
    val org: String = "kaizen-inc",
    val name: String? = null,
    val public: Boolean = false,
    val profile: String? = null,
    val yes: Boolean = false,
)

sealed interface CreateOutcome {
    data class NeedsConfirmation(val files: List<String>) : CreateOutcome
    data class Done(val url: String, val results: List<ApplyResult>, val verify: Plan) : CreateOutcome
}

private val repoName = Regex("^[A-Za-z0-9._-]{1,100}$")

/** Turns a local folder into a GitHub repo that meets the standard on its first push. */
fun createFromFolder(
    dir: Path, opts: CreateOptions, gh: GhClient, git: GitRunner, standard: Standard, areas: List<Area>,
    remoteUrlFor: (String, String) -> String = { o, n -> "https://github.com/$o/$n.git" },
    verifyClient: () -> GhClient = { gh },
): CreateOutcome {
    val org = standard.org(opts.org).name
    val name = opts.name ?: dir.toAbsolutePath().normalize().name
    if (!repoName.matches(name)) throw ConfigException("'$name' isn't a valid repo name; pass --name")
    val exceptions = opts.profile?.let { RepoExceptions(it, emptyMap(), Discovery.EXCEPTIONS_PATH) }
    val desired = standard.desiredForRepo(org, exceptions) // also rejects an unknown profile
    if (git.isRepo()) git.remoteUrl()?.let { throw ConfigException("already connected to $it; use plan/apply") }
    // An existing but empty repo is the one a failed earlier `create` made: resume onto it.
    val existing = gh.getOrNull("repos/$org/$name")?.let { Discovery.toRepoInfo(gh, org, it) }
    if (existing != null && !existing.empty) throw ConfigException("$org/$name already exists on GitHub; use plan/apply --repo $name")

    // 1. local repo and missing standard files (never overwrite)
    if (!git.isRepo()) git.init("develop")
    val info = RepoInfo(org, name, !opts.public, false, "develop", true, "")
    val files = FilesArea.renderAll(desired["files"], info).toMutableMap()
    exceptions?.let { files[Discovery.EXCEPTIONS_PATH] = it.toYaml() }
    for ((path, content) in files) {
        val f = dir.resolve(path)
        if (!f.exists()) { f.parent?.createDirectories(); f.writeText(content) }
    }

    // 2. commit only with confirmation
    val pending = git.status()
    if (pending.isNotEmpty()) {
        if (!opts.yes) return CreateOutcome.NeedsConfirmation(pending)
        val first = !git.hasCommits()
        git.addAll()
        git.commit(if (first) "chore: initial commit" else "chore: add standard repository files")
    }
    if (!git.hasCommits()) throw ConfigException("nothing to commit in $dir")
    git.branch("develop")

    // 3. GitHub repo, then push develop first so it becomes the default branch
    if (existing == null) {
        val r = gh.run(listOf("repo", "create", "$org/$name", if (opts.public) "--public" else "--private"))
        if (r.exitCode != 0) throw ConfigException("gh repo create failed: ${r.stderr.trim()}")
    }
    // Push to the URL first and add `origin` only after it worked, so a failed push can be re-run.
    val url = remoteUrlFor(org, name)
    val branches = asList(desired["branches"], "branches").map { it.toString() }.filter { it != "develop" }
    git.push(url, listOf("develop") + branches.map { "develop:refs/heads/$it" }, GitRunner.credentialArgs(gh.gh))
    git.addRemote("origin", url)

    // 4. apply the rest of the standard, then verify with a fresh client
    val plan = Engine(gh, standard, areas).plan(Filter(org, name))
    val results = Engine(gh, standard, areas).apply(plan)
    val verify = Engine(verifyClient(), standard, areas).plan(Filter(org, name))
    return CreateOutcome.Done("https://github.com/$org/$name", results, verify)
}

class CreateCommand : CliktCommand("create") {
    override fun help(context: Context) = "Create a GitHub repo from a local folder (empty or not) that meets the standard."
    private val root by requireObject<RootOptions>()
    private val dir by argument(help = "Folder (default: current)").path(mustExist = true, canBeFile = false).optional()
    private val org by option("--org", help = "Org (default kaizen-inc)").default("kaizen-inc")
    private val name by option("--name", help = "Repo name (default: folder name)")
    private val public by option("--public", help = "Make the repo public (default private)").flag()
    private val profile by option("--profile", help = "Profile, e.g. app")
    private val yes by option("--yes", help = "Commit the listed files without asking").flag()

    override fun run() {
        val folder = (dir ?: Path.of("")).toAbsolutePath().normalize()
        val gh = GhFactory.client()
        val out = createFromFolder(folder, CreateOptions(org, name, public, profile, yes), gh,
            GitRunner(SystemExecutor(), folder), root.standard(), Areas.all(), verifyClient = { GhFactory.client() })
        when (out) {
            is CreateOutcome.NeedsConfirmation -> {
                echo("These files will be committed:")
                out.files.forEach { echo("  $it") }
                echo("Re-run with --yes to commit these files.")
                throw ProgramResult(2)
            }
            is CreateOutcome.Done -> {
                echo("Created ${out.url}")
                if (out.results.isNotEmpty()) echo(PlanRenderer.text(out.results))
                echo(PlanRenderer.text(out.verify))
                val missingSecrets = out.results.filter { !it.ok && it.change.area == "secrets" }
                missingSecrets.forEach { echo("Secret needed: ${it.change.key} (${it.error})") }
                val left = out.verify.actionable.filterNot { it.area == "secrets" && it.kind == ChangeKind.CREATE }
                throw ProgramResult(if (left.isEmpty()) 0 else 1)
            }
        }
    }
}
