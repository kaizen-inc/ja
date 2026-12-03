package ghsetup

import kotlin.test.Test
import kotlin.test.assertEquals

class CliTest {
    @Test fun `apply without yes exits 2 before touching GitHub`() {
        assertEquals(2, runCli(arrayOf("apply")))
    }

    @Test fun `unknown option is a usage error, exit 2`() {
        assertEquals(2, runCli(arrayOf("plan", "--nope")))
    }
}
