package ghsetup.model

import ghsetup.gh.Json
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

class PlanRendererTest {
    private val t = Target("acme", "api")
    private val plan = Plan(
        listOf(
            Change(t, "settings", ChangeKind.UPDATE, "*", mapOf("has_wiki" to false), mapOf("has_wiki" to true)),
            Change(t, "branch_protection", ChangeKind.UNSUPPORTED, "*", note = "plan: free"),
        ),
        listOf(Skipped(Target("acme", "old"), "archived"), Skipped(Target("acme", "legacy"), "excluded")),
    )

    @Test fun `text lines and footer`() {
        val s = PlanRenderer.text(plan)
        assertContains(s, "acme/api  settings  UPDATE  * {has_wiki: false → true}")
        assertContains(s, "acme/api  branch_protection  UNSUPPORTED  (plan: free)")
        assertContains(s, "acme/old  skipped  (archived)")
        assertContains(s, "1 to change, 0 to create, 0 to delete, 0 reported, 1 unsupported, 2 skipped")
    }

    @Test fun `json parses back`() {
        val n = Json.readTree(PlanRenderer.json(plan))
        assertEquals(2, n["changes"].size()); assertEquals(2, n["skipped"].size())
        assertEquals("UPDATE", n["changes"][0]["kind"].asText())
        assertEquals("acme/api", n["changes"][0]["target"].asText())
    }
}
