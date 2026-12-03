package ghsetup.areas

import ghsetup.gh.Json
import ghsetup.gh.ProcResult
import ghsetup.model.ChangeKind.*
import ghsetup.model.DiffOptions
import ghsetup.testing.FakeGh
import ghsetup.testing.TestCtx
import ghsetup.testing.assertRoundTrip
import ghsetup.testing.json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TeamsAreaTest {
    private val a = TeamsArea()
    private val live = json("""[{"name":"core","slug":"core","description":"Core","privacy":"closed","parent":null,
        "members":{"alice":"member","bob":"maintainer"},"repos":{"api":"push"}}]""")

    private fun core(members: Map<String, String> = mapOf("alice" to "member", "bob" to "maintainer"), repos: Map<String, String> = mapOf("api" to "push")) =
        mapOf("name" to "core", "description" to "Core", "members" to members, "repos" to repos)

    @Test fun `new team is one CREATE carrying members and repos`() {
        val c = a.diff(TestCtx.org(), listOf(core(), mapOf("name" to "web", "members" to mapOf("carol" to "member"))), live, DiffOptions())
        assertEquals(listOf(CREATE to "web"), c.map { it.kind to it.key })
        assertEquals(mapOf("carol" to "member"), (c[0].after as Map<*, *>)["members"])
    }

    @Test fun `role change is UPDATE on the member key`() {
        val c = a.diff(TestCtx.org(), listOf(core(members = mapOf("alice" to "maintainer", "bob" to "maintainer"))), live, DiffOptions())
        assertEquals(listOf(UPDATE to "core.members.alice"), c.map { it.kind to it.key })
    }

    @Test fun `extra member is REPORT, prune DELETE`() {
        val want = listOf(core(members = mapOf("bob" to "maintainer")))
        assertEquals(listOf(REPORT to "core.members.alice"), a.diff(TestCtx.org(), want, live, DiffOptions()).map { it.kind to it.key })
        assertEquals(listOf(DELETE to "core.members.alice"), a.diff(TestCtx.org(), want, live, DiffOptions(prune = true)).map { it.kind to it.key })
    }

    @Test fun `repo permission differs is UPDATE`() {
        val c = a.diff(TestCtx.org(), listOf(core(repos = mapOf("api" to "maintain"))), live, DiffOptions())
        assertEquals(listOf(UPDATE to "core.repos.api"), c.map { it.kind to it.key })
    }

    @Test fun `apply creates the team before memberships and repo grants`() {
        val gh = FakeGh().on("POST orgs/acme/teams") { ProcResult(0, """{"slug":"web","id":9}""", "") }
        val ctx = TestCtx.org(gh = gh.client)
        val c = a.diff(ctx, listOf(mapOf("name" to "web", "members" to mapOf("carol" to "member"), "repos" to mapOf("api" to "pull"))), json("[]"), DiffOptions())
        assertTrue(a.apply(ctx, c).all { it.ok })
        assertEquals(listOf("POST orgs/acme/teams", "PUT orgs/acme/teams/web/memberships/carol", "PUT orgs/acme/teams/web/repos/acme/api"), gh.writes)
        assertEquals("pull", Json.readTree(gh.executor.calls.last().stdin)["permission"].asText())
    }

    @Test fun `read maps role_name read and write to pull and push`() {
        val gh = FakeGh().paged("orgs/acme/teams?per_page=100", """{"name":"core","slug":"core","description":"","privacy":"closed","parent":null}""")
            .paged("orgs/acme/teams/core/members?role=maintainer&per_page=100", """{"login":"Bob"}""")
            .paged("orgs/acme/teams/core/members?role=member&per_page=100", """{"login":"alice"}""")
            .paged("orgs/acme/teams/core/repos?per_page=100", """{"name":"api","role_name":"write"},{"name":"web","role_name":"read"}""")
        val n = a.read(TestCtx.org(gh = gh.client))[0]
        assertEquals("maintainer", n["members"]["bob"].asText()); assertEquals("push", n["repos"]["api"].asText()); assertEquals("pull", n["repos"]["web"].asText())
    }

    @Test fun `round trip`() = assertRoundTrip(a, TestCtx.org(), live)
}
