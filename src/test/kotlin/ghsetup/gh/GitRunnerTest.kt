package ghsetup.gh

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GitRunnerTest {
    private fun git(d: Path) = GitRunner(SystemExecutor(), d)

    @Test fun `init then isRepo and currentBranch is develop`(@TempDir d: Path) {
        val g = git(d)
        assertFalse(g.isRepo())
        g.init("develop")
        assertTrue(g.isRepo())
        assertEquals("develop", g.currentBranch())
    }

    @Test fun `hasCommits false on fresh repo, true after commit`(@TempDir d: Path) {
        val g = git(d); g.init("develop")
        assertFalse(g.hasCommits())
        d.resolve("a.txt").writeText("a")
        g.addAll(); g.commit("first")
        assertTrue(g.hasCommits())
    }

    @Test fun `status lists untracked file`(@TempDir d: Path) {
        val g = git(d); g.init("develop")
        d.resolve("new.txt").writeText("x")
        assertEquals(listOf("new.txt"), g.status())
    }

    @Test fun `branch creates at HEAD without switching`(@TempDir d: Path) {
        val g = git(d); g.init("main")
        d.resolve("a.txt").writeText("a"); g.addAll(); g.commit("first")
        g.branch("develop")
        assertEquals("main", g.currentBranch())
        g.branch("develop") // idempotent
    }

    @Test fun `remoteUrl null when none`(@TempDir d: Path) {
        val g = git(d); g.init("develop")
        assertNull(g.remoteUrl())
        g.addRemote("origin", "https://example.invalid/x.git")
        assertEquals("https://example.invalid/x.git", g.remoteUrl())
    }

    @Test fun `failing git command throws GitException with stderr`(@TempDir d: Path) {
        val g = git(d); g.init("develop")
        val e = assertFailsWith<GitException> { g.commit("nothing to commit") }
        assertContains(e.message!!, "git commit")
    }
}
