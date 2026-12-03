package ghsetup.testing

import com.fasterxml.jackson.databind.JsonNode
import ghsetup.areas.Area
import ghsetup.areas.AreaContext
import ghsetup.model.ACTIONABLE
import ghsetup.model.DiffOptions
import kotlin.test.assertTrue

/** toConfig(live) fed back through diff must need no changes. */
fun assertRoundTrip(area: Area, ctx: AreaContext, live: JsonNode) {
    val cfg = area.toConfig(ctx, live)
    val changes = area.diff(ctx, cfg, live, DiffOptions())
    assertTrue(changes.none { it.kind in ACTIONABLE }, "round trip produced $changes from $cfg")
}
