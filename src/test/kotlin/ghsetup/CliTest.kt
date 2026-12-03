package ghsetup

import kotlin.test.Test
import kotlin.test.assertEquals

class CliTest {
    @Test fun `apply without yes exits 2 before touching GitHub`() {
        assertEquals(2, runCli(arrayOf("apply")))
    }

    @Test fun `GitHub errors map to exit codes`() {
        assertEquals(3, exitCodeFor(ghsetup.gh.GhApiException(null, "GET user: To get started with GitHub CLI, please run:  gh auth login")))
        assertEquals(3, exitCodeFor(ghsetup.gh.GhApiException(401, "GET user: Bad credentials")))
        assertEquals(1, exitCodeFor(ghsetup.gh.GhApiException(502, "GET orgs/x: Bad Gateway")))
        assertEquals(3, exitCodeFor(ghsetup.gh.ScopeException(setOf("project"))))
        assertEquals(2, exitCodeFor(ghsetup.config.ConfigException("x")))
    }

    @Test fun `unknown option is a usage error, exit 2`() {
        assertEquals(2, runCli(arrayOf("plan", "--nope")))
    }
}
