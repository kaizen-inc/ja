package ghsetup

import kotlin.test.Test
import kotlin.test.assertEquals

class MainTest {
    @Test fun `version properties are filled in`() {
        assertEquals("0.1.0", AppVersion.app)
        assertEquals("2.96.0", AppVersion.gh)
    }
}
