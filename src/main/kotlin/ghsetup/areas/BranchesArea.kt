package ghsetup.areas

import com.fasterxml.jackson.databind.JsonNode
import ghsetup.gh.Json
import ghsetup.model.ApplyResult
import ghsetup.model.Change
import ghsetup.model.ChangeKind
import ghsetup.model.DiffOptions

/** Long-lived branches (develop, testing, stable…) exist. Other branches are never touched or reported. */
class BranchesArea : Area {
    override val key = "branches"
    override val scope = Scope.REPO
    private val longLived = setOf("develop", "testing", "stable", "main", "master")

    override fun read(ctx: AreaContext): JsonNode =
        if (ctx.r.empty) Json.createArrayNode()
        else Json.valueToTree(ctx.gh.restPaged("repos/${ctx.r.fullName}/branches?per_page=100").map { it.path("name").asText() })

    override fun diff(ctx: AreaContext, desired: Any?, live: JsonNode, opts: DiffOptions): List<Change> {
        val want = asList(desired, "branches").map { it.toString() }
        if (ctx.r.empty) {
            return if (want.isEmpty()) emptyList()
            else listOf(Change(ctx.target, key, ChangeKind.REPORT, want.joinToString(","), null, want, "repo empty"))
        }
        val have = live.map { it.asText() }.toSet()
        return want.filter { it !in have }.map { Change(ctx.target, key, ChangeKind.CREATE, it, null, it) }
    }

    override fun apply(ctx: AreaContext, changes: List<Change>): List<ApplyResult> {
        val repo = ctx.r.fullName
        val ordered = changes.sortedBy { if (it.key == "develop") 0 else 1 }
        val createsDevelop = ordered.any { it.key == "develop" }
        fun head(b: String) = ctx.gh.getOrNull("repos/$repo/git/ref/heads/$b")?.path("object")?.path("sha")?.asText()
        var base: String? = if (createsDevelop) null else head("develop")
        return ordered.map { c ->
            val sha = base ?: head(ctx.r.defaultBranch ?: "main")
                ?: error("can't find the head of ${ctx.r.defaultBranch} to branch from")
            ctx.gh.rest("POST", "repos/$repo/git/refs", mapOf("ref" to "refs/heads/${c.key}", "sha" to sha))
            if (c.key == "develop") base = sha
            ApplyResult(c, true)
        }
    }

    override fun toConfig(ctx: AreaContext, live: JsonNode): Any? = live.map { it.asText() }.filter { it in longLived }
}
