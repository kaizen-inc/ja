package ghsetup.areas

import com.fasterxml.jackson.databind.JsonNode
import ghsetup.config.ConfigException
import ghsetup.gh.Json
import ghsetup.model.ApplyResult
import ghsetup.model.Change
import ghsetup.model.ChangeKind
import ghsetup.model.DiffOptions

/** GitHub Actions settings. Each changed endpoint becomes one UPDATE with its full body. */
class ActionsArea : Area {
    override val key = "actions"
    override val scope = Scope.REPO

    private val endpoints = linkedMapOf(
        "permissions" to listOf("enabled", "allowed_actions"),
        "workflow" to listOf("default_workflow_permissions", "can_approve_pull_request_reviews"),
        "fork_pr_approval" to listOf("fork_pr_approval"),
    )
    private val allKeys = endpoints.values.flatten().toSet()

    override fun read(ctx: AreaContext): JsonNode {
        val base = "repos/${ctx.r.fullName}/actions/permissions"
        val out = linkedMapOf<String, Any?>()
        ctx.gh.rest("GET", base).let { out["enabled"] = it.path("enabled").plain(); out["allowed_actions"] = it.path("allowed_actions").plain() }
        ctx.gh.rest("GET", "$base/workflow").let {
            out["default_workflow_permissions"] = it.path("default_workflow_permissions").plain()
            out["can_approve_pull_request_reviews"] = it.path("can_approve_pull_request_reviews").plain()
        }
        ctx.gh.getOrNull("$base/fork-pr-contributor-approval")?.path("approval_policy")?.plain()?.let { out["fork_pr_approval"] = it }
        return Json.valueToTree(out)
    }

    override fun diff(ctx: AreaContext, desired: Any?, live: JsonNode, opts: DiffOptions): List<Change> {
        val want = asMap(desired, "actions")
        (want.keys - allKeys).takeIf { it.isNotEmpty() }?.let {
            throw ConfigException("actions: unknown key(s) ${it.sorted().joinToString(", ")}")
        }
        val out = mutableListOf<Change>()
        for ((ep, keys) in endpoints) {
            val wanted = keys.filter { want[it] != null }
            if (wanted.isEmpty()) continue
            if (ep == "fork_pr_approval" && !live.has("fork_pr_approval")) {
                out += Change(ctx.target, key, ChangeKind.REPORT, ep, null, want[ep], "not available for this repo")
                continue
            }
            val have = keys.associateWith { live.get(it).plain() }
            if (wanted.all { norm(want[it]) == have[it] }) continue
            val body = keys.associateWith { k -> want[k] ?: have[k] }
            out += Change(ctx.target, key, ChangeKind.UPDATE, ep, have, body)
        }
        return out
    }

    override fun apply(ctx: AreaContext, changes: List<Change>): List<ApplyResult> = changes.map { c ->
        val base = "repos/${ctx.r.fullName}/actions/permissions"
        val body = c.after as Map<*, *>
        when (c.key) {
            "permissions" -> ctx.gh.rest("PUT", base, body)
            "workflow" -> ctx.gh.rest("PUT", "$base/workflow", body)
            "fork_pr_approval" -> ctx.gh.rest("PUT", "$base/fork-pr-contributor-approval", mapOf("approval_policy" to body["fork_pr_approval"]))
        }
        ApplyResult(c, true)
    }

    override fun toConfig(ctx: AreaContext, live: JsonNode): Any? =
        allKeys.filter { live.has(it) && !live.get(it).isNull }.associateWith { live.get(it).plain() }
}
