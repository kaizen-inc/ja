package ghsetup.engine

import com.fasterxml.jackson.databind.JsonNode
import ghsetup.areas.Area
import ghsetup.areas.AreaContext
import ghsetup.areas.Scope
import ghsetup.config.StandardLoader
import ghsetup.gh.GhApiException
import ghsetup.gh.ScopeException
import ghsetup.model.ApplyResult
import ghsetup.model.Change
import ghsetup.model.ChangeKind
import ghsetup.model.DiffOptions
import ghsetup.model.Filter
import ghsetup.model.Target
import ghsetup.testing.FakeGh
import ghsetup.testing.json
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FakeArea(
    override val key: String = "settings",
    private val unsupported: String? = null,
    override val requiredScopes: Set<String> = emptySet(),
    private val failFor: String? = null,
    private val readError: Exception? = null,
    private val diffError: RuntimeException? = null,
    val seen: MutableList<AreaContext> = mutableListOf(),
    private val order: MutableList<String> = mutableListOf(),
) : Area {
    override val scope = Scope.REPO
    var reads = 0
    override fun unsupportedReason(ctx: AreaContext) = unsupported
    override fun read(ctx: AreaContext): JsonNode { reads++; readError?.let { throw it }; return json("{}") }
    override fun diff(ctx: AreaContext, desired: Any?, live: JsonNode, opts: DiffOptions): List<Change> {
        seen += ctx
        if (diffError != null && ctx.target.repo == "api") throw diffError
        return listOf(Change(ctx.target, key, ChangeKind.UPDATE, "x", null, desired))
    }
    override fun apply(ctx: AreaContext, changes: List<Change>): List<ApplyResult> {
        order += "$key:${ctx.target}"
        if (ctx.target.repo == failFor) throw IllegalStateException("boom")
        return changes.map { ApplyResult(it, true) }
    }
    override fun toConfig(ctx: AreaContext, live: JsonNode): Any? = null
}

class EngineTest {
    private fun repo(name: String, archived: Boolean = false, private: Boolean = false) =
        """{"name":"$name","private":$private,"archived":$archived,"default_branch":"main","size":10,"node_id":"N_$name"}"""

    private fun gh() = FakeGh()
        .get("orgs/acme", """{"login":"acme","plan":{"name":"free"}}""")
        .paged("orgs/acme/repos?type=all&per_page=100", listOf(repo("api"), repo("web"), repo("old", archived = true), repo("legacy")).joinToString(","))
        .get("repos/acme/api", repo("api"))

    private val std = StandardLoader.parse(
        "repo: {settings: {has_wiki: false}}\norgs: {acme: {exclude: [legacy]}}", "test")

    @Test fun `archived and excluded repos skipped`() {
        val p = Engine(gh().client, std, listOf(FakeArea())).plan()
        assertEquals(setOf("acme/old" to "archived", "acme/legacy" to "excluded"),
            p.skipped.map { it.target.toString() to it.reason }.toSet())
        assertEquals(setOf("api", "web"), p.changes.map { it.target.repo }.toSet())
    }

    @Test fun `malformed ghsetup yml skips only that repo`() {
        val g = gh().file("acme/api", ".github/ghsetup.yml", "settings: [", "main")
        val p = Engine(g.client, std, listOf(FakeArea())).plan()
        assertTrue(p.skipped.any { it.target.repo == "api" && it.reason.startsWith(".github/ghsetup.yml: ") }, p.skipped.toString())
        assertTrue(p.changes.any { it.target.repo == "web" })
        assertTrue(p.changes.none { it.target.repo == "api" })
    }

    @Test fun `exceptions file is merged into desired`() {
        val g = gh().file("acme/web", ".github/ghsetup.yml", "settings: {has_wiki: true}", "main")
        val c = Engine(g.client, std, listOf(FakeArea())).plan().changes.single { it.target.repo == "web" }
        assertEquals(mapOf("has_wiki" to true), c.after)
    }

    @Test fun `pending exceptions PR is used and annotated`() {
        val g = gh()
            .paged("repos/acme/api/pulls?state=open&head=acme:ghsetup/exceptions&per_page=100", """{"number":7}""")
            .file("acme/api", ".github/ghsetup.yml", "settings: {has_wiki: true}", "ghsetup/exceptions")
        val c = Engine(g.client, std, listOf(FakeArea())).plan().changes.single { it.target.repo == "api" }
        assertEquals(mapOf("has_wiki" to true), c.after)
        assertContains(c.note!!, "pending PR #7")
    }

    @Test fun `absent area key is not read`() {
        val a = FakeArea(key = "labels")
        Engine(gh().client, std, listOf(a)).plan()
        assertEquals(0, a.reads)
    }

    @Test fun `unsupportedReason becomes UNSUPPORTED without read`() {
        val a = FakeArea(unsupported = "plan: free")
        val p = Engine(gh().client, std, listOf(a)).plan(Filter(repo = "api"))
        assertEquals(ChangeKind.UNSUPPORTED, p.changes.single().kind)
        assertEquals("plan: free", p.changes.single().note)
        assertEquals(0, a.reads)
    }

    @Test fun `missing scope throws before any read`() {
        val g = gh()
        val e = assertFailsWith<ScopeException> { Engine(g.client, std, listOf(FakeArea(requiredScopes = setOf("project")))).plan() }
        assertEquals(setOf("project"), e.missing)
        assertTrue(g.executor.calls.all { it.cmd.contains("--include") })
    }

    @Test fun `read 403 becomes UNSUPPORTED with api message`() {
        val a = FakeArea(readError = GhApiException(403, "GET x: Upgrade to GitHub Pro"))
        val c = Engine(gh().client, std, listOf(a)).plan(Filter(repo = "api")).changes.single()
        assertEquals(ChangeKind.UNSUPPORTED, c.kind)
        assertContains(c.note!!, "Upgrade to GitHub Pro")
    }

    @Test fun `other read failure becomes REPORT`() {
        val a = FakeArea(readError = GhApiException(500, "boom"))
        val c = Engine(gh().client, std, listOf(a)).plan(Filter(repo = "api")).changes.single()
        assertEquals(ChangeKind.REPORT, c.kind)
        assertContains(c.note!!, "read failed")
    }

    @Test fun `apply runs areas in list order and isolates failures`() {
        val order = mutableListOf<String>()
        val std2 = StandardLoader.parse("repo: {branches: [develop], settings: {has_wiki: false}}\norgs: {acme: {exclude: [legacy]}}", "t")
        val e = Engine(gh().client, std2, listOf(FakeArea("branches", order = order), FakeArea("settings", failFor = "api", order = order)))
        val results = e.apply(e.plan())
        assertTrue(results.filter { it.change.target.repo == "api" && it.change.area == "settings" }.all { !it.ok && it.error == "boom" })
        assertTrue(results.filter { it.change.target.repo == "web" }.all { it.ok })
        assertEquals(listOf("branches:acme/api", "branches:acme/web", "settings:acme/api", "settings:acme/web"), order)
    }

    @Test fun `repo filter does not list the org`() {
        val g = gh()
        Engine(g.client, std, listOf(FakeArea())).plan(Filter(repo = "api"))
        assertTrue(g.callsTo("PAGED orgs/acme/repos?type=all&per_page=100").isEmpty())
    }

    @Test fun `API failure reading one repo's exceptions skips only that repo`() {
        val g = gh().fail("PAGED repos/acme/api/pulls?state=open&head=acme:ghsetup/exceptions&per_page=100", 502, "Bad Gateway")
        val p = Engine(g.client, std, listOf(FakeArea())).plan()
        assertTrue(p.skipped.any { it.target.repo == "api" && it.reason.startsWith("read failed") }, p.skipped.toString())
        assertTrue(p.changes.any { it.target.repo == "web" })
    }

    @Test fun `wrong-typed config crashing an area skips only that repo`() {
        val p = Engine(gh().client, std, listOf(FakeArea(diffError = ClassCastException("Integer cannot be cast to String")))).plan()
        assertTrue(p.skipped.any { it.target.repo == "api" && it.reason.startsWith("config error") }, p.skipped.toString())
        assertTrue(p.changes.any { it.target.repo == "web" })
    }

    @Test fun `sign-in is checked before any read even when no area needs scopes`() {
        val g = gh().fail("SCOPES", 401, "Bad credentials")
        assertFailsWith<GhApiException> { Engine(g.client, std, listOf(FakeArea())).plan() }
        assertTrue(g.executor.calls.all { it.cmd.contains("--include") })
    }

    @Test fun `context carries the default branch the standard sets`() {
        val std2 = StandardLoader.parse("repo: {settings: {default_branch: develop}}\norgs: {acme: {}}", "t")
        val a = FakeArea()
        Engine(gh().client, std2, listOf(a)).plan(Filter(repo = "api"))
        assertEquals("develop", a.seen.single().targetDefaultBranch)
    }

    @Test fun `size 0 repo whose branch listing fails is not treated as empty`() {
        val g = FakeGh()
        val info = Discovery.toRepoInfo(g.client, "acme", json("""{"name":"x","size":0,"default_branch":"main","node_id":"N"}"""))
        assertEquals(false, info.empty)
        val g2 = FakeGh().get("repos/acme/x/branches?per_page=1", "[]")
        assertEquals(true, Discovery.toRepoInfo(g2.client, "acme", json("""{"name":"x","size":0,"default_branch":"main","node_id":"N"}""")).empty)
    }

    @Test fun `repo filter for a missing repo is skipped`() {
        val p = Engine(gh().client, std, listOf(FakeArea())).plan(Filter(repo = "ghost"))
        assertEquals(listOf(Target("acme", "ghost") to "not found on GitHub"), p.skipped.map { it.target to it.reason })
    }
}
