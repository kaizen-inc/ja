package ja.testing

import com.fasterxml.jackson.databind.JsonNode
import ja.areas.Area
import ja.areas.AreaContext
import ja.model.ACTIONABLE
import ja.model.DiffOptions
import kotlin.test.assertTrue

/** toConfig(live) fed back through diff must need no changes. */
fun assertRoundTrip(area: Area, ctx: AreaContext, live: JsonNode) {
    val cfg = area.toConfig(ctx, live)
    val changes = area.diff(ctx, cfg, live, DiffOptions())
    assertTrue(changes.none { it.kind in ACTIONABLE }, "round trip produced $changes from $cfg")
}
