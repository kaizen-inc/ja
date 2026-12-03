package ghsetup.config

object AreaKeys {
    val ORG = setOf("org", "teams", "org_secrets", "org_variables", "projects")
    val REPO = setOf(
        "branches", "settings", "branch_protection", "labels", "actions",
        "secrets", "variables", "security", "pages", "files",
    )
}

data class OrgStandard(
    val name: String,
    val orgSections: Map<String, Any?>,
    val repoDefaults: Map<String, Any?>,
    val exclude: Set<String>,
)

data class Standard(
    val repo: Map<String, Any?>,
    val profiles: Map<String, Map<String, Any?>>,
    val orgs: Map<String, OrgStandard>,
) {
    fun org(org: String): OrgStandard =
        orgs[org] ?: throw ConfigException("org '$org' is not in the standard (known: ${orgs.keys.sorted().joinToString(", ")})")

    fun desiredForOrg(org: String): Map<String, Any?> = org(org).orgSections

    fun desiredForRepo(org: String, exceptions: RepoExceptions?): Map<String, Any?> {
        var d = YamlMerge.merge(repo, org(org).repoDefaults)
        exceptions?.profile?.let { p ->
            val prof = profiles[p]
                ?: throw ConfigException("${exceptions.source}: unknown profile '$p' (known: ${profiles.keys.sorted().joinToString(", ")})")
            d = YamlMerge.merge(d, prof)
        }
        if (exceptions != null) d = YamlMerge.merge(d, exceptions.sections)
        return d
    }
}

/** A repo's `.github/ghsetup.yml`: an optional profile plus repo-scope overrides. */
data class RepoExceptions(val profile: String?, val sections: Map<String, Any?>, val source: String) {
    fun toYaml(): String {
        val m = LinkedHashMap<String, Any?>()
        if (profile != null) m["profile"] = profile
        m.putAll(sections)
        return "# Written by ghsetup (`ghsetup except`). Don't edit by hand.\n" + Yaml.writeValueAsString(m)
    }

    companion object {
        fun parse(yaml: String, source: String): RepoExceptions {
            val m = parseYamlMap(yaml, source)
            checkKeys(m.keys, AreaKeys.REPO + "profile", source)
            val profile = m["profile"]?.let { it as? String ?: throw ConfigException("$source: profile must be a name") }
            return RepoExceptions(profile, m - "profile", source)
        }
    }
}

internal fun checkKeys(keys: Set<String>, allowed: Set<String>, source: String) {
    val bad = keys - allowed
    if (bad.isNotEmpty()) {
        throw ConfigException("$source: unknown key(s) ${bad.sorted().joinToString(", ")} (allowed: ${allowed.sorted().joinToString(", ")})")
    }
}
