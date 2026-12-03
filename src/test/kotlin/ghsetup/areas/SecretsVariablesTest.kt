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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SecretsVariablesTest {
    private val live = json("""[{"name":"EXISTING"},{"name":"OLD"}]""")
    private fun repoSecrets(env: Map<String, String> = emptyMap()) = SecretsArea.repo { env[it] }
    private fun orgSecrets(env: Map<String, String> = emptyMap()) = SecretsArea.org { env[it] }

    @Test fun `missing secret is CREATE with env name and no value`() {
        val c = repoSecrets(mapOf("DEPLOY_KEY" to "s3cret")).diff(TestCtx.repo(), listOf(mapOf("name" to "DEPLOY_KEY"), mapOf("name" to "EXISTING"), mapOf("name" to "OLD")), live, DiffOptions())
        assertEquals(listOf(CREATE to "DEPLOY_KEY"), c.map { it.kind to it.key })
        assertEquals(mapOf("name" to "DEPLOY_KEY", "env" to "DEPLOY_KEY"), c[0].after)
        assertFalse(c.toString().contains("s3cret"))
    }

    @Test fun `existing secret needs nothing unless rotated`() {
        val want = listOf(mapOf<String, Any?>("name" to "EXISTING"), mapOf<String, Any?>("name" to "OLD"))
        assertTrue(repoSecrets().diff(TestCtx.repo(), want, live, DiffOptions()).isEmpty())
        assertEquals(listOf(UPDATE to "EXISTING"), repoSecrets().diff(TestCtx.repo(), want, live, DiffOptions(rotate = setOf("EXISTING"))).map { it.kind to it.key })
    }

    @Test fun `extra secret is REPORT, prune DELETE`() {
        val want = listOf(mapOf<String, Any?>("name" to "EXISTING"))
        assertEquals(listOf(REPORT to "OLD"), repoSecrets().diff(TestCtx.repo(), want, live, DiffOptions()).map { it.kind to it.key })
        assertEquals(listOf(DELETE to "OLD"), repoSecrets().diff(TestCtx.repo(), want, live, DiffOptions(prune = true)).map { it.kind to it.key })
    }

    @Test fun `env unset fails the change and never calls gh`() {
        val gh = FakeGh(); val ctx = TestCtx.repo(gh = gh.client)
        val a = repoSecrets()
        val r = a.apply(ctx, a.diff(ctx, listOf(mapOf("name" to "DEPLOY_KEY", "env" to "MY_ENV")), json("[]"), DiffOptions())).single()
        assertFalse(r.ok); assertEquals("set env MY_ENV to the value of secret DEPLOY_KEY", r.error)
        assertTrue(gh.executor.calls.isEmpty())
    }

    @Test fun `blank env is treated as unset`() {
        val gh = FakeGh(); val ctx = TestCtx.repo(gh = gh.client)
        val a = repoSecrets(mapOf("DEPLOY_KEY" to "  "))
        assertFalse(a.apply(ctx, a.diff(ctx, listOf(mapOf("name" to "DEPLOY_KEY")), json("[]"), DiffOptions())).single().ok)
        assertTrue(gh.executor.calls.isEmpty())
    }

    @Test fun `value goes only on stdin`() {
        val gh = FakeGh(); val ctx = TestCtx.repo(gh = gh.client)
        val a = repoSecrets(mapOf("DEPLOY_KEY" to "s3cret"))
        assertTrue(a.apply(ctx, a.diff(ctx, listOf(mapOf("name" to "DEPLOY_KEY")), json("[]"), DiffOptions())).single().ok)
        val call = gh.executor.calls.single()
        assertEquals(listOf("gh", "secret", "set", "DEPLOY_KEY", "--repo", "acme/api"), call.cmd)
        assertEquals("s3cret", call.stdin)
    }

    @Test fun `org secret visibility change is UPDATE and sets visibility`() {
        val gh = FakeGh(); val ctx = TestCtx.org(gh = gh.client)
        val a = orgSecrets(mapOf("TOKEN" to "v"))
        val c = a.diff(ctx, listOf(mapOf("name" to "TOKEN", "visibility" to "selected", "repositories" to listOf("api", "web"))),
            json("""[{"name":"TOKEN","visibility":"all"}]"""), DiffOptions())
        assertEquals(listOf(UPDATE to "TOKEN"), c.map { it.kind to it.key })
        a.apply(ctx, c)
        assertEquals(listOf("gh", "secret", "set", "TOKEN", "--org", "acme", "--visibility", "selected", "--repos", "api,web"), gh.executor.calls.single().cmd)
    }

    @Test fun `secrets toConfig lists names only`() {
        assertEquals(listOf(mapOf("name" to "EXISTING"), mapOf("name" to "OLD")), repoSecrets().toConfig(TestCtx.repo(), live))
        assertRoundTrip(repoSecrets(), TestCtx.repo(), live)
    }

    private val vars = VariablesArea.repo()
    private val varLive = json("""[{"name":"KAIZEN_RUNNER_NODE","value":"[\"ubuntu-latest\"]"}]""")

    @Test fun `variable value change is UPDATE, applied with PATCH`() {
        val gh = FakeGh(); val ctx = TestCtx.repo(gh = gh.client)
        val c = vars.diff(ctx, listOf(mapOf("name" to "kaizen_runner_node", "value" to "[\"self-hosted\"]")), varLive, DiffOptions())
        assertEquals(listOf(UPDATE), c.map { it.kind })
        vars.apply(ctx, c)
        assertEquals(listOf("PATCH repos/acme/api/actions/variables/KAIZEN_RUNNER_NODE"), gh.writes)
        assertEquals("[\"self-hosted\"]", Json.readTree(gh.executor.calls.single().stdin)["value"].asText())
    }

    @Test fun `variables round trip`() = assertRoundTrip(vars, TestCtx.repo(), varLive)
}
