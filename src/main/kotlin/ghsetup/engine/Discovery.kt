package ghsetup.engine

import com.fasterxml.jackson.databind.JsonNode
import ghsetup.areas.OrgInfo
import ghsetup.areas.RepoInfo
import ghsetup.config.RepoExceptions
import ghsetup.gh.GhClient
import java.util.Base64

data class ExceptionsSource(val exceptions: RepoExceptions?, val pendingPr: Int?)

object Discovery {
    const val EXCEPTIONS_PATH = ".github/ghsetup.yml"
    const val EXCEPTIONS_BRANCH = "ghsetup/exceptions"

    fun orgInfo(gh: GhClient, org: String): OrgInfo {
        val n = gh.rest("GET", "orgs/$org")
        return OrgInfo(n.path("login").asText(org), n.path("plan").path("name").asText("unknown").lowercase())
    }

    fun repos(gh: GhClient, org: String, repo: String? = null): List<RepoInfo> {
        val nodes = if (repo == null) gh.restPaged("orgs/$org/repos?type=all&per_page=100")
        else listOfNotNull(gh.getOrNull("repos/$org/$repo"))
        return nodes.map { toRepoInfo(gh, org, it) }.sortedBy { it.name.lowercase() }
    }

    fun toRepoInfo(gh: GhClient, org: String, n: JsonNode): RepoInfo {
        val name = n.path("name").asText()
        val defaultBranch = n.path("default_branch").takeIf { it.isTextual }?.asText()
        // `size` is in KB and can be 0 for tiny repos, so confirm emptiness with a branch listing. If that read
        // fails, assume not empty: "empty" allows direct writes to the default branch.
        val empty = n.path("size").asInt(0) == 0 &&
            (gh.getOrNull("repos/$org/$name/branches?per_page=1")?.let { it.isArray && it.size() == 0 } ?: false)
        return RepoInfo(org, name, n.path("private").asBoolean(), n.path("archived").asBoolean(), defaultBranch, empty,
            n.path("node_id").asText())
    }

    /** Reads `.github/ghsetup.yml`, preferring the version in an open exceptions PR. Throws ConfigException if invalid. */
    fun exceptions(gh: GhClient, repo: RepoInfo): ExceptionsSource {
        if (repo.empty) return ExceptionsSource(null, null)
        val pr = openPr(gh, repo, EXCEPTIONS_BRANCH)
        val ref = if (pr != null) EXCEPTIONS_BRANCH else repo.defaultBranch ?: return ExceptionsSource(null, null)
        val text = fileText(gh, repo, EXCEPTIONS_PATH, ref) ?: return ExceptionsSource(null, pr)
        return ExceptionsSource(RepoExceptions.parse(text, EXCEPTIONS_PATH), pr)
    }

    fun openPr(gh: GhClient, repo: RepoInfo, branch: String): Int? =
        gh.restPaged("repos/${repo.fullName}/pulls?state=open&head=${repo.org}:$branch&per_page=100")
            .firstOrNull()?.path("number")?.asInt()

    fun fileText(gh: GhClient, repo: RepoInfo, path: String, ref: String): String? =
        fileNode(gh, repo, path, ref)?.let { decode(it) }

    fun fileNode(gh: GhClient, repo: RepoInfo, path: String, ref: String): JsonNode? =
        gh.getOrNull("repos/${repo.fullName}/contents/$path?ref=$ref")?.takeIf { it.has("content") }

    fun decode(n: JsonNode): String =
        String(Base64.getMimeDecoder().decode(n.path("content").asText()), Charsets.UTF_8)
}
