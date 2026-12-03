package ghsetup.areas

import ghsetup.config.ConfigException
import ghsetup.gh.Json
import ghsetup.model.ChangeKind.*
import ghsetup.model.DiffOptions
import ghsetup.testing.FakeGh
import ghsetup.testing.TestCtx
import ghsetup.testing.assertRoundTrip
import ghsetup.testing.json
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LabelsAreaTest {
    private val a = LabelsArea()
    private val ctx = TestCtx.repo()
    private val live = json("""[{"name":"bug","color":"ff0000","description":"Broken"},{"name":"wontfix","color":"ffffff","description":null}]""")

    private fun d(vararg items: Map<String, Any?>) = items.toList()

    @Test fun `missing label is CREATE`() {
        val c = a.diff(ctx, d(mapOf("name" to "bug", "color" to "ff0000", "description" to "Broken"), mapOf("name" to "docs", "color" to "0000ff"), mapOf("name" to "wontfix", "color" to "ffffff")), live, DiffOptions())
        assertEquals(listOf(CREATE to "docs"), c.map { it.kind to it.key })
    }

    @Test fun `hash and case in colour are ignored`() {
        val c = a.diff(ctx, d(mapOf("name" to "bug", "color" to "#FF0000", "description" to "Broken"), mapOf("name" to "wontfix", "color" to "FFFFFF")), live, DiffOptions())
        assertTrue(c.isEmpty(), c.toString())
    }

    @Test fun `extra label is REPORT, with prune DELETE`() {
        val want = d(mapOf("name" to "bug", "color" to "ff0000", "description" to "Broken"))
        assertEquals(listOf(REPORT to "wontfix"), a.diff(ctx, want, live, DiffOptions()).map { it.kind to it.key })
        assertEquals(listOf(DELETE to "wontfix"), a.diff(ctx, want, live, DiffOptions(prune = true)).map { it.kind to it.key })
    }

    @Test fun `rename via from is a single UPDATE`() {
        val c = a.diff(ctx, d(mapOf("name" to "defect", "from" to "bug", "color" to "ff0000"), mapOf("name" to "wontfix", "color" to "ffffff")), live, DiffOptions())
        assertEquals(listOf(UPDATE to "defect"), c.map { it.kind to it.key })
        assertContains(c[0].note!!, "rename from bug")
    }

    @Test fun `names match case-insensitively`() {
        assertTrue(a.diff(ctx, d(mapOf("name" to "BUG", "color" to "ff0000", "description" to "Broken"), mapOf("name" to "WontFix")), live, DiffOptions()).isEmpty())
    }

    @Test fun `colour parsed as an int is a config error asking for quotes`() {
        val e = assertFailsWith<ConfigException> { a.diff(ctx, d(mapOf("name" to "bug", "color" to 0)), live, DiffOptions()) }
        assertContains(e.message!!, "quoted")
    }

    @Test fun `apply create, rename and delete`() {
        val gh = FakeGh(); val c2 = TestCtx.repo(gh = gh.client)
        val changes = a.diff(c2, d(mapOf("name" to "defect", "from" to "bug", "color" to "#00ff00"), mapOf("name" to "new label", "color" to "123456")), live, DiffOptions(prune = true))
        assertTrue(a.apply(c2, changes).all { it.ok })
        assertEquals(listOf("PATCH repos/acme/api/labels/bug", "POST repos/acme/api/labels", "DELETE repos/acme/api/labels/wontfix"), gh.writes)
        val patch = Json.readTree(gh.callsTo("PATCH repos/acme/api/labels/bug").single().stdin)
        assertEquals("defect", patch["new_name"].asText()); assertEquals("00ff00", patch["color"].asText())
    }

    @Test fun `round trip`() = assertRoundTrip(a, ctx, live)
}
