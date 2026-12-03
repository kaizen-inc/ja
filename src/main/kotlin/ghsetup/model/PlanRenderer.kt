package ghsetup.model

import ghsetup.gh.Json

object PlanRenderer {
    fun text(plan: Plan): String = buildString {
        plan.changes.forEach { appendLine(line(it)) }
        plan.skipped.forEach { appendLine("${it.target}  skipped  (${it.reason})") }
        val n = plan.changes.groupingBy { it.kind }.eachCount()
        append("${n[ChangeKind.UPDATE] ?: 0} to change, ${n[ChangeKind.CREATE] ?: 0} to create, ")
        append("${n[ChangeKind.DELETE] ?: 0} to delete, ${n[ChangeKind.REPORT] ?: 0} reported, ")
        append("${n[ChangeKind.UNSUPPORTED] ?: 0} unsupported, ${plan.skipped.size} skipped")
    }

    fun text(results: List<ApplyResult>): String = buildString {
        results.forEach { r ->
            val head = (if (r.ok) "OK      " else "FAILED  ") + "${r.change.target}  ${r.change.area}  ${r.change.kind}  ${r.change.key}"
            appendLine(head + (r.error?.let { " — $it" } ?: "") + (r.note?.let { "  ($it)" } ?: ""))
        }
        append("${results.count { it.ok }} applied, ${results.count { !it.ok }} failed")
    }

    fun json(plan: Plan): String = Json.writerWithDefaultPrettyPrinter().writeValueAsString(
        mapOf(
            "changes" to plan.changes.map {
                mapOf("target" to it.target.toString(), "area" to it.area, "kind" to it.kind.name, "key" to it.key,
                    "before" to it.before, "after" to it.after, "note" to it.note)
            },
            "skipped" to plan.skipped.map { mapOf("target" to it.target.toString(), "reason" to it.reason) },
        )
    )

    private fun line(c: Change): String {
        val base = "${c.target}  ${c.area}  ${c.kind}"
        if (c.kind == ChangeKind.UNSUPPORTED) return "$base  (${c.note})"
        val detail = when {
            c.kind == ChangeKind.UPDATE && c.after is Map<*, *> && c.key == "*" -> {
                val before = c.before as? Map<*, *> ?: emptyMap<Any, Any>()
                " {" + (c.after as Map<*, *>).entries.joinToString(", ") { (k, v) -> "$k: ${show(before[k])} → ${show(v)}" } + "}"
            }
            c.kind == ChangeKind.UPDATE && c.before != null && c.before !is Map<*, *> -> " ${show(c.before)} → ${show(c.after)}"
            else -> ""
        }
        return "$base  ${c.key}$detail" + (c.note?.let { "  ($it)" } ?: "")
    }

    private fun show(v: Any?): String = when (v) {
        null -> "unset"
        is String -> if (v.length > 60) v.take(57) + "..." else v
        else -> v.toString()
    }
}
