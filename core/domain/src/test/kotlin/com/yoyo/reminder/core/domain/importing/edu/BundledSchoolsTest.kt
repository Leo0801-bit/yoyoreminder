package com.yoyo.reminder.core.domain.importing.edu

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/** Checks the school list shipped in :core-data (assets/edu_schools.json) parses completely and cleanly. */
class BundledSchoolsTest {
    private val file = File("../data/src/main/assets/edu_schools.json")

    @Test
    fun `every bundled school is complete`() {
        val text = file.readText()
        val declared = Regex("\"name\"\\s*:").findAll(text).count()
        val schools = SchoolCatalog.parse(text)
        assertEquals(declared, schools.size, "an entry failed to parse")
        assertTrue(schools.size >= 30)
        assertEquals(schools.size, schools.map { it.name }.toSet().size, "duplicate school names")
        val declaredSystems = Regex("\"system\"\\s*:\\s*\"([a-z]+)\"").findAll(text).map { it.groupValues[1] }.toList()
        assertTrue(declaredSystems.all { EduSystem.of(it) != null }, "unknown system id: $declaredSystems")
        for (s in schools) {
            assertTrue(s.url.startsWith("http://") || s.url.startsWith("https://"), s.name)
            assertTrue(s.source.startsWith("http"), "${s.name} has no source")
            assertTrue(s.province.isNotBlank(), "${s.name} has no province")
        }
    }
}
