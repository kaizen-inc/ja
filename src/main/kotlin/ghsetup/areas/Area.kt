package ghsetup.areas

import com.fasterxml.jackson.databind.JsonNode
import ghsetup.gh.GhClient
import ghsetup.model.ApplyResult
import ghsetup.model.Change
import ghsetup.model.DiffOptions
import ghsetup.model.Target

enum class Scope { ORG, REPO }

data class OrgInfo(val login: String, val plan: String)

data class RepoInfo(
    val org: String,
    val name: String,
    val private: Boolean,
    val archived: Boolean,
    val defaultBranch: String?,
    val empty: Boolean,
    val nodeId: String,
) {
    val fullName get() = "$org/$name"
}

/** [targetDefaultBranch]: the default branch the standard sets for this repo (it may not exist yet at plan time). */
data class AreaContext(val gh: GhClient, val org: OrgInfo, val repo: RepoInfo?, val targetDefaultBranch: String? = null) {
    /** The default branch once the standard is applied. */
    val defaultBranchAfter: String? get() = targetDefaultBranch ?: repo?.defaultBranch
    val target: Target get() = Target(org.login, repo?.name)
    /** The repo, for repo-scope areas. */
    val r: RepoInfo get() = repo ?: error("repo-scope area called without a repo")
}

/** One settings area. `diff` is pure; `read` and `apply` talk to GitHub. */
interface Area {
    val key: String
    val scope: Scope
    val requiredScopes: Set<String> get() = emptySet()
    /** True when [apply] must get all of a repo's changes at once (e.g. one PR); otherwise the engine applies one change at a time. */
    val applyAsBatch: Boolean get() = false
    fun unsupportedReason(ctx: AreaContext): String? = null
    fun read(ctx: AreaContext): JsonNode
    fun diff(ctx: AreaContext, desired: Any?, live: JsonNode, opts: DiffOptions): List<Change>
    fun apply(ctx: AreaContext, changes: List<Change>): List<ApplyResult>
    /** The live state in config form, for `import`; null when the area isn't imported. */
    fun toConfig(ctx: AreaContext, live: JsonNode): Any?
}

/** Free-plan check shared by areas GitHub limits to public repos on Free. */
fun freePrivate(ctx: AreaContext): String? =
    if (ctx.repo?.private == true && ctx.org.plan == "free") "plan: free" else null
