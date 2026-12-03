package ghsetup.config

import java.nio.file.Path
import kotlin.io.path.readText

@Suppress("UNCHECKED_CAST")
object StandardLoader {
    fun builtIn(): Standard {
        val text = StandardLoader::class.java.getResourceAsStream("/standard.yml")!!.use { it.readBytes().toString(Charsets.UTF_8) }
        return parse(text, "built-in standard.yml")
    }

    fun fromFile(p: Path): Standard = parse(p.readText(), p.toString())

    fun parse(yaml: String, source: String): Standard {
        val root = parseYamlMap(yaml, source)
        checkKeys(root.keys, setOf("repo", "profiles", "orgs"), source)
        val repo = section(root["repo"], "$source: repo")
        checkKeys(repo.keys, AreaKeys.REPO, "$source: repo")
        val profiles = section(root["profiles"], "$source: profiles").mapValues { (name, v) ->
            section(v, "$source: profiles.$name").also { checkKeys(it.keys, AreaKeys.REPO, "$source: profiles.$name") }
        }
        val orgs = section(root["orgs"], "$source: orgs").mapValues { (name, v) ->
            val o = section(v, "$source: orgs.$name")
            checkKeys(o.keys, AreaKeys.ORG + "repo_defaults" + "exclude", "$source: orgs.$name")
            val defaults = section(o["repo_defaults"], "$source: orgs.$name.repo_defaults")
            checkKeys(defaults.keys, AreaKeys.REPO, "$source: orgs.$name.repo_defaults")
            val exclude = (o["exclude"] as? List<*>)?.map { it.toString() }?.toSet() ?: emptySet()
            OrgStandard(name, o.filterKeys { it in AreaKeys.ORG }, defaults, exclude)
        }
        return Standard(repo, profiles, orgs)
    }

    private fun section(v: Any?, where: String): Map<String, Any?> = when (v) {
        null -> emptyMap()
        is Map<*, *> -> v as Map<String, Any?>
        else -> throw ConfigException("$where must be a mapping")
    }
}
