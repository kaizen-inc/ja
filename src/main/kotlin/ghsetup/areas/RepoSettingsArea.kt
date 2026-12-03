package ghsetup.areas

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.ObjectNode
import ghsetup.config.ConfigException
import ghsetup.gh.Json
import ghsetup.model.ApplyResult
import ghsetup.model.Change
import ghsetup.model.ChangeKind
import ghsetup.model.DiffOptions

/** Repo settings: visibility, features, merge methods, default branch, topics. */
class RepoSettingsArea : Area {
    override val key = "settings"
    override val scope = Scope.REPO

    private val keys = listOf(
        "visibility", "description", "homepage", "has_issues", "has_wiki", "has_projects", "has_discussions",
        "allow_merge_commit", "allow_squash_merge", "allow_rebase_merge", "allow_auto_merge",
        "delete_branch_on_merge", "default_branch", "topics",
    )
    private val perRepo = setOf("description", "homepage", "topics")

    override fun read(ctx: AreaContext): JsonNode {
        val repo = ctx.gh.rest("GET", "repos/${ctx.r.fullName}").deepCopy<ObjectNode>()
        val branches = if (ctx.r.empty) emptyList() else
            ctx.gh.restPaged("repos/${ctx.r.fullName}/branches?per_page=100").map { it.path("name").asText() }
        repo.set<JsonNode>("_branches", Json.valueToTree(branches))
        return repo
    }

    override fun diff(ctx: AreaContext, desired: Any?, live: JsonNode, opts: DiffOptions): List<Change> {
        val want = asMap(desired, "settings")
        (want.keys - keys.toSet()).takeIf { it.isNotEmpty() }?.let {
            throw ConfigException("settings: unknown key(s) ${it.sorted().joinToString(", ")}")
        }
        val out = mutableListOf<Change>()
        val scalar = want.filterKeys { it != "topics" && it != "default_branch" }.toMutableMap()
        val wantBranch = want["default_branch"] as String?
        val haveBranch = live.path("default_branch").asText(null)
        if (wantBranch != null && wantBranch != haveBranch) {
            if (ctx.r.empty) {
                out += Change(ctx.target, key, ChangeKind.REPORT, "default_branch", haveBranch, wantBranch, "repo empty")
            } else {
                scalar["default_branch"] = wantBranch
            }
        }
        val s = scalarDiff(ctx, key, scalar, live)
        val branches = live.path("_branches").map { it.asText() }
        out.addAll(0, s.map { c ->
            val after = c.after as? Map<*, *>
            val b = after?.get("default_branch") as String?
            if (b != null && b !in branches) c.copy(note = "branch $b missing; created by branches first") else c
        })
        want["topics"]?.let { t ->
            val wantTopics = asList(t, "settings.topics").map { it.toString() }.sorted()
            val haveTopics = live.path("topics").map { it.asText() }.sorted()
            if (wantTopics != haveTopics) out += Change(ctx.target, key, ChangeKind.UPDATE, "topics", haveTopics, wantTopics)
        }
        return out
    }

    override fun apply(ctx: AreaContext, changes: List<Change>): List<ApplyResult> = changes.map { c ->
        when (c.key) {
            "*" -> ctx.gh.rest("PATCH", "repos/${ctx.r.fullName}", c.after)
            "topics" -> ctx.gh.rest("PUT", "repos/${ctx.r.fullName}/topics", mapOf("names" to c.after))
            else -> error("unexpected settings change ${c.key}")
        }
        ApplyResult(c, true)
    }

    override fun toConfig(ctx: AreaContext, live: JsonNode): Any? =
        keys.filter { it !in perRepo && live.has(it) }.associateWith { live.get(it).plain() }
}
