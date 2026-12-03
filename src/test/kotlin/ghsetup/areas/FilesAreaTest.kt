package ghsetup.areas

import ghsetup.config.ConfigException
import ghsetup.engine.RepoFileWriter
import ghsetup.gh.Json
import ghsetup.gh.ProcResult
import ghsetup.model.ChangeKind.*
import ghsetup.model.DiffOptions
import ghsetup.testing.FakeGh
import ghsetup.testing.TestCtx
import ghsetup.testing.json
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FilesAreaTest {
    private val templates = mapOf("hello.txt" to "Hello {{org}}/{{repo}} on {{default_branch}} by {{who}}\n", "crlf.txt" to "a\r\nb\r\n")
    private val a = FilesArea { templates[it] }
    private val ctx = TestCtx.repo(defaultBranch = "develop")
    private val item = mapOf("path" to "docs/hello.txt", "template" to "hello.txt", "vars" to mapOf("who" to "me"))
    private fun live(tree: Map<String, String> = emptyMap(), pr: Int? = null, prTree: Map<String, String> = emptyMap()) =
        Json.valueToTree<com.fasterxml.jackson.databind.JsonNode>(mapOf("empty" to false, "tree" to tree, "pr" to pr, "prTree" to prTree))

    @Test fun `missing file is CREATE with placeholders rendered`() {
        val c = a.diff(ctx, listOf(item), live(), DiffOptions()).single()
        assertEquals(CREATE, c.kind); assertEquals("docs/hello.txt", c.key)
        assertEquals("Hello acme/api on develop by me\n", (c.after as Map<*, *>)["content"])
    }

    @Test fun `same content needs nothing`() {
        val sha = FilesArea.blobSha("Hello acme/api on develop by me\n")
        assertTrue(a.diff(ctx, listOf(item), live(mapOf("docs/hello.txt" to sha)), DiffOptions()).isEmpty())
    }

    @Test fun `CRLF template matches LF content on GitHub`() {
        val c = a.diff(ctx, listOf(mapOf("path" to "x.txt", "template" to "crlf.txt")), live(mapOf("x.txt" to FilesArea.blobSha("a\nb\n"))), DiffOptions())
        assertTrue(c.isEmpty(), c.toString())
    }

    @Test fun `unknown placeholder is a config error`() {
        val e = assertFailsWith<ConfigException> { a.diff(ctx, listOf(mapOf("path" to "p", "template" to "hello.txt")), live(), DiffOptions()) }
        assertContains(e.message!!, "{{who}}")
    }

    @Test fun `open PR already holding the content is REPORT awaiting merge`() {
        val sha = FilesArea.blobSha("Hello acme/api on develop by me\n")
        val c = a.diff(ctx, listOf(item), live(mapOf("docs/hello.txt" to "old"), pr = 4, prTree = mapOf("docs/hello.txt" to sha)), DiffOptions()).single()
        assertEquals(REPORT, c.kind); assertEquals("awaiting merge in PR #4", c.note)
    }

    @Test fun `empty repo writes files directly without branch or PR`() {
        val gh = FakeGh()
        val out = RepoFileWriter.write(gh.client, TestCtx.repo(empty = true).r, "ghsetup/standard-files", mapOf("a.txt" to "x\r\n"), "msg", "t", "b")
        assertTrue(out.direct); assertNull(out.prUrl)
        assertEquals(listOf("PUT repos/acme/api/contents/a.txt"), gh.writes)
        val body = Json.readTree(gh.executor.calls.last().stdin)
        assertTrue(!body.has("branch")); assertEquals("x\n", String(Base64.getDecoder().decode(body["content"].asText())))
    }

    @Test fun `non-empty repo gets a branch, files on it, and one PR`() {
        val gh = FakeGh().get("repos/acme/api/git/ref/heads/develop", """{"object":{"sha":"HEAD1"}}""")
            .on("POST repos/acme/api/pulls") { ProcResult(0, """{"number":12,"html_url":"https://github.com/acme/api/pull/12"}""", "") }
        val out = RepoFileWriter.write(gh.client, ctx.r, "ghsetup/standard-files", mapOf("a.txt" to "x", "b.txt" to "y"), "msg", "Title", "Body")
        assertEquals(12, out.prNumber); assertEquals("https://github.com/acme/api/pull/12", out.prUrl)
        assertEquals(listOf("POST repos/acme/api/git/refs", "PUT repos/acme/api/contents/a.txt", "PUT repos/acme/api/contents/b.txt", "POST repos/acme/api/pulls"), gh.writes)
        gh.callsTo("PUT repos/acme/api/contents/a.txt").forEach { assertEquals("ghsetup/standard-files", Json.readTree(it.stdin)["branch"].asText()) }
        assertEquals("develop", Json.readTree(gh.callsTo("POST repos/acme/api/pulls").single().stdin)["base"].asText())
    }

    @Test fun `existing open PR is reused, branch not reset`() {
        val gh = FakeGh().paged("repos/acme/api/pulls?state=open&head=acme:ghsetup/standard-files&per_page=100", """{"number":3,"html_url":"u3"}""")
            .file("acme/api", "a.txt", "old", "ghsetup/standard-files")
        val out = RepoFileWriter.write(gh.client, ctx.r, "ghsetup/standard-files", mapOf("a.txt" to "x"), "msg", "t", "b")
        assertEquals(3, out.prNumber); assertEquals("u3", out.prUrl)
        assertEquals(listOf("PUT repos/acme/api/contents/a.txt"), gh.writes)
        assertEquals("sha-a.txt", Json.readTree(gh.executor.calls.last().stdin)["sha"].asText())
    }

    @Test fun `apply notes the PR url`() {
        val gh = FakeGh().get("repos/acme/api/git/ref/heads/develop", """{"object":{"sha":"H"}}""")
            .on("POST repos/acme/api/pulls") { ProcResult(0, """{"number":1,"html_url":"https://x/pull/1"}""", "") }
        val c2 = TestCtx.repo(defaultBranch = "develop", gh = gh.client)
        val r = a.apply(c2, a.diff(c2, listOf(item), live(), DiffOptions()))
        assertEquals("https://x/pull/1", r.single().note)
    }

    @Test fun `built-in templates render with the standard's vars`() {
        val std = ghsetup.config.StandardLoader.builtIn()
        val files = asNamedListOfPaths(std.repo["files"])
        assertTrue(files.isNotEmpty())
        val real = FilesArea()
        assertTrue(real.diff(ctx, std.repo["files"], live(), DiffOptions()).all { it.kind == CREATE })
    }

    private fun asNamedListOfPaths(v: Any?) = (v as List<*>).map { (it as Map<*, *>)["path"] }

    @Test fun `default_branch placeholder uses the branch the standard sets`() {
        val c = a.diff(TestCtx.repo(defaultBranch = "main", targetDefault = "develop"), listOf(item), live(), DiffOptions()).single()
        assertEquals("Hello acme/api on develop by me\n", (c.after as Map<*, *>)["content"])
    }

    @Test fun `PR base is the repo's current default branch, re-read at write time`() {
        val gh = FakeGh().get("repos/acme/api", """{"default_branch":"develop"}""")
            .get("repos/acme/api/git/ref/heads/develop", """{"object":{"sha":"D"}}""")
            .on("POST repos/acme/api/pulls") { ProcResult(0, """{"number":2,"html_url":"u"}""", "") }
        RepoFileWriter.write(gh.client, TestCtx.repo(defaultBranch = "main").r, "ghsetup/standard-files", mapOf("a" to "x"), "m", "t", "b")
        assertEquals("develop", Json.readTree(gh.callsTo("POST repos/acme/api/pulls").single().stdin)["base"].asText())
    }

    @Test fun `toConfig is null`() = assertNull(a.toConfig(ctx, json("{}")))
}
