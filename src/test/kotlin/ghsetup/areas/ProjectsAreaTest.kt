package ghsetup.areas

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

class ProjectsAreaTest {
    private val a = ProjectsArea()
    private val live = json("""{"ownerId":"O1","projects":[{"id":"P1","title":"Roadmap",
        "fields":[{"name":"Status","type":"SINGLE_SELECT","options":["Todo","Done"]},{"name":"Size","type":"SINGLE_SELECT","options":["S","M"]}],
        "repos":["api"]},{"id":"P2","title":"Old","fields":[],"repos":[]}]}""")

    @Test fun `requires the project scope`() = assertEquals(setOf("project"), a.requiredScopes)

    @Test fun `missing project is CREATE, extra project only REPORT even with prune`() {
        val c = a.diff(TestCtx.org(), listOf(mapOf("title" to "Roadmap"), mapOf("title" to "Bugs")), live, DiffOptions(prune = true))
        assertEquals(listOf(CREATE to "Bugs", REPORT to "Old"), c.map { it.kind to it.key })
    }

    @Test fun `built-in Status field is never reported`() {
        val c = a.diff(TestCtx.org(), listOf(mapOf("title" to "Roadmap", "repos" to listOf("api")), mapOf("title" to "Old")), live, DiffOptions())
        assertTrue(c.isEmpty(), c.toString())
    }

    @Test fun `missing field is CREATE, missing option is REPORT`() {
        val want = listOf(mapOf("title" to "Roadmap", "fields" to listOf(
            mapOf("name" to "Size", "type" to "SINGLE_SELECT", "options" to listOf("S", "M", "L")),
            mapOf("name" to "Due", "type" to "DATE"))), mapOf("title" to "Old"))
        val c = a.diff(TestCtx.org(), want, live, DiffOptions())
        assertEquals(listOf(REPORT to "Roadmap.fields.Size", CREATE to "Roadmap.fields.Due"), c.map { it.kind to it.key })
    }

    @Test fun `unlinked repo is CREATE, extra link REPORT or DELETE with prune`() {
        val want = listOf(mapOf("title" to "Roadmap", "repos" to listOf("web")), mapOf("title" to "Old"))
        assertEquals(listOf(CREATE to "Roadmap.repos.web", REPORT to "Roadmap.repos.api"), a.diff(TestCtx.org(), want, live, DiffOptions()).map { it.kind to it.key })
        assertEquals(DELETE, a.diff(TestCtx.org(), want, live, DiffOptions(prune = true)).last().kind)
    }

    @Test fun `apply creates project, field and link`() {
        val gh = FakeGh().get("repos/acme/web", """{"node_id":"R_web"}""").on("GRAPHQL") { c ->
            val q = c.stdin!!
            ProcResult(0, when {
                q.contains("createProjectV2Field") -> """{"data":{"createProjectV2Field":{"clientMutationId":null}}}"""
                q.contains("createProjectV2") -> """{"data":{"createProjectV2":{"projectV2":{"id":"PN"}}}}"""
                else -> """{"data":{"linkProjectV2ToRepository":{"clientMutationId":null}}}"""
            }, "")
        }
        val ctx = TestCtx.org(gh = gh.client)
        val c = a.diff(ctx, listOf(mapOf("title" to "Bugs", "fields" to listOf(mapOf("name" to "Due", "type" to "DATE")), "repos" to listOf("web"))),
            json("""{"ownerId":"O1","projects":[]}"""), DiffOptions())
        assertTrue(a.apply(ctx, c).all { it.ok })
        val qs = gh.callsTo("GRAPHQL").map { it.stdin!! }
        assertEquals(3, qs.size)
        assertTrue(qs[0].contains("createProjectV2(") && qs[1].contains("createProjectV2Field") && qs[2].contains("linkProjectV2ToRepository"))
        assertTrue(qs[2].contains("R_web") && qs[1].contains("PN"))
    }

    @Test fun `round trip`() = assertRoundTrip(a, TestCtx.org(), live)
}
