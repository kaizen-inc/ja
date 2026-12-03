package ghsetup.areas

import ghsetup.model.ChangeKind.*
import ghsetup.model.DiffOptions
import ghsetup.testing.TestCtx
import ghsetup.testing.json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DiffsTest {
    private val ctx = TestCtx.repo()

    @Test fun `two differing keys give one UPDATE with both`() {
        val c = scalarDiff(ctx, "settings", mapOf("has_wiki" to false, "has_issues" to false, "allow_auto_merge" to true),
            json("""{"has_wiki":true,"has_issues":true,"allow_auto_merge":true}"""))
        assertEquals(1, c.size)
        assertEquals(UPDATE, c[0].kind); assertEquals("*", c[0].key)
        assertEquals(mapOf("has_wiki" to false, "has_issues" to false), c[0].after)
        assertEquals(mapOf("has_wiki" to true, "has_issues" to true), c[0].before)
    }

    @Test fun `null desired ignored and equal values give nothing`() {
        assertTrue(scalarDiff(ctx, "settings", mapOf("has_wiki" to null, "x" to 1), json("""{"has_wiki":true,"x":1}""")).isEmpty())
    }

    @Test fun `read-only key gives REPORT`() {
        val c = scalarDiff(ctx, "org", mapOf("two_factor_requirement_enabled" to true), json("""{"two_factor_requirement_enabled":false}"""),
            readOnly = setOf("two_factor_requirement_enabled"), readOnlyNote = "not settable")
        assertEquals(listOf(REPORT), c.map { it.kind }); assertEquals("not settable", c[0].note)
    }

    @Test fun `named list create, update, report, prune`() {
        val desired = listOf(mapOf("name" to "bug", "color" to "ff0000"), mapOf("name" to "Docs", "color" to "00ff00"))
        val live = listOf(mapOf<String, Any?>("name" to "docs", "color" to "000000"), mapOf<String, Any?>("name" to "old", "color" to "111111"))
        val c = namedListDiff(ctx, "labels", desired, live, DiffOptions(), compare = setOf("color"))
        assertEquals(listOf(CREATE to "bug", UPDATE to "Docs", REPORT to "old"), c.map { it.kind to it.key })
        val p = namedListDiff(ctx, "labels", desired, live, DiffOptions(prune = true), compare = setOf("color"))
        assertEquals(DELETE, p.last().kind)
    }
}
