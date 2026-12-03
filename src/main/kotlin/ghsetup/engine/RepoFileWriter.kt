package ghsetup.engine

import ghsetup.areas.RepoInfo
import ghsetup.gh.GhClient
import java.util.Base64

data class WriteOutcome(val prNumber: Int?, val prUrl: String?, val direct: Boolean)

/** Writes files to a repo: directly into an empty repo, otherwise on [branch] with a PR. Never writes the
 *  default branch of a non-empty repo. Content is written with LF line endings. */
object RepoFileWriter {
    fun write(
        gh: GhClient, repo: RepoInfo, branch: String, files: Map<String, String>,
        commitMessage: String, prTitle: String, prBody: String,
    ): WriteOutcome {
        val r = repo.fullName
        fun b64(s: String) = Base64.getEncoder().encodeToString(lf(s).toByteArray(Charsets.UTF_8))
        if (repo.empty) {
            files.forEach { (path, content) ->
                gh.rest("PUT", "repos/$r/contents/$path", mapOf("message" to commitMessage, "content" to b64(content)))
            }
            return WriteOutcome(null, null, direct = true)
        }
        // Re-read: an earlier step of the same apply may have changed the default branch.
        val base = gh.getOrNull("repos/$r")?.path("default_branch")?.takeIf { it.isTextual }?.asText()
            ?: repo.defaultBranch ?: error("$r has no default branch")
        val openPr = gh.restPaged("repos/$r/pulls?state=open&head=${repo.org}:$branch&per_page=100").firstOrNull()
        if (openPr == null) {
            val head = gh.rest("GET", "repos/$r/git/ref/heads/$base").path("object").path("sha").asText()
            if (gh.getOrNull("repos/$r/git/ref/heads/$branch") != null) {
                gh.rest("PATCH", "repos/$r/git/refs/heads/$branch", mapOf("sha" to head, "force" to true))
            } else {
                gh.rest("POST", "repos/$r/git/refs", mapOf("ref" to "refs/heads/$branch", "sha" to head))
            }
        }
        files.forEach { (path, content) ->
            val existing = Discovery.fileNode(gh, repo, path, branch)?.path("sha")?.asText()
            gh.rest("PUT", "repos/$r/contents/$path", buildMap {
                put("message", commitMessage); put("content", b64(content)); put("branch", branch)
                existing?.let { put("sha", it) }
            })
        }
        if (openPr != null) return WriteOutcome(openPr.path("number").asInt(), openPr.path("html_url").asText(), false)
        val pr = gh.rest("POST", "repos/$r/pulls", mapOf("title" to prTitle, "head" to branch, "base" to base, "body" to prBody))
        return WriteOutcome(pr.path("number").asInt(), pr.path("html_url").asText(), false)
    }

    fun lf(s: String) = s.replace("\r\n", "\n")
}
