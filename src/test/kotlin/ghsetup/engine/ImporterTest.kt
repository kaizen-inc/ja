package ghsetup.engine

import com.fasterxml.jackson.databind.JsonNode
import ghsetup.areas.Area
import ghsetup.areas.AreaContext
import ghsetup.areas.Scope
import ghsetup.config.Yaml
import ghsetup.model.ApplyResult
import ghsetup.model.Change
import ghsetup.model.DiffOptions
import ghsetup.testing.FakeGh
import ghsetup.testing.json
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ImporterTest {
    private fun s(x: Any?) = mapOf("settings" to mapOf("delete_branch_on_merge" to x))

    @Test fun `majority becomes shared, outlier is a difference`() {
        val per = mapOf("a" to s(true), "b" to s(true), "c" to s(false))
        val shared = Proposals.shared(per)
        assertEquals(s(true), shared)
        assertEquals(s(false), Proposals.differences(per.getValue("c"), shared))
        assertEquals(emptyMap(), Proposals.differences(per.getValue("a"), shared))
    }

    @Test fun `labels kept at 60 percent with most common full item`() {
        fun l(vararg n: Pair<String, String>) = mapOf("labels" to n.map { mapOf("name" to it.first, "color" to it.second) })
        val per = mapOf("a" to l("bug" to "ff0000", "docs" to "0000ff", "wontfix" to "ffffff"), "b" to l("bug" to "ff0000", "docs" to "0000ff"), "c" to l("Bug" to "00ff00"))
        val shared = Proposals.shared(per)["labels"] as List<*>
        assertEquals(listOf(mapOf("name" to "bug", "color" to "ff0000"), mapOf("name" to "docs", "color" to "0000ff")), shared)
    }

    @Test fun `no majority is omitted`() {
        assertEquals(emptyMap(), Proposals.shared(mapOf("a" to s(true), "b" to s(false), "c" to s(null))))
    }

    @Test fun `visibility never shared`() {
        val per = (1..3).associate { "r$it" to mapOf("settings" to mapOf("visibility" to "private")) }
        assertEquals(emptyMap(), Proposals.shared(per))
    }

    @Test fun `description never shared`() {
        val per = (1..3).associate { "r$it" to mapOf("settings" to mapOf("description" to "same", "has_wiki" to false)) }
        assertEquals(mapOf("settings" to mapOf("has_wiki" to false)), Proposals.shared(per))
    }

    private class ConfigArea(override val key: String, override val scope: Scope, private val cfg: (AreaContext) -> Any?) : Area {
        override fun read(ctx: AreaContext): JsonNode = json("{}")
        override fun diff(ctx: AreaContext, desired: Any?, live: JsonNode, opts: DiffOptions) = emptyList<Change>()
        override fun apply(ctx: AreaContext, changes: List<Change>) = emptyList<ApplyResult>()
        override fun toConfig(ctx: AreaContext, live: JsonNode): Any? = cfg(ctx)
    }

    @Test fun `importer writes proposed standard and outliers`(@TempDir d: Path) {
        val gh = FakeGh().get("orgs/acme", """{"login":"acme","plan":{"name":"free"}}""")
            .paged("orgs/acme/repos?type=all&per_page=100", listOf("a" to false, "b" to false, "c" to false, "z" to true).joinToString(",") { (n, arch) ->
                """{"name":"$n","private":false,"archived":$arch,"default_branch":"main","size":5,"node_id":"N"}"""
            })
        val areas = listOf(
            ConfigArea("settings", Scope.REPO) { mapOf("has_wiki" to (it.r.name != "c")) },
            ConfigArea("org", Scope.ORG) { mapOf("default_repository_permission" to "read") },
        )
        val summary = Importer(gh.client, areas).run("acme", null, d)
        assertEquals(3, summary.repos)
        assertEquals(listOf("archived"), summary.skipped.map { it.reason })
        val std = Yaml.readValue(d.resolve("proposed-standard.yml").readText(), Map::class.java)
        assertEquals(mapOf("settings" to mapOf("has_wiki" to true)), std["repo"])
        assertEquals(mapOf("acme" to mapOf("org" to mapOf("default_repository_permission" to "read"))), std["orgs"])
        val outliers = Yaml.readValue(d.resolve("outliers.yml").readText(), Map::class.java)
        assertEquals(setOf("c"), outliers.keys)
        assertTrue(d.resolve("proposed-standard.yml").exists())
        assertFalse(d.resolve("live").exists())
    }
}
