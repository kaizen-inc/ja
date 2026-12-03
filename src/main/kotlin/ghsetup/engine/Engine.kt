package ghsetup.engine

import ghsetup.areas.Area
import ghsetup.areas.AreaContext
import ghsetup.areas.Scope
import ghsetup.config.ConfigException
import ghsetup.config.Standard
import ghsetup.gh.GhApiException
import ghsetup.gh.GhClient
import ghsetup.gh.ScopeException
import ghsetup.model.ApplyResult
import ghsetup.model.Change
import ghsetup.model.ChangeKind
import ghsetup.model.DiffOptions
import ghsetup.model.Filter
import ghsetup.model.Plan
import ghsetup.model.Skipped
import ghsetup.model.Target

class Engine(private val gh: GhClient, private val standard: Standard, private val areas: List<Area>) {

    fun plan(filter: Filter = Filter(), opts: DiffOptions = DiffOptions()): Plan {
        val orgs = if (filter.org != null) listOf(standard.org(filter.org).name) else standard.orgs.keys.toList()
        checkScopes(orgs)
        val changes = mutableListOf<Change>()
        val skipped = mutableListOf<Skipped>()
        val contexts = LinkedHashMap<Target, AreaContext>()
        val active = areas.filter { filter.area == null || it.key == filter.area }

        for (org in orgs) {
            val info = Discovery.orgInfo(gh, org)
            if (filter.repo == null) {
                val ctx = AreaContext(gh, info, null)
                contexts[ctx.target] = ctx
                val desired = standard.desiredForOrg(org)
                active.filter { it.scope == Scope.ORG && it.key in desired }
                    .forEach { changes += runArea(it, ctx, desired[it.key], opts) }
            }
            val repos = Discovery.repos(gh, org, filter.repo)
            if (filter.repo != null && repos.isEmpty()) skipped += Skipped(Target(org, filter.repo), "not found on GitHub")
            val exclude = standard.org(org).exclude
            for (repo in repos) {
                val target = Target(org, repo.name)
                when {
                    repo.archived -> { skipped += Skipped(target, "archived"); continue }
                    repo.name in exclude -> { skipped += Skipped(target, "excluded"); continue }
                }
                val repoChanges = try {
                    val src = Discovery.exceptions(gh, repo)
                    val desired = standard.desiredForRepo(org, src.exceptions)
                    val ctx = AreaContext(gh, info, repo, (desired["settings"] as? Map<*, *>)?.get("default_branch") as? String)
                    contexts[target] = ctx
                    val excepted = src.exceptions?.sections?.keys.orEmpty()
                    active.filter { it.scope == Scope.REPO && it.key in desired }.flatMap { area ->
                        runArea(area, ctx, desired[area.key], opts).map { c ->
                            if (src.pendingPr != null && area.key in excepted)
                                c.copy(note = listOfNotNull(c.note, "pending PR #${src.pendingPr}").joinToString("; "))
                            else c
                        }
                    }
                } catch (e: ConfigException) {
                    val msg = e.message.orEmpty()
                    skipped += Skipped(target, if (msg.startsWith(Discovery.EXCEPTIONS_PATH)) msg else "config error: $msg")
                    contexts.remove(target)
                    continue
                } catch (e: GhApiException) {
                    skipped += Skipped(target, "read failed: ${e.message}")
                    contexts.remove(target)
                    continue
                } catch (e: RuntimeException) {
                    // e.g. a wrong-typed value in .github/ghsetup.yml reaching an area's diff
                    skipped += Skipped(target, "config error: ${e.message ?: e.toString()}")
                    contexts.remove(target)
                    continue
                }
                changes += repoChanges
            }
        }
        return Plan(changes, skipped).also { it.contexts = contexts }
    }

    fun apply(plan: Plan): List<ApplyResult> {
        val order = areas.withIndex().associate { (i, a) -> a.key to i }
        val byKey = areas.associateBy { it.key }
        val groups = plan.actionable.groupBy { it.target to it.area }
            .entries.sortedWith(compareBy({ order[it.key.second] ?: Int.MAX_VALUE }, { it.key.first.toString() }))
        val results = mutableListOf<ApplyResult>()
        for ((key, changes) in groups) {
            val (target, areaKey) = key
            val area = byKey[areaKey]
            val ctx = plan.contexts[target]
            if (area == null || ctx == null) {
                changes.mapTo(results) { ApplyResult(it, false, "no context for $target/$areaKey; re-run plan") }
                continue
            }
            fun isolated(batch: List<Change>) = try {
                area.apply(ctx, batch)
            } catch (e: Exception) {
                batch.map { ApplyResult(it, false, e.message ?: e.toString()) }
            }
            results += if (area.applyAsBatch) isolated(changes) else changes.flatMap { isolated(listOf(it)) }
        }
        return results
    }

    private fun runArea(area: Area, ctx: AreaContext, desired: Any?, opts: DiffOptions): List<Change> {
        area.unsupportedReason(ctx)?.let { return listOf(Change(ctx.target, area.key, ChangeKind.UNSUPPORTED, "*", note = it)) }
        val live = try {
            area.read(ctx)
        } catch (e: GhApiException) {
            return if (e.status == 403 || e.status == 404) {
                listOf(Change(ctx.target, area.key, ChangeKind.UNSUPPORTED, "*", note = e.message))
            } else {
                listOf(Change(ctx.target, area.key, ChangeKind.REPORT, "*", note = "read failed: ${e.message}"))
            }
        }
        return area.diff(ctx, desired, live, opts)
    }

    private fun checkScopes(orgs: List<String>) {
        val have = gh.scopes() // also proves the bundled gh is signed in, before any other read
        val keys = HashSet<String>()
        keys += standard.repo.keys
        standard.profiles.values.forEach { keys += it.keys }
        orgs.forEach { o -> keys += standard.org(o).orgSections.keys; keys += standard.org(o).repoDefaults.keys }
        val needed = areas.filter { it.key in keys }.flatMap { it.requiredScopes }.toSet()
        if (needed.isEmpty()) return
        val missing = needed - have
        if (missing.isNotEmpty()) throw ScopeException(missing)
    }
}
