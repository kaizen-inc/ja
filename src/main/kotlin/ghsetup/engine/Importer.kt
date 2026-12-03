package ghsetup.engine

import ghsetup.areas.Area
import ghsetup.areas.AreaContext
import ghsetup.areas.Scope
import ghsetup.areas.norm
import ghsetup.config.Yaml
import ghsetup.gh.GhApiException
import ghsetup.gh.GhClient
import ghsetup.model.Skipped
import ghsetup.model.Target
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

object Proposals {
    private val perRepoOnly = setOf("settings.description", "settings.homepage", "settings.topics", "settings.visibility")
    private object Absent

    /** Values shared by at least [threshold] of repos. */
    fun shared(perRepo: Map<String, Map<String, Any?>>, threshold: Double = 0.6): Map<String, Any?> {
        val need = perRepo.size * threshold
        @Suppress("UNCHECKED_CAST")
        fun sharedOf(values: List<Any?>, path: String): Any? {
            if (path in perRepoOnly) return Absent
            val present = values.filter { it !== Absent && it != null }
            if (present.isEmpty()) return Absent
            if (present.all { it is Map<*, *> }) {
                val maps = values.map { it as? Map<String, Any?> }
                val keys = maps.filterNotNull().flatMap { it.keys }.distinct()
                val out = LinkedHashMap<String, Any?>()
                for (k in keys) {
                    val v = sharedOf(maps.map { m -> if (m != null && m.containsKey(k)) m[k] else Absent }, if (path.isEmpty()) k else "$path.$k")
                    if (v !== Absent) out[k] = v
                }
                return if (out.isEmpty()) Absent else out
            }
            if (present.all { it is List<*> && it.all { x -> x is Map<*, *> && x["name"] != null } } &&
                present.any { (it as List<*>).isNotEmpty() }) {
                val items = present.flatMap { (it as List<Map<String, Any?>>) }
                val byName = items.groupBy { it["name"].toString().lowercase() }
                val kept = byName.filter { (_, v) -> v.size >= need }.values.map { group ->
                    group.groupingBy { norm(it) }.eachCount().maxByOrNull { it.value }!!.key
                }
                return if (kept.isEmpty()) Absent else kept
            }
            val (value, count) = values.filter { it !== Absent }.groupingBy { norm(it) }.eachCount()
                .maxByOrNull { it.value } ?: return Absent
            return if (value != null && count >= need) value else Absent
        }
        @Suppress("UNCHECKED_CAST")
        return (sharedOf(perRepo.values.toList(), "") as? Map<String, Any?>) ?: emptyMap()
    }

    /** What [repoConfig] has that differs from [base]. */
    @Suppress("UNCHECKED_CAST")
    fun differences(repoConfig: Map<String, Any?>, base: Map<String, Any?>): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        for ((k, v) in repoConfig) {
            val b = base[k]
            when {
                v is Map<*, *> && b is Map<*, *> ->
                    differences(v as Map<String, Any?>, b as Map<String, Any?>).takeIf { it.isNotEmpty() }?.let { out[k] = it }
                norm(v) != norm(b) && v != null && !(v is Collection<*> && v.isEmpty() && b == null) -> out[k] = v
            }
        }
        return out
    }
}

data class ImportSummary(val repos: Int, val skipped: List<Skipped>, val files: List<Path>)

/** Reads live state and proposes a standard from what most repos already share. */
class Importer(private val gh: GhClient, private val areas: List<Area>) {
    fun run(org: String, repo: String?, outDir: Path, log: (String) -> Unit = {}): ImportSummary {
        val info = Discovery.orgInfo(gh, org)
        val skipped = mutableListOf<Skipped>()
        val orgCtx = AreaContext(gh, info, null)
        val haveProjectScope = runCatching { "project" in gh.scopes() }.getOrDefault(false)
        val orgSections = LinkedHashMap<String, Any?>()
        if (repo == null) for (a in areas.filter { it.scope == Scope.ORG }) {
            if (a.requiredScopes.isNotEmpty() && !haveProjectScope) { log("Skipped ${a.key}: needs scopes ${a.requiredScopes}"); continue }
            readConfig(a, orgCtx)?.let { orgSections[a.key] = it }
        }
        val perRepo = LinkedHashMap<String, Map<String, Any?>>()
        for (r in Discovery.repos(gh, org, repo)) {
            if (r.archived) { skipped += Skipped(Target(org, r.name), "archived"); continue }
            log("Reading ${r.fullName}")
            val ctx = AreaContext(gh, info, r)
            perRepo[r.name] = areas.filter { it.scope == Scope.REPO }
                .mapNotNull { a -> readConfig(a, ctx)?.let { a.key to it } }.toMap()
        }
        val shared = Proposals.shared(perRepo)
        val outliers = perRepo.mapValues { (_, cfg) -> Proposals.differences(cfg, shared) }.filterValues { it.isNotEmpty() }
        outDir.createDirectories()
        val std = outDir.resolve("proposed-standard.yml")
        std.writeText("# Proposed from ${perRepo.size} ${org} repos by `ghsetup import`. Review before copying into standard.yml.\n" +
            Yaml.writeValueAsString(mapOf("repo" to shared, "orgs" to mapOf(org to orgSections))))
        val out = outDir.resolve("outliers.yml")
        out.writeText("# Where each repo differs from proposed-standard.yml: fix to standard, or keep with `ghsetup except`.\n" +
            Yaml.writeValueAsString(outliers))
        return ImportSummary(perRepo.size, skipped, listOf(std, out))
    }

    private fun readConfig(a: Area, ctx: AreaContext): Any? {
        if (a.unsupportedReason(ctx) != null) return null
        return try { a.toConfig(ctx, a.read(ctx)) } catch (e: GhApiException) { null }
    }
}
