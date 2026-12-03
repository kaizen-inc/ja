package ghsetup.areas

import com.fasterxml.jackson.databind.JsonNode
import ghsetup.gh.Json
import ghsetup.model.ApplyResult
import ghsetup.model.Change
import ghsetup.model.ChangeKind
import ghsetup.model.DiffOptions

/** Actions variables (name and value; org variables also have visibility). */
class VariablesArea private constructor(override val key: String, override val scope: Scope) : Area {
    companion object {
        fun repo() = VariablesArea("variables", Scope.REPO)
        fun org() = VariablesArea("org_variables", Scope.ORG)
    }

    private fun base(ctx: AreaContext) =
        if (scope == Scope.ORG) "orgs/${ctx.org.login}/actions/variables" else "repos/${ctx.r.fullName}/actions/variables"

    override fun read(ctx: AreaContext): JsonNode {
        val n = ctx.gh.rest("GET", base(ctx) + "?per_page=30")
        return Json.valueToTree(n.path("variables").map { v ->
            linkedMapOf<String, Any?>("name" to v.path("name").asText(), "value" to v.path("value").asText()).also {
                if (scope == Scope.ORG) it["visibility"] = v.path("visibility").asText()
            }
        })
    }

    override fun diff(ctx: AreaContext, desired: Any?, live: JsonNode, opts: DiffOptions): List<Change> {
        val want = asNamedList(desired, key).map { w ->
            w + ("name" to w["name"].toString().uppercase()) + ("value" to w["value"]?.toString())
        }
        val have = live.map { it.plain() as Map<String, Any?> }
        val compare = if (scope == Scope.ORG) setOf("value", "visibility") else setOf("value")
        return namedListDiff(ctx, key, want, have, opts, compare) { it["name"].toString().uppercase() }
    }

    override fun apply(ctx: AreaContext, changes: List<Change>): List<ApplyResult> = changes.map { c ->
        val base = base(ctx)
        fun body(m: Map<*, *>) = buildMap {
            put("name", m["name"]); put("value", m["value"])
            if (scope == Scope.ORG) put("visibility", m["visibility"] ?: "private")
        }
        when (c.kind) {
            ChangeKind.CREATE -> ctx.gh.rest("POST", base, body(c.after as Map<*, *>))
            ChangeKind.UPDATE -> ctx.gh.rest("PATCH", "$base/${(c.before as Map<*, *>)["name"]}", body(c.after as Map<*, *>))
            ChangeKind.DELETE -> ctx.gh.rest("DELETE", "$base/${(c.before as Map<*, *>)["name"]}")
            else -> error("unexpected ${c.kind}")
        }
        ApplyResult(c, true)
    }

    override fun toConfig(ctx: AreaContext, live: JsonNode): Any? = live.map { it.plain() }
}
