package ghsetup.areas

import com.fasterxml.jackson.databind.JsonNode
import ghsetup.gh.Json
import ghsetup.model.ApplyResult
import ghsetup.model.Change
import ghsetup.model.ChangeKind
import ghsetup.model.DiffOptions

/** Org Projects (v2): projects by title, custom fields, repo links. Never deletes a project. */
class ProjectsArea : Area {
    override val key = "projects"
    override val scope = Scope.ORG
    override val requiredScopes = setOf("project")

    private val builtIn = setOf(
        "Title", "Assignees", "Status", "Labels", "Linked pull requests", "Milestone", "Repository", "Reviewers",
        "Parent issue", "Sub-issues progress", "Tracks", "Tracked by",
    )

    private val query = """
        query(${'$'}login:String!){ organization(login:${'$'}login){ id projectsV2(first:100){ nodes{ id title
          fields(first:50){ nodes{ ... on ProjectV2FieldCommon{ name dataType } ... on ProjectV2SingleSelectField{ options{ name } } } }
          repositories(first:100){ nodes{ name } } } } } }
    """.trimIndent()

    override fun read(ctx: AreaContext): JsonNode {
        val org = ctx.gh.graphql(query, mapOf("login" to ctx.org.login)).path("organization")
        val projects = org.path("projectsV2").path("nodes").map { p ->
            mapOf(
                "id" to p.path("id").asText(), "title" to p.path("title").asText(),
                "fields" to p.path("fields").path("nodes").filter { it.has("name") }.map { f ->
                    buildMap<String, Any?> {
                        put("name", f.path("name").asText()); put("type", f.path("dataType").asText())
                        if (f.has("options")) put("options", f.path("options").map { it.path("name").asText() })
                    }
                },
                "repos" to p.path("repositories").path("nodes").map { it.path("name").asText() },
            )
        }
        return Json.valueToTree(mapOf("ownerId" to org.path("id").asText(), "projects" to projects))
    }

    @Suppress("UNCHECKED_CAST")
    override fun diff(ctx: AreaContext, desired: Any?, live: JsonNode, opts: DiffOptions): List<Change> {
        val want = asList(desired, "projects").map { asMap(it, "projects item") }
        val have = (live.path("projects").plain() as List<Map<String, Any?>>?).orEmpty()
        val haveBy = have.associateBy { it["title"].toString().lowercase() }
        val ownerId = live.path("ownerId").asText()
        val out = mutableListOf<Change>()
        for (w in want) {
            val title = w["title"]?.toString() ?: throw ghsetup.config.ConfigException("projects: every project needs a title")
            val h = haveBy[title.lowercase()]
            if (h == null) {
                out += Change(ctx.target, key, ChangeKind.CREATE, title, null, w + ("ownerId" to ownerId)); continue
            }
            val pid = h["id"]
            val hFields = (h["fields"] as List<Map<String, Any?>>).associateBy { it["name"].toString().lowercase() }
            for (f in asList(w["fields"], "projects.$title.fields").map { asMap(it, "field") }) {
                val name = f["name"].toString()
                val hf = hFields[name.lowercase()]
                when {
                    hf == null -> out += Change(ctx.target, key, ChangeKind.CREATE, "$title.fields.$name", null, f + ("projectId" to pid))
                    f["options"] != null -> {
                        val missing = (f["options"] as List<*>).map { it.toString() } - (hf["options"] as List<*>? ?: emptyList<Any>()).map { it.toString() }.toSet()
                        if (missing.isNotEmpty()) out += Change(ctx.target, key, ChangeKind.REPORT, "$title.fields.$name", hf, f,
                            "missing options ${missing.joinToString(", ")}; edit options in the GitHub UI")
                    }
                }
            }
            val wantRepos = w["repos"]?.let { asList(it, "projects.$title.repos").map { r -> r.toString() } }
            if (wantRepos != null) {
                val hRepos = (h["repos"] as List<*>).map { it.toString() }
                wantRepos.filter { it !in hRepos }.forEach {
                    out += Change(ctx.target, key, ChangeKind.CREATE, "$title.repos.$it", null, mapOf("projectId" to pid, "repo" to it))
                }
                hRepos.filter { it !in wantRepos }.forEach {
                    val before = mapOf("projectId" to pid, "repo" to it)
                    out += if (opts.prune) Change(ctx.target, key, ChangeKind.DELETE, "$title.repos.$it", before, null)
                    else Change(ctx.target, key, ChangeKind.REPORT, "$title.repos.$it", before, null, "not in standard")
                }
            }
        }
        val wanted = want.map { it["title"].toString().lowercase() }.toSet()
        have.filter { it["title"].toString().lowercase() !in wanted }.forEach {
            out += Change(ctx.target, key, ChangeKind.REPORT, it["title"].toString(), it, null, "not in standard (projects are never deleted)")
        }
        return out
    }

    override fun apply(ctx: AreaContext, changes: List<Change>): List<ApplyResult> {
        fun repoId(name: String) = ctx.gh.rest("GET", "repos/${ctx.org.login}/$name").path("node_id").asText()
        fun createField(pid: Any?, f: Map<*, *>) {
            val type = f["type"]?.toString() ?: "TEXT"
            val opts = (f["options"] as List<*>?)?.map { mapOf("name" to it.toString(), "color" to "GRAY", "description" to "") }
            ctx.gh.graphql(
                "mutation(\$p:ID!,\$t:ProjectV2CustomFieldType!,\$n:String!,\$o:[ProjectV2SingleSelectFieldOptionInput!]){ createProjectV2Field(input:{projectId:\$p,dataType:\$t,name:\$n,singleSelectOptions:\$o}){ clientMutationId } }",
                mapOf("p" to pid, "t" to type, "n" to f["name"], "o" to opts),
            )
        }
        fun link(pid: Any?, repo: String, unlink: Boolean = false) {
            val m = if (unlink) "unlinkProjectV2FromRepository" else "linkProjectV2ToRepository"
            ctx.gh.graphql("mutation(\$p:ID!,\$r:ID!){ $m(input:{projectId:\$p,repositoryId:\$r}){ clientMutationId } }",
                mapOf("p" to pid, "r" to repoId(repo)))
        }
        return changes.map { c ->
            val a = (c.after ?: c.before) as Map<*, *>
            when {
                c.kind == ChangeKind.CREATE && !c.key.contains('.') -> {
                    val pid = ctx.gh.graphql("mutation(\$o:ID!,\$t:String!){ createProjectV2(input:{ownerId:\$o,title:\$t}){ projectV2{ id } } }",
                        mapOf("o" to a["ownerId"], "t" to a["title"])).path("createProjectV2").path("projectV2").path("id").asText()
                    (a["fields"] as List<*>?)?.forEach { createField(pid, it as Map<*, *>) }
                    (a["repos"] as List<*>?)?.forEach { link(pid, it.toString()) }
                }
                c.key.contains(".fields.") -> createField(a["projectId"], a)
                c.key.contains(".repos.") -> link(a["projectId"], a["repo"].toString(), unlink = c.kind == ChangeKind.DELETE)
                else -> error("unexpected projects change ${c.key}")
            }
            ApplyResult(c, true)
        }
    }

    override fun toConfig(ctx: AreaContext, live: JsonNode): Any? = live.path("projects").map { p ->
        mapOf(
            "title" to p.path("title").asText(),
            "fields" to p.path("fields").filter { it.path("name").asText() !in builtIn }.map { it.plain() },
            "repos" to p.path("repos").map { it.asText() },
        )
    }
}
