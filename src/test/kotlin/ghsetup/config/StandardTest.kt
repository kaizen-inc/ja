package ghsetup.config

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

@Suppress("UNCHECKED_CAST")
class StandardTest {
    @Test fun `maps merge deeply, lists replace, merge-lists append by name`() {
        val base = mapOf("settings" to mapOf("has_wiki" to false, "has_issues" to true),
            "labels" to listOf(mapOf("name" to "bug"), mapOf("name" to "docs")))
        val over = mapOf("settings" to mapOf("has_wiki" to true),
            "labels" to mapOf("merge" to listOf(mapOf("name" to "docs", "color" to "00ff00"), mapOf("name" to "infra"))))
        val m = YamlMerge.merge(base, over)
        assertEquals(mapOf("has_wiki" to true, "has_issues" to true), m["settings"])
        val labels = m["labels"] as List<Map<*, *>>
        assertEquals(listOf("bug", "docs", "infra"), labels.map { it["name"] })
        assertEquals("00ff00", labels[1]["color"])
        assertEquals(listOf("x"), YamlMerge.merge(mapOf("a" to listOf("y")), mapOf("a" to listOf("x")))["a"])
    }

    @Test fun `merge-list onto nothing yields its items`() {
        val m = YamlMerge.merge(emptyMap(), mapOf("labels" to mapOf("merge" to listOf(mapOf("name" to "a")))))
        assertEquals(listOf(mapOf("name" to "a")), m["labels"])
    }

    private val std = StandardLoader.parse("""
        repo: {settings: {has_wiki: false, delete_branch_on_merge: true}, branches: [develop, stable]}
        profiles: {app: {branches: [develop, testing, stable]}}
        orgs: {acme: {repo_defaults: {settings: {has_wiki: true}}, exclude: [old]}}
    """.trimIndent(), "test")

    @Test fun `repo then org defaults then profile then exceptions`() {
        val ex = RepoExceptions.parse("profile: app\nsettings: {delete_branch_on_merge: false}", "acme/api")
        val d = std.desiredForRepo("acme", ex)
        assertEquals(mapOf("has_wiki" to true, "delete_branch_on_merge" to false), d["settings"])
        assertEquals(listOf("develop", "testing", "stable"), d["branches"])
        assertEquals(setOf("old"), std.orgs.getValue("acme").exclude)
    }

    @Test fun `no exceptions gives standard plus org defaults`() {
        assertEquals(listOf("develop", "stable"), std.desiredForRepo("acme", null)["branches"])
    }

    @Test fun `unknown profile is a config error naming the repo`() {
        val ex = RepoExceptions.parse("profile: nope", "acme/api")
        val e = assertFailsWith<ConfigException> { std.desiredForRepo("acme", ex) }
        assertContains(e.message!!, "acme/api"); assertContains(e.message!!, "nope")
    }

    @Test fun `unknown keys rejected with source and key`() {
        val e = assertFailsWith<ConfigException> { RepoExceptions.parse("setings: {}", "acme/api") }
        assertContains(e.message!!, "acme/api"); assertContains(e.message!!, "setings")
    }

    @Test fun `org scope keys not allowed in repo exceptions`() {
        assertFailsWith<ConfigException> { RepoExceptions.parse("teams: []", "acme/api") }
    }

    @Test fun `malformed yaml is a config error`() {
        val e = assertFailsWith<ConfigException> { RepoExceptions.parse("settings: [", "acme/api") }
        assertContains(e.message!!, "acme/api")
    }

    @Test fun `unknown keys in standard rejected`() {
        assertFailsWith<ConfigException> { StandardLoader.parse("repo: {setings: {}}", "std") }
        assertFailsWith<ConfigException> { StandardLoader.parse("orgs: {acme: {colour: 1}}", "std") }
    }

    @Test fun `exceptions round-trip through toYaml`() {
        val ex = RepoExceptions.parse("profile: app\nsettings: {allow_merge_commit: true}", "x")
        assertEquals(ex, RepoExceptions.parse(ex.toYaml(), "x"))
    }

    @Test fun `org not in standard is a config error`() {
        assertFailsWith<ConfigException> { std.desiredForRepo("other", null) }
    }

    @Test fun `built-in standard parses and has three orgs`() {
        assertEquals(setOf("kaizen-inc", "autosar-factory", "auto-trading-platform"), StandardLoader.builtIn().orgs.keys)
    }
}
