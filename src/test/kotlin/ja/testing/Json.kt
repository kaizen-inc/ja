package ja.testing

import com.fasterxml.jackson.databind.JsonNode
import ja.gh.Json

fun json(s: String): JsonNode = Json.readTree(s)
