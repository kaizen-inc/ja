package ghsetup.testing

import ghsetup.gh.GhClient
import ghsetup.gh.ProcResult
import java.util.Base64
import kotlin.io.path.Path

/**
 * Routes gh commands to canned responses. Unrouted GETs answer 404; unrouted writes answer `{}`.
 * Keys: "GET path", "PATCH path", …, "PAGED path", "GRAPHQL", "RUN <args…>".
 */
class FakeGh {
    private val routes = LinkedHashMap<String, (Call) -> ProcResult>()
    var scopes = setOf("admin:org", "repo", "workflow", "gist")
    val executor = FakeExecutor { dispatch(it) }
    val client = GhClient(Path("gh"), executor)

    fun on(key: String, json: String) = apply { routes[key] = { ProcResult(0, json, "") } }
    fun on(key: String, handler: (Call) -> ProcResult) = apply { routes[key] = handler }
    fun get(path: String, json: String) = on("GET $path", json)
    fun paged(path: String, itemsJson: String) = on("PAGED $path", "[$itemsJson]")
    fun fail(key: String, status: Int, msg: String) =
        apply { routes[key] = { ProcResult(1, "", "gh: $msg (HTTP $status)") } }
    fun file(repo: String, path: String, content: String, ref: String) = get(
        "repos/$repo/contents/$path?ref=$ref",
        """{"sha":"sha-$path","content":"${Base64.getEncoder().encodeToString(content.toByteArray())}"}""",
    )

    /** Non-GET api calls and gh run calls, as "METHOD path" / "RUN args". */
    val writes: List<String> get() = executor.calls.mapNotNull { keyOf(it.cmd) }
        .filter { !it.startsWith("GET ") && !it.startsWith("PAGED ") && it != "SCOPES" && it != "RATE" && it != "GRAPHQL" }
    fun callsTo(key: String): List<Call> = executor.calls.filter { keyOf(it.cmd) == key }

    private fun keyOf(cmd: List<String>): String? {
        if (cmd.size < 2) return null
        if (cmd[1] != "api") return "RUN " + cmd.drop(1).joinToString(" ")
        return when {
            cmd.getOrNull(2) == "--include" -> "SCOPES"
            cmd.getOrNull(2) == "rate_limit" -> "RATE"
            cmd.getOrNull(2) == "graphql" -> "GRAPHQL"
            cmd.getOrNull(2) == "--paginate" -> "PAGED ${cmd[4]}"
            cmd.getOrNull(2) == "--method" -> "${cmd[3]} ${cmd[4]}"
            else -> null
        }
    }

    private fun dispatch(c: Call): ProcResult {
        val key = keyOf(c.cmd) ?: error("unexpected command ${c.cmd}")
        routes[key]?.let { return it(c) }
        return when {
            key == "SCOPES" -> ProcResult(0, "HTTP/2.0 200 OK\nX-Oauth-Scopes: ${scopes.joinToString(", ")}\n\n{}", "")
            key == "RATE" -> ProcResult(0, """{"resources":{"core":{"remaining":4999}}}""", "")
            key.startsWith("GET ") -> ProcResult(1, "", "gh: Not Found (HTTP 404)")
            key.startsWith("PAGED ") -> ProcResult(0, "[[]]", "")
            key == "GRAPHQL" -> error("unrouted graphql call: ${c.stdin}")
            else -> ProcResult(0, "{}", "")
        }
    }
}
