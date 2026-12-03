package ghsetup.model

import ghsetup.areas.AreaContext

enum class ChangeKind { CREATE, UPDATE, DELETE, REPORT, UNSUPPORTED }

val ACTIONABLE = setOf(ChangeKind.CREATE, ChangeKind.UPDATE, ChangeKind.DELETE)

data class Target(val org: String, val repo: String? = null) {
    override fun toString() = if (repo == null) org else "$org/$repo"
}

data class Change(
    val target: Target,
    val area: String,
    val kind: ChangeKind,
    val key: String,
    val before: Any? = null,
    val after: Any? = null,
    val note: String? = null,
)

data class ApplyResult(val change: Change, val ok: Boolean, val error: String? = null, val note: String? = null)

data class Skipped(val target: Target, val reason: String)

data class Plan(val changes: List<Change>, val skipped: List<Skipped>) {
    val actionable: List<Change> get() = changes.filter { it.kind in ACTIONABLE }

    /** Contexts read while planning, so apply doesn't re-discover. Not part of the plan's output. */
    internal var contexts: Map<Target, AreaContext> = emptyMap()
}

data class Filter(val org: String? = null, val repo: String? = null, val area: String? = null)

data class DiffOptions(val prune: Boolean = false, val rotate: Set<String> = emptySet())
