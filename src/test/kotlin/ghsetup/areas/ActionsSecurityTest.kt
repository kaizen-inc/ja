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

class ActionsSecurityTest {
    private val actions = ActionsArea()
    private val actionsLive = json("""{"enabled":true,"allowed_actions":"all","default_workflow_permissions":"write",
        "can_approve_pull_request_reviews":false,"fork_pr_approval":"first_time_contributors"}""")

    @Test fun `only workflow keys differ so only the workflow endpoint is written`() {
        val gh = FakeGh(); val ctx = TestCtx.repo(gh = gh.client)
        val c = actions.diff(ctx, mapOf("enabled" to true, "default_workflow_permissions" to "read"), actionsLive, DiffOptions())
        assertEquals(listOf(UPDATE to "workflow"), c.map { it.kind to it.key })
        actions.apply(ctx, c)
        assertEquals(listOf("PUT repos/acme/api/actions/permissions/workflow"), gh.writes)
        val body = Json.readTree(gh.executor.calls.last().stdin)
        assertEquals("read", body["default_workflow_permissions"].asText())
        assertEquals(false, body["can_approve_pull_request_reviews"].asBoolean())
    }

    @Test fun `permissions body keeps live enabled when only allowed_actions changes`() {
        val c = actions.diff(TestCtx.repo(), mapOf("allowed_actions" to "local_only"), actionsLive, DiffOptions()).single()
        assertEquals(mapOf("enabled" to true, "allowed_actions" to "local_only"), c.after)
    }

    @Test fun `fork approval not available is a REPORT`() {
        val live = json("""{"enabled":true,"allowed_actions":"all","default_workflow_permissions":"read","can_approve_pull_request_reviews":false}""")
        val c = actions.diff(TestCtx.repo(), mapOf("fork_pr_approval" to "all_external_contributors"), live, DiffOptions())
        assertEquals(listOf(REPORT), c.map { it.kind })
    }

    @Test fun `actions read merges the three endpoints`() {
        val gh = FakeGh()
            .get("repos/acme/api/actions/permissions", """{"enabled":true,"allowed_actions":"selected"}""")
            .get("repos/acme/api/actions/permissions/workflow", """{"default_workflow_permissions":"read","can_approve_pull_request_reviews":true}""")
        val n = actions.read(TestCtx.repo(gh = gh.client))
        assertEquals("selected", n["allowed_actions"].asText()); assertTrue(!n.has("fork_pr_approval"))
    }

    @Test fun `actions round trip`() = assertRoundTrip(actions, TestCtx.repo(), actionsLive)

    private val sec = SecurityArea()
    private val secLive = json("""{"vulnerability_alerts":false,"automated_security_fixes":false,"secret_scanning":true,
        "secret_scanning_push_protection":false,"_sa_available":true}""")

    @Test fun `vulnerability alerts off and wanted is UPDATE, applied with PUT`() {
        val gh = FakeGh(); val ctx = TestCtx.repo(gh = gh.client)
        val c = sec.diff(ctx, mapOf("vulnerability_alerts" to true, "automated_security_fixes" to true), secLive, DiffOptions())
        assertEquals(listOf("vulnerability_alerts", "automated_security_fixes"), c.map { it.key })
        sec.apply(ctx, c.reversed())
        assertEquals(listOf("PUT repos/acme/api/vulnerability-alerts", "PUT repos/acme/api/automated-security-fixes"), gh.writes)
    }

    @Test fun `security read maps 204 and 404`() {
        val gh = FakeGh().get("repos/acme/api/vulnerability-alerts", "")
            .get("repos/acme/api", """{"security_and_analysis":null}""")
        val n = sec.read(TestCtx.repo(gh = gh.client))
        assertEquals(true, n["vulnerability_alerts"].asBoolean()); assertEquals(false, n["automated_security_fixes"].asBoolean())
        assertEquals(false, n["_sa_available"].asBoolean())
    }

    @Test fun `secret scanning without security_and_analysis is UNSUPPORTED`() {
        val live = json("""{"vulnerability_alerts":true,"automated_security_fixes":true,"_sa_available":false}""")
        val c = sec.diff(TestCtx.repo(private = true), mapOf("secret_scanning" to true), live, DiffOptions()).single()
        assertEquals(UNSUPPORTED, c.kind)
    }

    @Test fun `secret scanning applied by PATCH`() {
        val gh = FakeGh(); val ctx = TestCtx.repo(gh = gh.client)
        sec.apply(ctx, sec.diff(ctx, mapOf("secret_scanning_push_protection" to true), secLive, DiffOptions()))
        assertEquals("""{"security_and_analysis":{"secret_scanning_push_protection":{"status":"enabled"}}}""",
            gh.callsTo("PATCH repos/acme/api").single().stdin)
    }

    @Test fun `security round trip`() = assertRoundTrip(sec, TestCtx.repo(), secLive)
}
