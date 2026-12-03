package ghsetup.areas

import ghsetup.gh.Json
import ghsetup.model.ChangeKind.*
import ghsetup.model.DiffOptions
import ghsetup.testing.FakeGh
import ghsetup.testing.TestCtx
import ghsetup.testing.assertRoundTrip
import ghsetup.testing.json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BranchesAreaTest {
    private val a = BranchesArea()
    private val live = json("""["main","develop","feature/x"]""")

    @Test fun `missing branch is CREATE, extras ignored`() {
        val c = a.diff(TestCtx.repo(), listOf("develop", "testing", "stable"), live, DiffOptions())
        assertEquals(listOf(CREATE to "testing", CREATE to "stable"), c.map { it.kind to it.key })
    }

    @Test fun `empty repo gives REPORT repo empty, no CREATE`() {
        val c = a.diff(TestCtx.repo(empty = true), listOf("develop"), json("[]"), DiffOptions())
        assertEquals(listOf(REPORT), c.map { it.kind }); assertEquals("repo empty", c[0].note)
    }

    @Test fun `apply creates develop first, then others from develop`() {
        val gh = FakeGh().get("repos/acme/api/git/ref/heads/main", """{"object":{"sha":"MAIN"}}""")
            .on("POST repos/acme/api/git/refs") { ghsetup.gh.ProcResult(0, """{"object":{"sha":"MAIN"}}""", "") }
        val ctx = TestCtx.repo(gh = gh.client)
        val changes = a.diff(ctx, listOf("stable", "develop"), json("""["main"]"""), DiffOptions())
        assertTrue(a.apply(ctx, changes).all { it.ok })
        val bodies = gh.callsTo("POST repos/acme/api/git/refs").map { Json.readTree(it.stdin) }
        assertEquals(listOf("refs/heads/develop", "refs/heads/stable"), bodies.map { it["ref"].asText() })
        assertEquals(listOf("MAIN", "MAIN"), bodies.map { it["sha"].asText() })
    }

    @Test fun `apply bases on existing develop when present`() {
        val gh = FakeGh().get("repos/acme/api/git/ref/heads/develop", """{"object":{"sha":"DEV"}}""")
        val ctx = TestCtx.repo(gh = gh.client)
        val changes = a.diff(ctx, listOf("develop", "testing"), json("""["main","develop"]"""), DiffOptions())
        a.apply(ctx, changes)
        assertEquals("DEV", Json.readTree(gh.callsTo("POST repos/acme/api/git/refs").single().stdin)["sha"].asText())
    }

    @Test fun `toConfig keeps only long-lived branch names`() {
        assertEquals(listOf("main", "develop"), a.toConfig(TestCtx.repo(), live))
    }

    @Test fun `round trip`() = assertRoundTrip(a, TestCtx.repo(), live)
}
