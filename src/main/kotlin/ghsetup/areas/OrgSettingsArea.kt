package ghsetup.areas

import com.fasterxml.jackson.databind.JsonNode
import ghsetup.config.ConfigException
import ghsetup.model.ApplyResult
import ghsetup.model.Change
import ghsetup.model.DiffOptions

/** Org profile and member permissions. The 2FA requirement can only be reported. */
class OrgSettingsArea : Area {
    override val key = "org"
    override val scope = Scope.ORG

    private val writable = listOf(
        "description", "blog", "default_repository_permission", "members_can_create_repositories",
        "members_can_create_public_repositories", "members_can_create_private_repositories", "web_commit_signoff_required",
    )
    private val readOnly = setOf("two_factor_requirement_enabled")

    override fun read(ctx: AreaContext): JsonNode = ctx.gh.rest("GET", "orgs/${ctx.org.login}")

    override fun diff(ctx: AreaContext, desired: Any?, live: JsonNode, opts: DiffOptions): List<Change> {
        val want = asMap(desired, "org")
        (want.keys - writable.toSet() - readOnly).takeIf { it.isNotEmpty() }?.let {
            throw ConfigException("org: unknown key(s) ${it.sorted().joinToString(", ")}")
        }
        return scalarDiff(ctx, key, want, live, readOnly, "not settable via API; change in org settings")
    }

    override fun apply(ctx: AreaContext, changes: List<Change>): List<ApplyResult> = changes.map { c ->
        ctx.gh.rest("PATCH", "orgs/${ctx.org.login}", c.after)
        ApplyResult(c, true)
    }

    override fun toConfig(ctx: AreaContext, live: JsonNode): Any? =
        (writable + readOnly).filter { live.has(it) }.associateWith { live.get(it).plain() }
}
