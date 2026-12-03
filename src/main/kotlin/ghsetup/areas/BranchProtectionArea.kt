package ghsetup.areas

import com.fasterxml.jackson.databind.JsonNode
import ghsetup.config.ConfigException
import ghsetup.gh.Json
import ghsetup.model.ApplyResult
import ghsetup.model.Change
import ghsetup.model.ChangeKind
import ghsetup.model.DiffOptions

/** Classic branch protection per branch. On GitHub Free it only works on public repos. */
class BranchProtectionArea : Area {
    override val key = "branch_protection"
    override val scope = Scope.REPO

    private val defaults: Map<String, Any?> = linkedMapOf(
        "required_approving_review_count" to null,
        "dismiss_stale_reviews" to false,
        "require_code_owner_reviews" to false,
        "required_status_checks" to null,
        "strict" to false,
        "enforce_admins" to false,
        "required_linear_history" to false,
        "allow_force_pushes" to false,
        "allow_deletions" to false,
    )

    override fun unsupportedReason(ctx: AreaContext) = freePrivate(ctx)

    override fun read(ctx: AreaContext): JsonNode {
        val branches = if (ctx.r.empty) emptyList() else ctx.gh.restPaged("repos/${ctx.r.fullName}/branches?per_page=100")
        val protection = branches.filter { it.path("protected").asBoolean() }.map { it.path("name").asText() }
            .mapNotNull { b -> ctx.gh.getOrNull("repos/${ctx.r.fullName}/branches/$b/protection")?.let { b to normalise(it) } }
            .toMap()
        return Json.valueToTree(mapOf("_branches" to branches.map { it.path("name").asText() }, "protection" to protection))
    }

    private fun normalise(p: JsonNode): Map<String, Any?> {
        val reviews = p.path("required_pull_request_reviews")
        val checks = p.path("required_status_checks")
        fun enabled(k: String) = p.path(k).path("enabled").asBoolean(false)
        return linkedMapOf(
            "required_approving_review_count" to if (reviews.isObject) reviews.path("required_approving_review_count").asInt(0) else null,
            "dismiss_stale_reviews" to reviews.path("dismiss_stale_reviews").asBoolean(false),
            "require_code_owner_reviews" to reviews.path("require_code_owner_reviews").asBoolean(false),
            "required_status_checks" to if (checks.isObject) checks.path("contexts").map { it.asText() } else null,
            "strict" to checks.path("strict").asBoolean(false),
            "enforce_admins" to enabled("enforce_admins"),
            "required_linear_history" to enabled("required_linear_history"),
            "allow_force_pushes" to enabled("allow_force_pushes"),
            "allow_deletions" to enabled("allow_deletions"),
        )
    }

    private fun rule(branch: String, v: Any?): Map<String, Any?> {
        val m = asMap(v, "branch_protection.$branch")
        (m.keys - defaults.keys).takeIf { it.isNotEmpty() }?.let {
            throw ConfigException("branch_protection.$branch: unknown key(s) ${it.sorted().joinToString(", ")}")
        }
        return defaults + m
    }

    override fun diff(ctx: AreaContext, desired: Any?, live: JsonNode, opts: DiffOptions): List<Change> {
        val want = asMap(desired, "branch_protection").entries.associate { (b, v) ->
            (if (b == "default") ctx.r.defaultBranch ?: "main" else b) to rule(b, v)
        }
        if (want.isEmpty()) return emptyList()
        if (ctx.r.empty) {
            return listOf(Change(ctx.target, key, ChangeKind.REPORT, want.keys.joinToString(","), null, want, "repo empty"))
        }
        val branches = live.path("_branches").map { it.asText() }.toSet()
        return want.mapNotNull { (b, w) ->
            val have = live.path("protection").get(b)?.plain() as Map<*, *>?
            when {
                have == null -> Change(ctx.target, key, ChangeKind.CREATE, b, null, w,
                    if (b !in branches) "branch $b missing; created by branches first" else null)
                norm(w) != have -> Change(ctx.target, key, ChangeKind.UPDATE, b, have, w)
                else -> null
            }
        }
    }

    override fun apply(ctx: AreaContext, changes: List<Change>): List<ApplyResult> = changes.map { c ->
        val r = c.after as Map<*, *>
        val count = r["required_approving_review_count"]
        val checks = r["required_status_checks"]
        val body = linkedMapOf(
            "required_status_checks" to checks?.let { mapOf("strict" to r["strict"], "contexts" to it) },
            "enforce_admins" to r["enforce_admins"],
            "required_pull_request_reviews" to count?.let {
                mapOf("required_approving_review_count" to it, "dismiss_stale_reviews" to r["dismiss_stale_reviews"],
                    "require_code_owner_reviews" to r["require_code_owner_reviews"])
            },
            "restrictions" to null,
            "required_linear_history" to r["required_linear_history"],
            "allow_force_pushes" to r["allow_force_pushes"],
            "allow_deletions" to r["allow_deletions"],
        )
        ctx.gh.rest("PUT", "repos/${ctx.r.fullName}/branches/${c.key}/protection", body)
        ApplyResult(c, true)
    }

    override fun toConfig(ctx: AreaContext, live: JsonNode): Any? = live.path("protection").plain()
}
