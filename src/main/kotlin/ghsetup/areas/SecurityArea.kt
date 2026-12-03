package ghsetup.areas

import com.fasterxml.jackson.databind.JsonNode
import ghsetup.config.ConfigException
import ghsetup.gh.Json
import ghsetup.model.ApplyResult
import ghsetup.model.Change
import ghsetup.model.ChangeKind
import ghsetup.model.DiffOptions

/** Dependabot alerts and security updates, secret scanning and push protection. */
class SecurityArea : Area {
    override val key = "security"
    override val scope = Scope.REPO
    private val order = listOf("vulnerability_alerts", "automated_security_fixes", "secret_scanning", "secret_scanning_push_protection")
    private val scanning = setOf("secret_scanning", "secret_scanning_push_protection")

    override fun read(ctx: AreaContext): JsonNode {
        val r = "repos/${ctx.r.fullName}"
        val sa = ctx.gh.rest("GET", r).path("security_and_analysis")
        val out = linkedMapOf<String, Any?>(
            "vulnerability_alerts" to (ctx.gh.getOrNull("$r/vulnerability-alerts") != null),
            "automated_security_fixes" to (ctx.gh.getOrNull("$r/automated-security-fixes")?.path("enabled")?.asBoolean(false) ?: false),
            "_sa_available" to sa.isObject,
        )
        if (sa.isObject) scanning.forEach { k -> out[k] = sa.path(k).path("status").asText() == "enabled" }
        return Json.valueToTree(out)
    }

    override fun diff(ctx: AreaContext, desired: Any?, live: JsonNode, opts: DiffOptions): List<Change> {
        val want = asMap(desired, "security")
        (want.keys - order.toSet()).takeIf { it.isNotEmpty() }?.let {
            throw ConfigException("security: unknown key(s) ${it.sorted().joinToString(", ")}")
        }
        return order.filter { want[it] != null }.mapNotNull { k ->
            val w = want[k] as? Boolean ?: throw ConfigException("security.$k must be true or false")
            when {
                k in scanning && !live.path("_sa_available").asBoolean() ->
                    Change(ctx.target, key, ChangeKind.UNSUPPORTED, k, null, w, "not available on this repo's plan")
                live.path(k).asBoolean() != w -> Change(ctx.target, key, ChangeKind.UPDATE, k, !w, w)
                else -> null
            }
        }
    }

    override fun apply(ctx: AreaContext, changes: List<Change>): List<ApplyResult> =
        changes.sortedBy { order.indexOf(it.key) }.map { c ->
            val r = "repos/${ctx.r.fullName}"
            val on = c.after as Boolean
            when (c.key) {
                "vulnerability_alerts" -> ctx.gh.rest(if (on) "PUT" else "DELETE", "$r/vulnerability-alerts")
                "automated_security_fixes" -> ctx.gh.rest(if (on) "PUT" else "DELETE", "$r/automated-security-fixes")
                else -> ctx.gh.rest("PATCH", r, mapOf("security_and_analysis" to
                    mapOf(c.key to mapOf("status" to if (on) "enabled" else "disabled"))))
            }
            ApplyResult(c, true)
        }

    override fun toConfig(ctx: AreaContext, live: JsonNode): Any? = order.filter { live.has(it) }.associateWith { live.get(it).asBoolean() }
}
