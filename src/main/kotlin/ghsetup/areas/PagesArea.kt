package ghsetup.areas

import com.fasterxml.jackson.databind.JsonNode
import ghsetup.config.ConfigException
import ghsetup.gh.GhApiException
import ghsetup.gh.Json
import ghsetup.model.ApplyResult
import ghsetup.model.Change
import ghsetup.model.ChangeKind
import ghsetup.model.DiffOptions

/** GitHub Pages. On GitHub Free it only works on public repos. */
class PagesArea : Area {
    override val key = "pages"
    override val scope = Scope.REPO
    private val fields = listOf("build_type", "source", "cname", "https_enforced")

    override fun unsupportedReason(ctx: AreaContext) = freePrivate(ctx)

    override fun read(ctx: AreaContext): JsonNode {
        val p = ctx.gh.getOrNull("repos/${ctx.r.fullName}/pages") ?: return Json.valueToTree(mapOf("enabled" to false))
        return Json.valueToTree(linkedMapOf(
            "enabled" to true,
            "build_type" to p.path("build_type").plain(),
            "source" to p.path("source").takeIf { it.isObject }?.let { mapOf("branch" to it.path("branch").asText(), "path" to it.path("path").asText()) },
            "cname" to p.path("cname").plain(),
            "https_enforced" to p.path("https_enforced").plain(),
        ))
    }

    override fun diff(ctx: AreaContext, desired: Any?, live: JsonNode, opts: DiffOptions): List<Change> {
        val want = asMap(desired, "pages")
        (want.keys - fields.toSet() - "enabled").takeIf { it.isNotEmpty() }?.let {
            throw ConfigException("pages: unknown key(s) ${it.sorted().joinToString(", ")}")
        }
        val enabled = want["enabled"] as Boolean? ?: true
        val liveOn = live.path("enabled").asBoolean()
        val have = live.plain() as Map<*, *>
        return when {
            !enabled && liveOn -> listOf(Change(ctx.target, key, ChangeKind.UPDATE, "enabled", have, mapOf("enabled" to false), "disable"))
            !enabled -> emptyList()
            !liveOn -> listOf(Change(ctx.target, key, ChangeKind.CREATE, "pages", have, want + ("enabled" to true)))
            fields.any { f -> want[f] != null && norm(want[f]) != norm(have[f]) } ->
                listOf(Change(ctx.target, key, ChangeKind.UPDATE, "pages", have, have.mapKeys { it.key.toString() } + want))
            else -> emptyList()
        }
    }

    override fun apply(ctx: AreaContext, changes: List<Change>): List<ApplyResult> = changes.map { c ->
        val path = "repos/${ctx.r.fullName}/pages"
        val a = c.after as Map<*, *>
        val details = buildMap { a["cname"]?.let { put("cname", it) }; a["https_enforced"]?.let { put("https_enforced", it) } }
        try {
            when {
                c.note == "disable" -> ctx.gh.rest("DELETE", path)
                c.kind == ChangeKind.CREATE -> {
                    ctx.gh.rest("POST", path, buildMap {
                        put("build_type", a["build_type"] ?: "workflow")
                        a["source"]?.let { put("source", it) }
                    })
                    if (details.isNotEmpty()) ctx.gh.rest("PUT", path, details)
                }
                else -> ctx.gh.rest("PUT", path, buildMap {
                    a["build_type"]?.let { put("build_type", it) }; a["source"]?.let { put("source", it) }; putAll(details)
                })
            }
            ApplyResult(c, true)
        } catch (e: GhApiException) {
            if (e.status == 403 || e.status == 422) ApplyResult(c, false, "Pages not available: ${e.message}") else throw e
        }
    }

    override fun toConfig(ctx: AreaContext, live: JsonNode): Any? =
        (live.plain() as Map<*, *>).filterValues { it != null }
}
