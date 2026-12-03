package ghsetup.areas

import com.fasterxml.jackson.databind.JsonNode
import ghsetup.config.ConfigException
import ghsetup.engine.Discovery
import ghsetup.engine.RepoFileWriter
import ghsetup.gh.Json
import ghsetup.model.ApplyResult
import ghsetup.model.Change
import ghsetup.model.ChangeKind
import ghsetup.model.DiffOptions
import java.security.MessageDigest

/** Standard repo files rendered from templates. Compared by git blob SHA; delivered by PR. */
class FilesArea(private val templates: (String) -> String? = ::classpathTemplate) : Area {
    override val key = "files"
    override val scope = Scope.REPO
    override val applyAsBatch = true

    companion object {
        const val BRANCH = "ghsetup/standard-files"
        private val placeholder = Regex("""\{\{\s*([A-Za-z0-9_]+)\s*}}""")

        fun classpathTemplate(name: String): String? =
            FilesArea::class.java.getResourceAsStream("/templates/$name")?.use { it.readBytes().toString(Charsets.UTF_8) }

        /** Loads and renders a template with LF line endings. */
        fun renderTemplate(name: String, vars: Map<String, String>, templates: (String) -> String? = ::classpathTemplate): String {
            val text = templates(name) ?: throw ConfigException("files: template '$name' not found")
            return RepoFileWriter.lf(placeholder.replace(text) { m ->
                vars[m.groupValues[1]] ?: throw ConfigException("files: unknown placeholder {{${m.groupValues[1]}}} in $name")
            })
        }

        fun blobSha(content: String): String {
            val bytes = content.toByteArray(Charsets.UTF_8)
            val md = MessageDigest.getInstance("SHA-1")
            md.update("blob ${bytes.size}\u0000".toByteArray(Charsets.UTF_8)); md.update(bytes)
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        fun vars(repo: RepoInfo, extra: Map<*, *>?, defaultBranch: String? = repo.defaultBranch): Map<String, String> =
            mapOf("org" to repo.org, "repo" to repo.name, "default_branch" to (defaultBranch ?: "develop")) +
                (extra ?: emptyMap<String, String>()).entries.associate { it.key.toString() to it.value.toString() }

        /** Renders every configured file for [repo]: path → content. */
        fun renderAll(
            desired: Any?, repo: RepoInfo, templates: (String) -> String? = ::classpathTemplate, defaultBranch: String? = repo.defaultBranch,
        ): Map<String, String> =
            asList(desired, "files").map { asMap(it, "files item") }.associate { f ->
                val path = f["path"]?.toString() ?: throw ConfigException("files: every item needs a path")
                val template = f["template"]?.toString() ?: throw ConfigException("files: '$path' needs a template")
                path to renderTemplate(template, vars(repo, f["vars"] as? Map<*, *>, defaultBranch), templates)
            }
    }

    private fun tree(ctx: AreaContext, ref: String): Map<String, String> =
        ctx.gh.getOrNull("repos/${ctx.r.fullName}/git/trees/$ref?recursive=1")?.path("tree")
            ?.filter { it.path("type").asText() == "blob" }?.associate { it.path("path").asText() to it.path("sha").asText() }
            ?: emptyMap()

    override fun read(ctx: AreaContext): JsonNode {
        if (ctx.r.empty) return Json.valueToTree(mapOf("empty" to true))
        val pr = Discovery.openPr(ctx.gh, ctx.r, BRANCH)
        return Json.valueToTree(mapOf(
            "empty" to false,
            "tree" to tree(ctx, ctx.r.defaultBranch ?: "HEAD"),
            "pr" to pr,
            "prTree" to if (pr != null) tree(ctx, BRANCH) else emptyMap(),
        ))
    }

    override fun diff(ctx: AreaContext, desired: Any?, live: JsonNode, opts: DiffOptions): List<Change> {
        val rendered = renderAll(desired, ctx.r, templates, ctx.defaultBranchAfter)
        val pr = live.path("pr").takeIf { it.isInt }?.asInt()
        return rendered.mapNotNull { (path, content) ->
            val sha = blobSha(content)
            val have = live.path("tree").path(path).takeIf { it.isTextual }?.asText()
            when {
                have == sha -> null
                pr != null && live.path("prTree").path(path).asText() == sha ->
                    Change(ctx.target, key, ChangeKind.REPORT, path, have, mapOf("path" to path), "awaiting merge in PR #$pr")
                have == null -> Change(ctx.target, key, ChangeKind.CREATE, path, null, mapOf("path" to path, "content" to content))
                else -> Change(ctx.target, key, ChangeKind.UPDATE, path, have, mapOf("path" to path, "content" to content))
            }
        }
    }

    override fun apply(ctx: AreaContext, changes: List<Change>): List<ApplyResult> {
        val files = changes.associate { c -> c.key to (c.after as Map<*, *>)["content"].toString() }
        val out = RepoFileWriter.write(ctx.gh, ctx.r, BRANCH, files, "chore: add standard repository files",
            "Apply standard repository files", "Files from the kaizen-inc standard (ghsetup):\n\n" + files.keys.joinToString("\n") { "- `$it`" })
        return changes.map { ApplyResult(it, true, note = out.prUrl ?: "written directly") }
    }

    override fun toConfig(ctx: AreaContext, live: JsonNode): Any? = null
}
