package ghsetup.areas

import ghsetup.model.ChangeKind.*
import ghsetup.model.DiffOptions
import ghsetup.testing.FakeGh
import ghsetup.testing.TestCtx
import ghsetup.testing.assertRoundTrip
import ghsetup.testing.json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SettingsAreasTest {
    private val a = RepoSettingsArea()
    private val ctx = TestCtx.repo()
    private val live = json("""{"name":"api","visibility":"public","has_wiki":true,"has_issues":true,"default_branch":"develop",
        "delete_branch_on_merge":false,"topics":["b","a"],"description":"API","_branches":["develop","main"]}""")

    @Test fun `has_wiki true to false gives one UPDATE star`() {
        val c = a.diff(ctx, mapOf("has_wiki" to false), live, DiffOptions())
        assertEquals(listOf(UPDATE to "*"), c.map { it.kind to it.key })
        assertEquals(mapOf("has_wiki" to false), c[0].after)
    }

    @Test fun `two keys give one UPDATE with both`() {
        val c = a.diff(ctx, mapOf("has_wiki" to false, "delete_branch_on_merge" to true), live, DiffOptions())
        assertEquals(mapOf("has_wiki" to false, "delete_branch_on_merge" to true), c.single().after)
    }

    @Test fun `topics order-insensitive`() {
        assertTrue(a.diff(ctx, mapOf("topics" to listOf("a", "b")), live, DiffOptions()).isEmpty())
        val c = a.diff(ctx, mapOf("topics" to listOf("a")), live, DiffOptions()).single()
        assertEquals("topics", c.key)
    }

    @Test fun `default branch on empty repo is a REPORT`() {
        val c = a.diff(TestCtx.repo(empty = true), mapOf("default_branch" to "main"), live, DiffOptions()).single()
        assertEquals(REPORT, c.kind)
    }

    @Test fun `missing default branch is noted but still an UPDATE`() {
        val c = a.diff(ctx, mapOf("default_branch" to "stable"), live, DiffOptions()).single()
        assertEquals(UPDATE, c.kind)
        assertTrue(c.note!!.contains("created by branches"))
    }

    @Test fun `apply patches star and puts topics`() {
        val gh = FakeGh()
        val ctx2 = TestCtx.repo(gh = gh.client)
        val changes = a.diff(ctx2, mapOf("has_wiki" to false, "topics" to listOf("x")), live, DiffOptions())
        val r = a.apply(ctx2, changes)
        assertTrue(r.all { it.ok })
        assertEquals(listOf("PATCH repos/acme/api", "PUT repos/acme/api/topics"), gh.writes)
        assertEquals("""{"names":["x"]}""", gh.callsTo("PUT repos/acme/api/topics").single().stdin)
    }

    @Test fun `settings round trip`() = assertRoundTrip(a, ctx, live)

    private val o = OrgSettingsArea()
    private val orgLive = json("""{"login":"acme","default_repository_permission":"read","two_factor_requirement_enabled":false,
        "members_can_create_repositories":true}""")

    @Test fun `2FA mismatch is a REPORT not UPDATE`() {
        val c = o.diff(TestCtx.org(), mapOf("two_factor_requirement_enabled" to true), orgLive, DiffOptions())
        assertEquals(listOf(REPORT), c.map { it.kind })
    }

    @Test fun `org permission change is an UPDATE`() {
        val c = o.diff(TestCtx.org(), mapOf("default_repository_permission" to "none"), orgLive, DiffOptions())
        assertEquals(UPDATE, c.single().kind)
    }

    @Test fun `org round trip`() = assertRoundTrip(o, TestCtx.org(), orgLive)
}
