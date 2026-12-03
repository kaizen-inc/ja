package ghsetup.areas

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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PagesAreaTest {
    private val a = PagesArea()
    private val off = json("""{"enabled":false}""")
    private val on = json("""{"enabled":true,"build_type":"workflow","source":{"branch":"develop","path":"/"},"cname":null,"https_enforced":true}""")

    @Test fun `pages off and wanted is CREATE`() {
        assertEquals(CREATE, a.diff(TestCtx.repo(), mapOf("enabled" to true, "build_type" to "workflow"), off, DiffOptions()).single().kind)
    }

    @Test fun `read maps 404 to disabled`() {
        assertEquals(false, a.read(TestCtx.repo(gh = FakeGh().client))["enabled"].asBoolean())
    }

    @Test fun `cname differs is UPDATE`() {
        val c = a.diff(TestCtx.repo(), mapOf("enabled" to true, "cname" to "docs.example.com"), on, DiffOptions()).single()
        assertEquals(UPDATE, c.kind)
    }

    @Test fun `enabled false while live on is UPDATE disable`() {
        val c = a.diff(TestCtx.repo(), mapOf("enabled" to false), on, DiffOptions()).single()
        assertEquals(UPDATE, c.kind); assertEquals("disable", c.note)
        assertTrue(a.diff(TestCtx.repo(), mapOf("enabled" to false), off, DiffOptions()).isEmpty())
    }

    @Test fun `private repo on free is unsupported`() {
        assertEquals("plan: free", a.unsupportedReason(TestCtx.repo(private = true)))
    }

    @Test fun `create posts then sets cname`() {
        val gh = FakeGh(); val ctx = TestCtx.repo(gh = gh.client)
        a.apply(ctx, a.diff(ctx, mapOf("enabled" to true, "build_type" to "legacy", "source" to mapOf("branch" to "develop", "path" to "/docs"), "cname" to "x.example.com"), off, DiffOptions()))
        assertEquals(listOf("POST repos/acme/api/pages", "PUT repos/acme/api/pages"), gh.writes)
        assertEquals("/docs", Json.readTree(gh.callsTo("POST repos/acme/api/pages").single().stdin)["source"]["path"].asText())
    }

    @Test fun `create refused by GitHub is a failed result explaining why`() {
        val gh = FakeGh().fail("POST repos/acme/api/pages", 422, "Your current plan does not support GitHub Pages for this repository.")
        val ctx = TestCtx.repo(gh = gh.client)
        val r = a.apply(ctx, a.diff(ctx, mapOf("enabled" to true), off, DiffOptions())).single()
        assertFalse(r.ok); assertContains(r.error!!, "Pages not available: ")
    }

    @Test fun `round trip on and off`() { assertRoundTrip(a, TestCtx.repo(), on); assertRoundTrip(a, TestCtx.repo(), off) }
}
