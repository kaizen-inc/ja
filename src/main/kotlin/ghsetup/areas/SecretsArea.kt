package ghsetup.areas

import com.fasterxml.jackson.databind.JsonNode
import ghsetup.gh.Json
import ghsetup.model.ApplyResult
import ghsetup.model.Change
import ghsetup.model.ChangeKind
import ghsetup.model.DiffOptions

/**
 * Actions secrets. Config holds names only; values come from env vars at apply time and are passed to
 * `gh secret set` on stdin. Values are never read back, logged or stored.
 */
class SecretsArea private constructor(
    override val key: String,
    override val scope: Scope,
    private val env: (String) -> String?,
) : Area {
    companion object {
        fun repo(env: (String) -> String? = System::getenv) = SecretsArea("secrets", Scope.REPO, env)
        fun org(env: (String) -> String? = System::getenv) = SecretsArea("org_secrets", Scope.ORG, env)
    }

    private fun base(ctx: AreaContext) =
        if (scope == Scope.ORG) "orgs/${ctx.org.login}/actions/secrets" else "repos/${ctx.r.fullName}/actions/secrets"

    private fun target(ctx: AreaContext) =
        if (scope == Scope.ORG) listOf("--org", ctx.org.login) else listOf("--repo", ctx.r.fullName)

    override fun read(ctx: AreaContext): JsonNode {
        val n = ctx.gh.rest("GET", base(ctx) + "?per_page=100")
        return Json.valueToTree(n.path("secrets").map { s ->
            mapOf("name" to s.path("name").asText()) + (if (scope == Scope.ORG) mapOf("visibility" to s.path("visibility").asText()) else emptyMap())
        })
    }

    override fun diff(ctx: AreaContext, desired: Any?, live: JsonNode, opts: DiffOptions): List<Change> {
        val want = asNamedList(desired, key).map { it + ("name" to it["name"].toString().uppercase()) }
        val have = live.map { it.plain() as Map<String, Any?> }
        val haveBy = have.associateBy { it["name"].toString().uppercase() }
        val rotate = opts.rotate.map { it.uppercase() }.toSet()
        val out = mutableListOf<Change>()
        for (w in want) {
            val name = w["name"].toString()
            val after = linkedMapOf<String, Any?>("name" to name, "env" to (w["env"] ?: name))
            if (scope == Scope.ORG) { after["visibility"] = w["visibility"] ?: "private"; w["repositories"]?.let { after["repositories"] = it } }
            val h = haveBy[name]
            when {
                h == null -> out += Change(ctx.target, key, ChangeKind.CREATE, name, null, after)
                name in rotate -> out += Change(ctx.target, key, ChangeKind.UPDATE, name, h, after, "rotate")
                scope == Scope.ORG && w["visibility"] != null && w["visibility"] != h["visibility"] ->
                    out += Change(ctx.target, key, ChangeKind.UPDATE, name, h, after, "visibility")
            }
        }
        val wanted = want.map { it["name"].toString() }.toSet()
        for ((name, h) in haveBy) if (name !in wanted) {
            out += if (opts.prune) Change(ctx.target, key, ChangeKind.DELETE, name, h, null)
            else Change(ctx.target, key, ChangeKind.REPORT, name, h, null, "not in standard")
        }
        return out
    }

    override fun apply(ctx: AreaContext, changes: List<Change>): List<ApplyResult> = changes.map { c ->
        if (c.kind == ChangeKind.DELETE) {
            val r = ctx.gh.run(listOf("secret", "delete", c.key) + target(ctx))
            return@map if (r.exitCode == 0) ApplyResult(c, true) else ApplyResult(c, false, r.stderr.trim())
        }
        val a = c.after as Map<*, *>
        val envName = a["env"].toString()
        val value = env(envName)
        if (value.isNullOrBlank()) return@map ApplyResult(c, false, "set env $envName to the value of secret ${c.key}")
        val args = (listOf("secret", "set", c.key) + target(ctx)).toMutableList()
        if (scope == Scope.ORG) {
            args += listOf("--visibility", a["visibility"].toString())
            (a["repositories"] as? List<*>)?.let { args += listOf("--repos", it.joinToString(",")) }
        }
        val r = ctx.gh.run(args, stdin = value)
        if (r.exitCode == 0) ApplyResult(c, true) else ApplyResult(c, false, r.stderr.trim().ifEmpty { "gh secret set failed" })
    }

    override fun toConfig(ctx: AreaContext, live: JsonNode): Any? = live.map { it.plain() }
}
