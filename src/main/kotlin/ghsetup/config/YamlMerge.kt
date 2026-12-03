package ghsetup.config

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory
import com.fasterxml.jackson.dataformat.yaml.YAMLGenerator
import com.fasterxml.jackson.module.kotlin.registerKotlinModule

/** A config file is invalid. Exit 2. */
class ConfigException(message: String) : RuntimeException(message)

val Yaml: ObjectMapper = ObjectMapper(
    YAMLFactory()
        .disable(YAMLGenerator.Feature.WRITE_DOC_START_MARKER)
        .enable(YAMLGenerator.Feature.MINIMIZE_QUOTES)
        .enable(YAMLGenerator.Feature.ALWAYS_QUOTE_NUMBERS_AS_STRINGS)
).registerKotlinModule()

/** Parses YAML text into a map; empty text is an empty map. */
@Suppress("UNCHECKED_CAST")
fun parseYamlMap(text: String, source: String): Map<String, Any?> {
    if (text.isBlank()) return emptyMap()
    val v = try {
        Yaml.readValue(text, Any::class.java)
    } catch (e: Exception) {
        throw ConfigException("$source: invalid YAML: ${e.message?.lineSequence()?.firstOrNull()}")
    }
    return when (v) {
        null -> emptyMap()
        is Map<*, *> -> v as Map<String, Any?>
        else -> throw ConfigException("$source: expected a mapping at the top level")
    }
}

object YamlMerge {
    /** Maps merge deeply; lists and scalars in [over] replace; `{merge: [...]}` appends to the base list,
     *  replacing items with the same `name`. */
    @Suppress("UNCHECKED_CAST")
    fun merge(base: Map<String, Any?>, over: Map<String, Any?>): Map<String, Any?> {
        val out = LinkedHashMap(base)
        for ((k, v) in over) {
            val b = out[k]
            out[k] = when {
                v is Map<*, *> && v.keys == setOf("merge") && v["merge"] is List<*> ->
                    mergeList((b as? List<Any?>) ?: emptyList(), v["merge"] as List<Any?>)
                v is Map<*, *> && b is Map<*, *> -> merge(b as Map<String, Any?>, v as Map<String, Any?>)
                else -> v
            }
        }
        return out
    }

    private fun mergeList(base: List<Any?>, add: List<Any?>): List<Any?> {
        fun nameOf(x: Any?) = ((x as? Map<*, *>)?.get("name") as? String)?.lowercase()
        val out = base.toMutableList()
        for (item in add) {
            val n = nameOf(item)
            val i = if (n == null) -1 else out.indexOfFirst { nameOf(it) == n }
            if (i >= 0) out[i] = item else out += item
        }
        return out
    }
}
