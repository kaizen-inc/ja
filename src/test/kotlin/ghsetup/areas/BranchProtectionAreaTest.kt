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
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BranchProtectionAreaTest {
    private val a = BranchProtectionArea()
    private val ctx = TestCtx.repo(defaultBranch = "develop")
    private val live = json("""{"_branches":["develop","main"],"protection":{"main":{"required_approving_review_count":1,
        "dismiss_stale_reviews":false,"require_code_owner_reviews":false,"required_status_checks":null,"strict":false,
        "enforce_admins":false,"required_linear_history":false,"allow_force_pushes":false,"allow_deletions":false}}}""")
    private val verify = mapOf("required_status_checks" to listOf("verify"))

    @Test fun `private repo on free is unsupported`() {
        assertEquals("plan: free", a.unsupportedReason(TestCtx.repo(private = true)))
        assertNull(a.unsupportedReason(TestCtx.repo(private = true, plan = "team")))
        assertNull(a.unsupportedReason(TestCtx.repo()))
    }

    @Test fun `unprotected branch is CREATE`() {
        val c = a.diff(ctx, mapOf("develop" to verify), live, DiffOptions()).single()
        assertEquals(CREATE, c.kind); assertEquals("develop", c.key)
    }

    @Test fun `default resolves to the repo's default branch`() {
        assertEquals("develop", a.diff(ctx, mapOf("default" to verify), live, DiffOptions()).single().key)
    }

    @Test fun `empty repo is a REPORT`() {
        val c = a.diff(TestCtx.repo(empty = true), mapOf("develop" to verify), json("""{"_branches":[],"protection":{}}"""), DiffOptions())
        assertEquals(listOf(REPORT), c.map { it.kind }); assertEquals("repo empty", c[0].note)
    }

    @Test fun `missing branch is noted`() {
        val c = a.diff(ctx, mapOf("stable" to verify), live, DiffOptions()).single()
        assertEquals(CREATE, c.kind); assertTrue(c.note!!.contains("branch stable missing"))
    }

    @Test fun `enforce_admins defaults to false so matching rule needs nothing`() {
        assertTrue(a.diff(ctx, mapOf("main" to mapOf("required_approving_review_count" to 1)), live, DiffOptions()).isEmpty())
    }

    @Test fun `changed rule is UPDATE`() {
        assertEquals(UPDATE, a.diff(ctx, mapOf("main" to mapOf("required_approving_review_count" to 2)), live, DiffOptions()).single().kind)
    }

    @Test fun `apply body has restrictions null and contexts`() {
        val gh = FakeGh(); val c2 = TestCtx.repo(defaultBranch = "develop", gh = gh.client)
        a.apply(c2, a.diff(c2, mapOf("develop" to verify), live, DiffOptions()))
        val body = Json.readTree(gh.callsTo("PUT repos/acme/api/branches/develop/protection").single().stdin)
        assertTrue(body.has("restrictions") && body["restrictions"].isNull)
        assertEquals(listOf("verify"), body["required_status_checks"]["contexts"].map { it.asText() })
        assertTrue(body["required_pull_request_reviews"].isNull)
        assertEquals(false, body["enforce_admins"].asBoolean())
    }

    @Test fun `read normalises the API shape`() {
        val gh = FakeGh()
            .paged("repos/acme/api/branches?per_page=100", """{"name":"main","protected":true},{"name":"develop","protected":false}""")
            .get("repos/acme/api/branches/main/protection", """{"required_status_checks":{"strict":true,"contexts":["ci"]},
                "enforce_admins":{"enabled":true},"required_linear_history":{"enabled":false},
                "allow_force_pushes":{"enabled":false},"allow_deletions":{"enabled":false}}""")
        val n = a.read(TestCtx.repo(gh = gh.client))
        assertEquals(listOf("ci"), n["protection"]["main"]["required_status_checks"].map { it.asText() })
        assertTrue(n["protection"]["main"]["required_approving_review_count"].isNull)
        assertEquals(true, n["protection"]["main"]["enforce_admins"].asBoolean())
    }

    @Test fun `PUT keeps protection settings ghsetup does not manage`() {
        val gh = FakeGh()
            .paged("repos/acme/api/branches?per_page=100", """{"name":"develop","protected":true}""")
            .get("repos/acme/api/branches/develop/protection", """{"required_status_checks":{"strict":false,"contexts":["old"]},
                "enforce_admins":{"enabled":false},"required_linear_history":{"enabled":false},"allow_force_pushes":{"enabled":false},
                "allow_deletions":{"enabled":false},"required_conversation_resolution":{"enabled":true},"lock_branch":{"enabled":false},
                "block_creations":{"enabled":true},
                "required_pull_request_reviews":{"required_approving_review_count":1,"require_last_push_approval":true,
                  "bypass_pull_request_allowances":{"users":[{"login":"bot"}],"teams":[{"slug":"leads"}],"apps":[]}}}""")
        val ctx = TestCtx.repo(defaultBranch = "develop", gh = gh.client)
        val want = mapOf("develop" to mapOf("required_status_checks" to listOf("verify"), "required_approving_review_count" to 1))
        val c = a.diff(ctx, want, a.read(ctx), DiffOptions())
        assertEquals(listOf(UPDATE), c.map { it.kind })
        a.apply(ctx, c)
        val body = Json.readTree(gh.callsTo("PUT repos/acme/api/branches/develop/protection").single().stdin)
        assertEquals(true, body["required_conversation_resolution"].asBoolean())
        assertEquals(true, body["block_creations"].asBoolean())
        assertEquals(true, body["required_pull_request_reviews"]["require_last_push_approval"].asBoolean())
        assertEquals("bot", body["required_pull_request_reviews"]["bypass_pull_request_allowances"]["users"][0].asText())
        assertEquals("leads", body["required_pull_request_reviews"]["bypass_pull_request_allowances"]["teams"][0].asText())
    }

    @Test fun `round trip`() = assertRoundTrip(a, ctx, live)
}
