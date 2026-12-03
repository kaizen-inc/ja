package ghsetup.cli

import ghsetup.config.ConfigException
import ghsetup.config.RepoExceptions
import ghsetup.config.StandardLoader
import ghsetup.gh.Json
import ghsetup.gh.ProcResult
import ghsetup.testing.FakeGh
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExceptCommandTest {
    private val std = StandardLoader.parse("repo: {}\nprofiles: {app: {}}\norgs: {acme: {}}", "t")
    private fun upd(cur: RepoExceptions? = null, sets: List<String> = emptyList(), removes: List<String> = emptyList(), profile: String? = null, clear: Boolean = false) =
        updateExceptions(cur, sets, removes, profile, clear, std)

    @Test fun `sets a nested boolean`() =
        assertEquals(mapOf("settings" to mapOf("allow_merge_commit" to true)), upd(sets = listOf("settings.allow_merge_commit=true")).sections)

    @Test fun `parses a YAML list`() = assertEquals(mapOf("labels" to emptyList<Any>()), upd(sets = listOf("labels=[]")).sections)

    @Test fun `quoted number stays a string`() =
        assertEquals("000000", (upd(sets = listOf("settings.description='000000'")).sections["settings"] as Map<*, *>)["description"])

    @Test fun `remove deletes the key and prunes empty parents`() {
        val cur = RepoExceptions.parse("settings: {allow_merge_commit: true}\nlabels: []", "x")
        assertEquals(mapOf("labels" to emptyList<Any>()), upd(cur, removes = listOf("settings.allow_merge_commit")).sections)
    }

    @Test fun `typo in a nested key is refused before any PR`() {
        assertFailsWith<ConfigException> { upd(sets = listOf("settings.allow_merge_comit=true")) }
    }

    @Test fun `wrong value type is refused before any PR`() {
        assertFailsWith<ConfigException> { upd(sets = listOf("settings.default_branch=2024")) }
        assertFailsWith<ConfigException> { upd(sets = listOf("security.vulnerability_alerts=yesplease")) }
        assertEquals("2024", (upd(sets = listOf("settings.default_branch='2024'")).sections["settings"] as Map<*, *>)["default_branch"])
    }

    @Test fun `unknown area key is a config error`() {
        assertFailsWith<ConfigException> { upd(sets = listOf("setings.x=1")) }
    }

    @Test fun `unknown profile is a config error`() {
        assertFailsWith<ConfigException> { upd(profile = "nope") }
        assertEquals("app", upd(profile = "app").profile)
        assertNull(upd(RepoExceptions.parse("profile: app", "x"), clear = true).profile)
    }

    private fun gh() = FakeGh()
        .get("repos/acme/api", """{"name":"api","private":false,"archived":false,"default_branch":"develop","size":9,"node_id":"N"}""")

    @Test fun `builds on the pending PR version and reuses that PR`() {
        val g = gh().paged("repos/acme/api/pulls?state=open&head=acme:ghsetup/exceptions&per_page=100", """{"number":5,"html_url":"u5"}""")
            .file("acme/api", ".github/ghsetup.yml", "labels: []", "ghsetup/exceptions")
        val out = recordExceptions(g.client, std, "acme", "api", listOf("settings.has_wiki=false"), emptyList(), null, false)
        assertTrue(out.changed); assertEquals("u5", out.write!!.prUrl)
        val body = Json.readTree(g.callsTo("PUT repos/acme/api/contents/.github/ghsetup.yml").single().stdin)
        val yaml = String(Base64.getDecoder().decode(body["content"].asText()))
        val parsed = RepoExceptions.parse(yaml, "x")
        assertEquals(mapOf("labels" to emptyList<Any>(), "settings" to mapOf("has_wiki" to false)), parsed.sections)
    }

    @Test fun `opens a PR on the exceptions branch`() {
        val g = gh().get("repos/acme/api/git/ref/heads/develop", """{"object":{"sha":"H"}}""")
            .on("POST repos/acme/api/pulls") { ProcResult(0, """{"number":8,"html_url":"u8"}""", "") }
        val out = recordExceptions(g.client, std, "acme", "api", listOf("settings.has_wiki=false"), emptyList(), null, false)
        assertEquals(8, out.write!!.prNumber)
        assertEquals("ghsetup/exceptions", Json.readTree(g.callsTo("POST repos/acme/api/pulls").single().stdin)["head"].asText())
    }

    @Test fun `nothing to change writes nothing`() {
        val g = gh().file("acme/api", ".github/ghsetup.yml", "settings: {has_wiki: false}", "develop")
        val out = recordExceptions(g.client, std, "acme", "api", listOf("settings.has_wiki=false"), emptyList(), null, false)
        assertFalse(out.changed); assertTrue(g.writes.isEmpty())
    }

    @Test fun `repo not found is a config error`() {
        assertFailsWith<ConfigException> { recordExceptions(FakeGh().client, std, "acme", "ghost", listOf("labels=[]"), emptyList(), null, false) }
    }
}
