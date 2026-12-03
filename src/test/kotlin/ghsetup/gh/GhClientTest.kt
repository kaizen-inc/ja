package ghsetup.gh

import ghsetup.testing.FakeExecutor
import kotlin.io.path.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class GhClientTest {
    @Test fun `rest builds gh api command with body on stdin`() {
        val fx = FakeExecutor.always(ProcResult(0, """{"id":1}""", ""))
        val node = GhClient(Path("gh"), fx).rest("PATCH", "repos/o/r", mapOf("has_wiki" to false))
        assertEquals(listOf("gh", "api", "--method", "PATCH", "repos/o/r", "--input", "-"), fx.calls[0].cmd)
        assertEquals("""{"has_wiki":false}""", fx.calls[0].stdin)
        assertEquals(1, node["id"].asInt())
    }

    @Test fun `http status parsed from stderr`() {
        val fx = FakeExecutor.always(ProcResult(1, "", "gh: Not Found (HTTP 404)"))
        assertEquals(404, assertFailsWith<GhApiException> { GhClient(Path("gh"), fx).rest("GET", "repos/o/x") }.status)
        assertNull(GhClient(Path("gh"), fx).getOrNull("repos/o/x"))
    }

    @Test fun `paged flattens slurped pages`() {
        val fx = FakeExecutor.always(ProcResult(0, """[[{"n":1},{"n":2}],[{"n":3}]]""", ""))
        val items = GhClient(Path("gh"), fx).restPaged("repos/o/r/labels")
        assertEquals(listOf("gh", "api", "--paginate", "--slurp", "repos/o/r/labels"), fx.calls[0].cmd)
        assertEquals(3, items.size)
    }

    @Test fun `GETs cached until a write`() {
        val fx = FakeExecutor.always(ProcResult(0, "{}", ""))
        val c = GhClient(Path("gh"), fx)
        c.rest("GET", "repos/o/r"); c.rest("GET", "repos/o/r")
        assertEquals(1, fx.calls.size)
        c.rest("PATCH", "repos/o/r", emptyMap<String, Any>()); c.rest("GET", "repos/o/r")
        assertEquals(3, fx.calls.size)
    }

    @Test fun `scopes from header`() {
        val fx = FakeExecutor.always(ProcResult(0, "HTTP/2.0 200 OK\r\nX-Oauth-Scopes: admin:org, gist, repo, workflow\r\n\r\n{}", ""))
        assertEquals(setOf("admin:org", "gist", "repo", "workflow"), GhClient(Path("gh"), fx).scopes())
    }

    @Test fun `graphql errors throw`() {
        val fx = FakeExecutor.always(ProcResult(0, """{"errors":[{"message":"boom"}]}""", ""))
        assertFailsWith<GhApiException> { GhClient(Path("gh"), fx).graphql("query{viewer{login}}") }
    }

    @Test fun `empty body returns missing node`() {
        val fx = FakeExecutor.always(ProcResult(0, "", ""))
        assertEquals(true, GhClient(Path("gh"), fx).rest("PUT", "repos/o/r/vulnerability-alerts").isMissingNode)
    }
}
