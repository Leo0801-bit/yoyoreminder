package com.yoyo.reminder.core.domain.importing.edu

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A school whose 教务 system can be opened directly. [source] is where the address was confirmed (bundled
 * entries), [custom] marks schools the user added on this device.
 */
data class School(
    val name: String,
    val url: String,
    val system: EduSystem = EduSystem.AUTO,
    val province: String = "",
    val aliases: List<String> = emptyList(),
    val source: String = "",
    val custom: Boolean = false,
)

/** The school list: bundled entries plus the user's own, searchable by name, alias, province or address. */
object SchoolCatalog {
    fun parse(
        json: String,
        custom: Boolean = false,
    ): List<School> {
        val array = EduParsers.json(json) as? JsonArray ?: return emptyList()
        return array.filterIsInstance<JsonObject>().mapNotNull { o -> school(o, custom) }
    }

    fun toJson(schools: List<School>): String =
        buildJsonArray {
            schools.forEach { s ->
                add(
                    buildJsonObject {
                        put("name", s.name)
                        put("url", s.url)
                        put("system", s.system.id)
                        if (s.province.isNotEmpty()) put("province", s.province)
                        if (s.aliases.isNotEmpty()) put("aliases", JsonArray(s.aliases.map(::JsonPrimitive)))
                        if (s.source.isNotEmpty()) put("source", s.source)
                    },
                )
            }
        }.toString()

    /**
     * The user's schools first, then bundled ones; a custom school with the same name replaces the bundled one.
     * An empty query lists everything.
     */
    fun merge(
        bundled: List<School>,
        custom: List<School>,
    ): List<School> {
        val names = custom.map { it.name }.toSet()
        return custom + bundled.filter { it.name !in names }
    }

    fun search(
        schools: List<School>,
        query: String,
    ): List<School> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return schools
        return schools
            .map { it to score(it, q) }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    /** Adds or replaces (same name) a school of the user's own list. */
    fun upsert(
        custom: List<School>,
        school: School,
    ): List<School> = listOf(school.copy(custom = true)) + custom.filter { it.name != school.name }

    private fun score(
        s: School,
        q: String,
    ): Int =
        when {
            s.name.lowercase() == q || s.aliases.any { it.lowercase() == q } -> EXACT
            s.name.lowercase().startsWith(q) -> PREFIX
            s.name.lowercase().contains(q) || s.aliases.any { it.lowercase().contains(q) } -> CONTAINS
            s.province.contains(q) || s.url.lowercase().contains(q) -> OTHER
            else -> 0
        }

    private fun school(
        o: JsonObject,
        custom: Boolean,
    ): School? {
        fun str(key: String) = (o[key] as? JsonPrimitive)?.content?.trim().orEmpty()
        val name = str("name")
        val url = str("url")
        if (name.isEmpty() || url.isEmpty()) return null
        val aliases = (o["aliases"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content } ?: emptyList()
        return School(name, url, EduSystem.of(str("system")) ?: EduSystem.AUTO, str("province"), aliases, str("source"), custom)
    }

    private const val EXACT = 4
    private const val PREFIX = 3
    private const val CONTAINS = 2
    private const val OTHER = 1
}
