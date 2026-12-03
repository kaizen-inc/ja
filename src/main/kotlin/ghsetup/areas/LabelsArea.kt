package ghsetup.areas

import com.fasterxml.jackson.databind.JsonNode
import ghsetup.config.ConfigException
import ghsetup.gh.Json
import ghsetup.model.ApplyResult
import ghsetup.model.Change
import ghsetup.model.ChangeKind
import ghsetup.model.DiffOptions
import java.net.URLEncoder

/** Issue labels: name, colour, description; rename with `from`. */
class LabelsArea : Area {
    override val key = "labels"
    override val scope = Scope.REPO
    private val hex = Regex("^#?[0-9a-fA-F]{6}$")

    override fun read(ctx: AreaContext): JsonNode =
        Json.valueToTree(ctx.gh.restPaged("repos/${ctx.r.fullName}/labels?per_page=100"))

    override fun diff(ctx: AreaContext, desired: Any?, live: JsonNode, opts: DiffOptions): List<Change> {
        val want = asNamedList(desired, "labels").map { normalise(it) }
        val have = live.map { l ->
            mapOf("name" to l.path("name").asText(), "color" to l.path("color").asText().lowercase(),
                "description" to l.path("description").takeIf { it.isTextual }?.asText())
        }
        val haveBy = have.associateBy { it["name"].toString().lowercase() }
        val out = mutableListOf<Change>()
        val renamedFrom = HashSet<String>()
        val rest = mutableListOf<Map<String, Any?>>()
        for (w in want) {
            val name = w["name"].toString().lowercase()
            val from = (w["from"] as String?)?.lowercase()
            if (from != null && haveBy[name] == null && haveBy[from] != null) {
                out += Change(ctx.target, key, ChangeKind.UPDATE, w["name"].toString(), haveBy[from], w, "rename from ${haveBy[from]!!["name"]}")
                renamedFrom += from
            } else {
                rest += w
            }
        }
        out += namedListDiff(ctx, key, rest, have.filter { it["name"].toString().lowercase() !in renamedFrom }, opts,
            compare = setOf("color", "description"))
        return out
    }

    private fun normalise(item: Map<String, Any?>): Map<String, Any?> {
        val name = item["name"].toString()
        val color = item["color"]
        if (color != null && (color !is String || !hex.matches(color))) {
            throw ConfigException("labels: colour for '$name' must be a quoted 6-digit hex string, e.g. \"000000\"")
        }
        return item + ("color" to (color as String?)?.removePrefix("#")?.lowercase())
    }

    override fun apply(ctx: AreaContext, changes: List<Change>): List<ApplyResult> {
        val base = "repos/${ctx.r.fullName}/labels"
        fun enc(s: String) = URLEncoder.encode(s, Charsets.UTF_8).replace("+", "%20")
        fun body(m: Map<*, *>) = mapOf("name" to m["name"], "color" to m["color"], "description" to m["description"])
            .filterValues { it != null }
        return changes.map { c ->
            when (c.kind) {
                ChangeKind.CREATE -> ctx.gh.rest("POST", base, body(c.after as Map<*, *>))
                ChangeKind.UPDATE -> {
                    val current = (c.before as Map<*, *>)["name"].toString()
                    val b = body(c.after as Map<*, *>)
                    ctx.gh.rest("PATCH", "$base/${enc(current)}", b - "name" + ("new_name" to b["name"]))
                }
                ChangeKind.DELETE -> ctx.gh.rest("DELETE", "$base/${enc((c.before as Map<*, *>)["name"].toString())}")
                else -> error("unexpected ${c.kind}")
            }
            ApplyResult(c, true)
        }
    }

    override fun toConfig(ctx: AreaContext, live: JsonNode): Any? = live.map { l ->
        linkedMapOf<String, Any?>("name" to l.path("name").asText(), "color" to l.path("color").asText())
            .also { m -> l.path("description").takeIf { it.isTextual && it.asText().isNotEmpty() }?.let { m["description"] = it.asText() } }
    }
}
