package ghsetup.testing

import com.fasterxml.jackson.databind.JsonNode
import ghsetup.gh.Json

fun json(s: String): JsonNode = Json.readTree(s)
