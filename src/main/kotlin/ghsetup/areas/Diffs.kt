package ghsetup.areas

import com.fasterxml.jackson.databind.JsonNode
import ghsetup.gh.Json
import ghsetup.model.Change
import ghsetup.model.ChangeKind
import ghsetup.model.DiffOptions

/** JSON node → plain Kotlin value (maps, lists, strings, longs, booleans, null). */
fun JsonNode?.plain(): Any? =
    if (this == null || isMissingNode || isNull) null else norm(Json.convertValue(this, Any::class.java))

/** Normalises numbers to Long, recursively, so YAML and JSON values compare equal. */
fun norm(v: Any?): Any? = when (v) {
    is Int -> v.toLong()
    is Short -> v.toLong()
    is Byte -> v.toLong()
    is List<*> -> v.map { norm(it) }
    is Map<*, *> -> v.entries.associate { (k, x) -> k.toString() to norm(x) }
    else -> v
}

/** Compares a flat map of desired settings with the live object. */
fun scalarDiff(
    ctx: AreaContext,
    area: String,
    desired: Map<String, Any?>,
    live: JsonNode,
    readOnly: Set<String> = emptySet(),
    readOnlyNote: String = "not settable via API",
): List<Change> {
    val out = mutableListOf<Change>()
    val before = LinkedHashMap<String, Any?>()
    val after = LinkedHashMap<String, Any?>()
    for ((k, want) in desired) {
        if (want == null) continue
        val have = live.get(k).plain()
        if (norm(want) == have) continue
        if (k in readOnly) {
            out += Change(ctx.target, area, ChangeKind.REPORT, k, have, want, readOnlyNote)
        } else {
            before[k] = have; after[k] = want
        }
    }
    if (after.isNotEmpty()) out.add(0, Change(ctx.target, area, ChangeKind.UPDATE, "*", before, after))
    return out
}

/** Diffs lists of named items: missing → CREATE, differing → UPDATE, extra → REPORT (DELETE with prune). */
fun namedListDiff(
    ctx: AreaContext,
    area: String,
    desired: List<Map<String, Any?>>,
    live: List<Map<String, Any?>>,
    opts: DiffOptions,
    compare: Set<String>,
    keyOf: (Map<String, Any?>) -> String = { it["name"].toString().lowercase() },
): List<Change> {
    val out = mutableListOf<Change>()
    val liveBy = live.associateBy(keyOf)
    val wanted = HashSet<String>()
    for (d in desired) {
        val k = keyOf(d); wanted += k
        val l = liveBy[k]
        val name = d["name"].toString()
        when {
            l == null -> out += Change(ctx.target, area, ChangeKind.CREATE, name, null, d)
            compare.any { f -> d[f] != null && norm(d[f]) != norm(l[f]) } ->
                out += Change(ctx.target, area, ChangeKind.UPDATE, name, l, d)
        }
    }
    for ((k, l) in liveBy) if (k !in wanted) {
        out += if (opts.prune) Change(ctx.target, area, ChangeKind.DELETE, l["name"].toString(), l, null)
        else Change(ctx.target, area, ChangeKind.REPORT, l["name"].toString(), l, null, "not in standard")
    }
    return out
}

@Suppress("UNCHECKED_CAST")
fun asMap(v: Any?, where: String): Map<String, Any?> = when (v) {
    null -> emptyMap()
    is Map<*, *> -> v as Map<String, Any?>
    else -> throw ghsetup.config.ConfigException("$where must be a mapping")
}

@Suppress("UNCHECKED_CAST")
fun asList(v: Any?, where: String): List<Any?> = when (v) {
    null -> emptyList()
    is List<*> -> v as List<Any?>
    else -> throw ghsetup.config.ConfigException("$where must be a list")
}

/** A list of named items; plain strings become `{name: s}`. */
@Suppress("UNCHECKED_CAST")
fun asNamedList(v: Any?, where: String): List<Map<String, Any?>> = asList(v, where).map {
    when (it) {
        is String -> mapOf("name" to it)
        is Map<*, *> -> (it as Map<String, Any?>).also { m ->
            if (m["name"] == null) throw ghsetup.config.ConfigException("$where: every item needs a name")
        }
        else -> throw ghsetup.config.ConfigException("$where: items must be names or mappings")
    }
}
