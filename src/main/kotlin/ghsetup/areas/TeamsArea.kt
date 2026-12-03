package ghsetup.areas

import com.fasterxml.jackson.databind.JsonNode
import ghsetup.gh.Json
import ghsetup.model.ApplyResult
import ghsetup.model.Change
import ghsetup.model.ChangeKind
import ghsetup.model.DiffOptions

/** Org teams, their members and roles, and their repo permissions. */
class TeamsArea : Area {
    override val key = "teams"
    override val scope = Scope.ORG
    private val roleNames = mapOf("read" to "pull", "write" to "push")

    override fun read(ctx: AreaContext): JsonNode {
        val o = ctx.org.login
        val teams = ctx.gh.restPaged("orgs/$o/teams?per_page=100").map { t ->
            val slug = t.path("slug").asText()
            val members = linkedMapOf<String, String>()
            ctx.gh.restPaged("orgs/$o/teams/$slug/members?role=maintainer&per_page=100").forEach { members[it.path("login").asText().lowercase()] = "maintainer" }
            ctx.gh.restPaged("orgs/$o/teams/$slug/members?role=member&per_page=100").forEach { members.putIfAbsent(it.path("login").asText().lowercase(), "member") }
            val repos = ctx.gh.restPaged("orgs/$o/teams/$slug/repos?per_page=100").associate {
                val role = it.path("role_name").asText()
                it.path("name").asText() to (roleNames[role] ?: role)
            }
            linkedMapOf(
                "name" to t.path("name").asText(), "slug" to slug,
                "description" to t.path("description").asText(""), "privacy" to t.path("privacy").asText("closed"),
                "parent" to t.path("parent").takeIf { it.isObject }?.path("name")?.asText(),
                "members" to members, "repos" to repos,
            )
        }
        return Json.valueToTree(teams)
    }

    @Suppress("UNCHECKED_CAST")
    override fun diff(ctx: AreaContext, desired: Any?, live: JsonNode, opts: DiffOptions): List<Change> {
        val want = asNamedList(desired, "teams").map { w ->
            w + ("members" to (w["members"] as Map<String, Any?>?)?.mapKeys { it.key.lowercase() })
        }
        val have = live.map { it.plain() as Map<String, Any?> }
        val out = namedListDiff(ctx, key, want, have, opts, compare = setOf("description", "privacy", "parent")).toMutableList()
        val haveBy = have.associateBy { it["name"].toString().lowercase() }
        for (w in want) {
            val h = haveBy[w["name"].toString().lowercase()] ?: continue
            val slug = h["slug"].toString()
            for (part in listOf("members", "repos")) {
                val wm = w[part] as Map<String, Any?>? ?: continue
                val hm = h[part] as Map<String, Any?>? ?: emptyMap()
                val k = "${w["name"]}.$part"
                for ((who, role) in wm) if (hm[who] != role) {
                    out += Change(ctx.target, key, ChangeKind.UPDATE, "$k.$who", hm[who]?.let { mapOf("slug" to slug, "value" to it) },
                        mapOf("slug" to slug, "value" to role))
                }
                for ((who, role) in hm) if (who !in wm) {
                    val before = mapOf("slug" to slug, "value" to role)
                    out += if (opts.prune) Change(ctx.target, key, ChangeKind.DELETE, "$k.$who", before, null)
                    else Change(ctx.target, key, ChangeKind.REPORT, "$k.$who", before, null, "not in standard")
                }
            }
        }
        return out
    }

    override fun apply(ctx: AreaContext, changes: List<Change>): List<ApplyResult> {
        val o = ctx.org.login
        fun grant(slug: String, part: String, who: String, value: Any?) = when (part) {
            "members" -> ctx.gh.rest("PUT", "orgs/$o/teams/$slug/memberships/$who", mapOf("role" to value))
            else -> ctx.gh.rest("PUT", "orgs/$o/teams/$slug/repos/$o/$who", mapOf("permission" to value))
        }
        fun parentId(name: Any?): Long? = name?.let { n ->
            ctx.gh.restPaged("orgs/$o/teams?per_page=100").firstOrNull { it.path("name").asText().equals(n.toString(), true) }
                ?.path("id")?.asLong() ?: error("parent team '$n' not found")
        }
        val teamLevel = changes.filter { !it.key.contains('.') }
        val nested = changes.filter { it.key.contains('.') }
        val results = mutableListOf<ApplyResult>()
        for (c in teamLevel.sortedBy { if (it.kind == ChangeKind.CREATE) 0 else 1 }) {
            when (c.kind) {
                ChangeKind.CREATE -> {
                    val t = c.after as Map<*, *>
                    val created = ctx.gh.rest("POST", "orgs/$o/teams", buildMap {
                        put("name", t["name"]); t["description"]?.let { put("description", it) }
                        put("privacy", t["privacy"] ?: "closed"); parentId(t["parent"])?.let { put("parent_team_id", it) }
                    })
                    val slug = created.path("slug").asText()
                    (t["members"] as Map<*, *>?)?.forEach { (who, role) -> grant(slug, "members", who.toString(), role) }
                    (t["repos"] as Map<*, *>?)?.forEach { (repo, perm) -> grant(slug, "repos", repo.toString(), perm) }
                }
                ChangeKind.UPDATE -> {
                    val t = c.after as Map<*, *>
                    val slug = (c.before as Map<*, *>)["slug"].toString()
                    ctx.gh.rest("PATCH", "orgs/$o/teams/$slug", buildMap {
                        put("name", t["name"]); t["description"]?.let { put("description", it) }; t["privacy"]?.let { put("privacy", it) }
                        if (t.containsKey("parent")) put("parent_team_id", parentId(t["parent"]))
                    })
                }
                ChangeKind.DELETE -> ctx.gh.rest("DELETE", "orgs/$o/teams/${(c.before as Map<*, *>)["slug"]}")
                else -> error("unexpected ${c.kind}")
            }
            results += ApplyResult(c, true)
        }
        for (c in nested) {
            val (_, part, who) = c.key.split('.', limit = 3).let { Triple(it[0], it[1], it[2]) }
            val slug = ((c.after ?: c.before) as Map<*, *>)["slug"].toString()
            if (c.kind == ChangeKind.DELETE) {
                if (part == "members") ctx.gh.rest("DELETE", "orgs/$o/teams/$slug/memberships/$who")
                else ctx.gh.rest("DELETE", "orgs/$o/teams/$slug/repos/$o/$who")
            } else {
                grant(slug, part, who, (c.after as Map<*, *>)["value"])
            }
            results += ApplyResult(c, true)
        }
        return results
    }

    override fun toConfig(ctx: AreaContext, live: JsonNode): Any? = live.map { t ->
        (t.plain() as Map<*, *>).filterKeys { it != "slug" }.filterValues { it != null }
    }
}
