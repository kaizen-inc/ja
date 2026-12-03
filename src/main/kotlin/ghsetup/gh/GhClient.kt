package ghsetup.gh

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.MissingNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import java.nio.file.Path

val Json: ObjectMapper = jacksonObjectMapper()

/** Talks to GitHub through the bundled `gh api`. GET responses are cached until any write. */
class GhClient(val gh: Path, private val exec: ProcessExecutor) {
    private val cache = HashMap<String, Any>()
    private val statusRe = Regex("""\(HTTP (\d{3})\)""")

    fun rest(method: String, path: String, body: Any? = null): JsonNode {
        val get = method.equals("GET", ignoreCase = true)
        if (get) (cache[path] as? JsonNode)?.let { return it } else cache.clear()
        val cmd = mutableListOf(gh.toString(), "api", "--method", method.uppercase(), path)
        val stdin = body?.let { cmd += listOf("--input", "-"); Json.writeValueAsString(it) }
        val r = exec.run(cmd, stdin)
        if (r.exitCode != 0) throw apiError(method, path, r)
        val node = parse(r.stdout)
        if (get) cache[path] = node
        return node
    }

    fun getOrNull(path: String): JsonNode? = try {
        rest("GET", path)
    } catch (e: GhApiException) {
        if (e.status == 404) null else throw e
    }

    fun restPaged(path: String): List<JsonNode> {
        @Suppress("UNCHECKED_CAST")
        (cache["paged:$path"] as? List<JsonNode>)?.let { return it }
        val r = exec.run(listOf(gh.toString(), "api", "--paginate", "--slurp", path))
        if (r.exitCode != 0) throw apiError("GET", path, r)
        val pages = parse(r.stdout)
        val items = pages.flatMap { page -> if (page.isArray) page.toList() else listOf(page) }
        cache["paged:$path"] = items
        return items
    }

    /** Runs a GraphQL query and returns its `data`. */
    fun graphql(query: String, variables: Map<String, Any?> = emptyMap()): JsonNode {
        if (!query.trimStart().startsWith("query")) cache.clear()
        val body = Json.writeValueAsString(mapOf("query" to query, "variables" to variables))
        val r = exec.run(listOf(gh.toString(), "api", "graphql", "--input", "-"), body)
        if (r.exitCode != 0) throw apiError("POST", "graphql", r)
        val node = parse(r.stdout)
        val errors = node.path("errors")
        if (errors.isArray && errors.size() > 0) {
            throw GhApiException(null, "GraphQL: " + errors.joinToString("; ") { it.path("message").asText() })
        }
        return node.path("data")
    }

    /** Runs any gh command (e.g. `secret set`). Treated as a write. */
    fun run(args: List<String>, stdin: String? = null, cwd: Path? = null): ProcResult {
        cache.clear()
        return exec.run(listOf(gh.toString()) + args, stdin, cwd)
    }

    fun passthrough(args: List<String>): Int = exec.runInteractive(listOf(gh.toString()) + args)

    fun scopes(): Set<String> {
        val r = exec.run(listOf(gh.toString(), "api", "--include", "user"))
        if (r.exitCode != 0) throw apiError("GET", "user", r)
        val header = r.stdout.lineSequence()
            .takeWhile { it.isNotBlank() }
            .firstOrNull { it.lowercase().startsWith("x-oauth-scopes:") } ?: return emptySet()
        return header.substringAfter(':').split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    fun rateRemaining(): Int? = runCatching {
        exec.run(listOf(gh.toString(), "api", "rate_limit")).takeIf { it.exitCode == 0 }
            ?.let { parse(it.stdout).path("resources").path("core").path("remaining").asInt() }
    }.getOrNull()

    private fun parse(s: String): JsonNode = if (s.isBlank()) MissingNode.getInstance() else Json.readTree(s)

    private fun apiError(method: String, path: String, r: ProcResult): GhApiException {
        val status = statusRe.find(r.stderr)?.groupValues?.get(1)?.toInt()
        val msg = r.stderr.lineSequence().map { it.removePrefix("gh: ").trim() }.firstOrNull { it.isNotEmpty() }
            ?: "exit ${r.exitCode}"
        return GhApiException(status, "$method $path: $msg")
    }
}
