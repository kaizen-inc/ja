package ghsetup.cli

import ghsetup.config.ConfigException
import ghsetup.config.StandardLoader
import ghsetup.gh.GitRunner
import ghsetup.gh.ProcResult
import ghsetup.gh.SystemExecutor
import ghsetup.testing.FakeGh
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CreateCommandTest {
    private val std = StandardLoader.parse("""
        repo:
          branches: [develop, stable]
          files: [{path: .github/dependabot.yml, template: .github/dependabot.yml}]
        profiles: {app: {branches: [develop, testing, stable]}}
        orgs: {acme: {}}
    """.trimIndent(), "t")

    private class Env(val root: Path) {
        val dir: Path = root.resolve("notely").createDirectories()
        val bare: Path = root.resolve("remote.git")
        var created = false
        val gh = FakeGh()
            .get("orgs/acme", """{"login":"acme","plan":{"name":"free"}}""")
            .on("RUN repo create acme/notely --private") { created = true; ProcResult(0, "https://github.com/acme/notely", "") }
            .on("RUN repo create acme/notely --public") { created = true; ProcResult(0, "https://github.com/acme/notely", "") }
        init {
            SystemExecutor().run(listOf("git", "init", "--bare", bare.toString()))
            gh.on("GET repos/acme/notely") {
                if (created) ProcResult(0, """{"name":"notely","private":true,"archived":false,"default_branch":"develop","size":1,"node_id":"N"}""", "")
                else ProcResult(1, "", "gh: Not Found (HTTP 404)")
            }
        }
        val git = GitRunner(SystemExecutor(), dir)
        fun run(opts: CreateOptions) = createFromFolder(dir, opts, gh.client, git, StandardLoader.parse("""
            repo:
              branches: [develop, stable]
              files: [{path: .github/dependabot.yml, template: .github/dependabot.yml}]
            profiles: {app: {branches: [develop, testing, stable]}}
            orgs: {acme: {}}
        """.trimIndent(), "t"), emptyList(), { _, _ -> bare.toString() }, { gh.client })
        fun remoteBranches() = SystemExecutor().run(listOf("git", "--git-dir", bare.toString(), "branch", "--format=%(refname:short)"))
            .stdout.lines().filter { it.isNotBlank() }.toSet()
    }

    @Test fun `empty folder without yes needs confirmation and creates nothing`(@TempDir d: Path) {
        val e = Env(d)
        val out = e.run(CreateOptions(org = "acme"))
        assertIs<CreateOutcome.NeedsConfirmation>(out)
        assertEquals(listOf(".github/dependabot.yml"), out.files)
        assertTrue(!e.git.hasCommits()); assertTrue(!e.created)
    }

    @Test fun `empty folder with yes commits the templates on develop and pushes`(@TempDir d: Path) {
        val e = Env(d)
        val out = e.run(CreateOptions(org = "acme", yes = true))
        assertIs<CreateOutcome.Done>(out)
        assertEquals("develop", e.git.currentBranch())
        val log = SystemExecutor().run(listOf("git", "log", "--format=%s"), cwd = e.dir).stdout.trim()
        assertEquals("chore: initial commit", log)
        assertEquals(setOf("develop", "stable"), e.remoteBranches())
        assertEquals("https://github.com/acme/notely", out.url)
    }

    @Test fun `folder on main with commits and a dirty file - nothing committed without yes, main untouched`(@TempDir d: Path) {
        val e = Env(d)
        e.git.init("main"); e.dir.resolve("app.txt").writeText("v1"); e.git.addAll(); e.git.commit("mine")
        val head = SystemExecutor().run(listOf("git", "rev-parse", "HEAD"), cwd = e.dir).stdout.trim()
        e.dir.resolve("app.txt").writeText("v2")
        assertIs<CreateOutcome.NeedsConfirmation>(e.run(CreateOptions(org = "acme")))
        assertEquals(head, SystemExecutor().run(listOf("git", "rev-parse", "HEAD"), cwd = e.dir).stdout.trim())
        assertEquals("main", e.git.currentBranch()); assertTrue(!e.created)
    }

    @Test fun `same folder with yes creates develop at the new commit and stays on main`(@TempDir d: Path) {
        val e = Env(d)
        e.git.init("main"); e.dir.resolve("app.txt").writeText("v1"); e.git.addAll(); e.git.commit("mine")
        e.dir.resolve("app.txt").writeText("v2")
        assertIs<CreateOutcome.Done>(e.run(CreateOptions(org = "acme", yes = true)))
        assertEquals("main", e.git.currentBranch())
        val dev = SystemExecutor().run(listOf("git", "rev-parse", "develop"), cwd = e.dir).stdout.trim()
        assertEquals(SystemExecutor().run(listOf("git", "rev-parse", "HEAD"), cwd = e.dir).stdout.trim(), dev)
        assertEquals("chore: add standard repository files",
            SystemExecutor().run(listOf("git", "log", "-1", "--format=%s"), cwd = e.dir).stdout.trim())
    }

    @Test fun `existing local file is not overwritten`(@TempDir d: Path) {
        val e = Env(d)
        e.dir.resolve(".github").createDirectories(); e.dir.resolve(".github/dependabot.yml").writeText("mine\n")
        e.run(CreateOptions(org = "acme", yes = true))
        assertEquals("mine\n", e.dir.resolve(".github/dependabot.yml").readText())
    }

    @Test fun `origin already set is refused`(@TempDir d: Path) {
        val e = Env(d)
        e.git.init("develop"); e.git.addRemote("origin", "https://example.invalid/x.git")
        val ex = assertFailsWith<ConfigException> { e.run(CreateOptions(org = "acme", yes = true)) }
        assertContains(ex.message!!, "already connected to https://example.invalid/x.git; use plan/apply")
    }

    @Test fun `repo existing on GitHub is refused`(@TempDir d: Path) {
        val e = Env(d); e.created = true
        assertFailsWith<ConfigException> { e.run(CreateOptions(org = "acme", yes = true)) }
    }

    @Test fun `private by default`(@TempDir d: Path) {
        val e = Env(d)
        e.run(CreateOptions(org = "acme", yes = true))
        assertEquals(1, e.gh.callsTo("RUN repo create acme/notely --private").size)
    }

    @Test fun `profile app writes ghsetup yml and pushes its branches`(@TempDir d: Path) {
        val e = Env(d)
        e.run(CreateOptions(org = "acme", profile = "app", yes = true, public = true))
        assertContains(e.dir.resolve(".github/ghsetup.yml").readText(), "profile: app")
        assertEquals(setOf("develop", "testing", "stable"), e.remoteBranches())
        assertEquals(1, e.gh.callsTo("RUN repo create acme/notely --public").size)
    }

    @Test fun `git push uses the bundled gh as credential helper`() {
        assertEquals(listOf("-c", "credential.helper=", "-c", "credential.helper=!'C:/tools/gh.exe' auth git-credential"),
            GitRunner.credentialArgs(Path.of("C:\\tools\\gh.exe")))
    }

    @Test fun `a failed push leaves no origin so create can be re-run`(@TempDir d: Path) {
        val e = Env(d)
        val ex = assertFailsWith<ghsetup.gh.GitException> {
            createFromFolder(e.dir, CreateOptions(org = "acme", yes = true), e.gh.client, e.git, std, emptyList(), { _, _ -> d.resolve("nope.git").toString() })
        }
        assertTrue(ex.message!!.contains("push"))
        assertEquals(null, e.git.remoteUrl())
    }

    @Test fun `re-run after a failed push resumes on the empty GitHub repo`(@TempDir d: Path) {
        val e = Env(d)
        e.gh.on("GET repos/acme/notely") { ProcResult(0, """{"name":"notely","private":true,"archived":false,"default_branch":"main","size":0,"node_id":"N"}""", "") }
            .get("repos/acme/notely/branches?per_page=1", "[]")
        assertIs<CreateOutcome.Done>(e.run(CreateOptions(org = "acme", yes = true)))
        assertTrue(e.gh.callsTo("RUN repo create acme/notely --private").isEmpty())
        assertEquals(setOf("develop", "stable"), e.remoteBranches())
    }

    @Test fun `unknown profile is refused before touching the folder`(@TempDir d: Path) {
        val e = Env(d)
        assertFailsWith<ConfigException> { e.run(CreateOptions(org = "acme", profile = "nope", yes = true)) }
        assertTrue(!e.dir.resolve(".git").exists())
    }
}
