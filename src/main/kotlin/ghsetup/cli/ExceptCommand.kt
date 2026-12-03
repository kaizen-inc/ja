package ghsetup.cli

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.requireObject
import com.github.ajalt.clikt.parameters.arguments.argument
import com.github.ajalt.clikt.parameters.arguments.multiple
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.multiple
import com.github.ajalt.clikt.parameters.options.option
import ghsetup.config.ConfigException
import ghsetup.config.RepoExceptions
import ghsetup.config.Standard
import ghsetup.config.Yaml
import ghsetup.engine.Discovery
import ghsetup.engine.RepoFileWriter
import ghsetup.engine.WriteOutcome
import ghsetup.areas.Area
import ghsetup.areas.AreaContext
import ghsetup.areas.Areas
import ghsetup.areas.OrgInfo
import ghsetup.areas.RepoInfo
import ghsetup.areas.Scope
import ghsetup.gh.GhClient
import ghsetup.gh.Json
import ghsetup.gh.ProcessExecutor
import ghsetup.model.DiffOptions
import java.nio.file.Path

/** Applies `key.path=value` sets and removals to a repo's exceptions. Validates the result. */
@Suppress("UNCHECKED_CAST")
fun updateExceptions(
    current: RepoExceptions?, sets: List<String>, removes: List<String>,
    profile: String?, clearProfile: Boolean, standard: Standard,
    org: String = standard.orgs.keys.first(), areas: List<Area> = Areas.all(),
): RepoExceptions {
    val root = deepCopy(current?.sections ?: emptyMap()).toMutableMap()
    for (s in sets) {
        val eq = s.indexOf('=')
        if (eq <= 0) throw ConfigException("except: '$s' must look like key.path=value")
        val path = s.substring(0, eq).split('.')
        val value: Any? = Yaml.readValue(s.substring(eq + 1).ifEmpty { "\"\"" }, Any::class.java)
        var m = root
        for (seg in path.dropLast(1)) {
            val next = (m[seg] as? Map<String, Any?>)?.toMutableMap() ?: mutableMapOf()
            m[seg] = next; m = next
        }
        m[path.last()] = value
    }
    for (r in removes) removePath(root, r.split('.'))
    val p = when {
        clearProfile -> null
        profile != null -> profile.also {
            if (it !in standard.profiles) throw ConfigException("except: unknown profile '$it' (known: ${standard.profiles.keys.sorted().joinToString(", ")})")
        }
        else -> current?.profile
    }
    val out = RepoExceptions(p, root, Discovery.EXCEPTIONS_PATH)
    val parsed = RepoExceptions.parse(out.toYaml(), Discovery.EXCEPTIONS_PATH) // validates top-level keys
    dryRun(standard.desiredForRepo(org, parsed), areas.filter { it.scope == Scope.REPO && it.key in parsed.sections })
    return parsed
}

private object NoGh : ProcessExecutor {
    override fun run(cmd: List<String>, stdin: String?, cwd: Path?) = error("no GitHub calls while validating")
    override fun runInteractive(cmd: List<String>) = error("no GitHub calls while validating")
}

/** Runs each area's (pure) diff against empty live state, so nested key typos and wrong value types fail now, not in later plans. */
private fun dryRun(desired: Map<String, Any?>, areas: List<Area>) {
    val ctx = AreaContext(GhClient(Path.of("gh"), NoGh), OrgInfo("org", "team"),
        RepoInfo("org", "repo", false, false, "develop", false, ""))
    for (a in areas) {
        try {
            a.diff(ctx, desired[a.key], Json.createObjectNode(), DiffOptions())
        } catch (e: ConfigException) {
            throw e
        } catch (e: ClassCastException) {
            throw ConfigException("except: ${a.key}: a value has the wrong type (${e.message}); quote strings, e.g. '2024'")
        } catch (_: RuntimeException) {
            // a diff that needs real live state; key and type checks above it already ran
        }
    }
}

@Suppress("UNCHECKED_CAST")
private fun deepCopy(m: Map<String, Any?>): Map<String, Any?> =
    m.mapValues { (_, v) -> if (v is Map<*, *>) deepCopy(v as Map<String, Any?>).toMutableMap() else v }

@Suppress("UNCHECKED_CAST")
private fun removePath(m: MutableMap<String, Any?>, path: List<String>) {
    if (path.size == 1) { m.remove(path[0]); return }
    val child = (m[path[0]] as? Map<String, Any?>)?.toMutableMap() ?: return
    removePath(child, path.drop(1))
    if (child.isEmpty()) m.remove(path[0]) else m[path[0]] = child
}

data class ExceptOutcome(val changed: Boolean, val yaml: String, val write: WriteOutcome?)

fun recordExceptions(
    gh: GhClient, standard: Standard, org: String, repo: String,
    sets: List<String>, removes: List<String>, profile: String?, clearProfile: Boolean,
): ExceptOutcome {
    standard.org(org)
    val info = Discovery.repos(gh, org, repo).singleOrNull() ?: throw ConfigException("repo $org/$repo not found on GitHub")
    val current = Discovery.exceptions(gh, info).exceptions
    val next = updateExceptions(current, sets, removes, profile, clearProfile, standard, org)
    if (current != null && next.profile == current.profile && next.sections == current.sections ||
        current == null && next.profile == null && next.sections.isEmpty()) {
        return ExceptOutcome(false, next.toYaml(), null)
    }
    val yaml = next.toYaml()
    val changed = (sets.map { it.substringBefore('=') } + removes.map { "remove $it" } +
        listOfNotNull(profile?.let { "profile $it" }, if (clearProfile) "remove profile" else null))
    val w = RepoFileWriter.write(gh, info, Discovery.EXCEPTIONS_BRANCH, mapOf(Discovery.EXCEPTIONS_PATH to yaml),
        "chore: record ghsetup exceptions", "Record ghsetup exceptions",
        "Deliberate differences from the kaizen-inc standard for this repo:\n\n" + changed.joinToString("\n") { "- `$it`" })
    return ExceptOutcome(true, yaml, w)
}

class ExceptCommand : CliktCommand("except") {
    override fun help(context: Context) = "Record a deliberate difference from the standard for one repo (by PR)."
    private val root by requireObject<RootOptions>()
    private val target by argument("ORG/REPO")
    private val sets by argument("KEY=VALUE", help = "e.g. settings.allow_merge_commit=true").multiple()
    private val removes by option("--remove", help = "Drop an exception (key path)").multiple()
    private val profile by option("--profile", help = "Opt this repo into a profile, e.g. app")
    private val noProfile by option("--no-profile", help = "Remove the repo's profile").flag()

    override fun run() {
        if (!target.contains('/')) throw ConfigException("except: give the repo as org/name")
        val out = recordExceptions(GhFactory.client(), root.standard(), target.substringBefore('/'), target.substringAfter('/'),
            sets, removes, profile, noProfile)
        if (!out.changed) { echo("No change: $target already has these exceptions."); return }
        echo(out.yaml)
        val w = out.write!!
        echo(if (w.direct) "Written directly (empty repo)." else "Pull request: ${w.prUrl}")
    }
}
