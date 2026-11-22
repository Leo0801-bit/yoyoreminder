package com.yoyo.reminder.core.domain.holiday

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import java.security.MessageDigest
import java.time.LocalDate

/** One official holiday period, e.g. Spring Festival 2027-02-05..2027-02-13 (PRD 7.1). */
data class HolidayPeriod(val name: String, val startLocal: LocalDate, val endLocal: LocalDate) {
    init {
        require(!endLocal.isBefore(startLocal)) { "holiday $name ends before it starts" }
    }

    operator fun contains(date: LocalDate): Boolean = !date.isBefore(startLocal) && !date.isAfter(endLocal)
}

/** Official holidays and shifted workdays of one year; both are required (PRD 7.1). */
data class HolidayYear(val year: Int, val periods: List<HolidayPeriod>, val shiftedWorkdaysLocal: Set<LocalDate>)

data class HolidayPackage(val version: String, val years: Map<Int, HolidayYear>) {
    fun year(year: Int): HolidayYear? = years[year]
}

sealed interface PackageLoadResult {
    val pkg: HolidayPackage

    data class Loaded(override val pkg: HolidayPackage) : PackageLoadResult

    /** The remote package failed verification; the built-in package is used and the UI must say so (R28.5). */
    data class FellBackToBuiltIn(override val pkg: HolidayPackage, val reason: String) : PackageLoadResult
}

object HolidayPackageCodec {
    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun verify(bytes: ByteArray, expectedSha256: String): Boolean =
        sha256Hex(bytes).equals(expectedSha256.trim(), ignoreCase = true)

    /** Parses and validates a package. Throws [IllegalArgumentException] on malformed content. */
    fun parse(bytes: ByteArray): HolidayPackage {
        val root = Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject
        val version = root.string("version")
        val years = root.getValue("years").jsonArray.map { yearEl ->
            val y = yearEl.jsonObject
            val year = y.getValue("year").jsonPrimitive.int
            val periods = y.getValue("holidays").jsonArray.map { p ->
                val o = p.jsonObject
                HolidayPeriod(o.string("name"), LocalDate.parse(o.string("start")), LocalDate.parse(o.string("end")))
            }
            val workdays = y.getValue("workdays").jsonArray.map { LocalDate.parse(it.jsonPrimitive.content) }.toSet()
            validateYear(year, periods, workdays)
            HolidayYear(year, periods, workdays)
        }
        require(years.map { it.year }.toSet().size == years.size) { "duplicate year in package" }
        return HolidayPackage(version, years.associateBy { it.year })
    }

    private fun validateYear(year: Int, periods: List<HolidayPeriod>, workdays: Set<LocalDate>) {
        for (p in periods) {
            require(p.startLocal.year == year || p.endLocal.year == year) { "period ${p.name} not in $year" }
        }
        for (w in workdays) {
            require(w.year == year) { "workday $w not in $year" }
            require(periods.none { w in it }) { "shifted workday $w falls inside a holiday" }
        }
    }

    private fun JsonObject.string(key: String): String =
        requireNotNull(this[key]?.jsonPrimitive?.content) { "missing field $key" }
}

/** The package shipped inside the app (PRD 7.1 "内置离线包"). */
object BuiltInHolidays {
    const val RESOURCE = "/com/yoyo/reminder/holidays/builtin-holidays.json"
    const val SHA256 = "05854b3d10cc903f0c2727b43736a586f6bca63cfe8ab0ee4b66bcf6c8ff2a14"

    fun bytes(): ByteArray =
        requireNotNull(BuiltInHolidays::class.java.getResourceAsStream(RESOURCE)) { "built-in holiday data missing" }
            .use { it.readBytes() }

    fun load(): HolidayPackage {
        val data = bytes()
        check(HolidayPackageCodec.verify(data, SHA256)) { "built-in holiday data is corrupted" }
        return HolidayPackageCodec.parse(data)
    }
}

/** Chooses between a downloaded package and the built-in one (PRD R28.5). */
object HolidayPackageSelector {
    fun select(remoteBytes: ByteArray?, remoteSha256: String?): PackageLoadResult {
        val builtIn = BuiltInHolidays.load()
        if (remoteBytes == null || remoteSha256 == null) return PackageLoadResult.Loaded(builtIn)
        if (!HolidayPackageCodec.verify(remoteBytes, remoteSha256)) {
            return PackageLoadResult.FellBackToBuiltIn(builtIn, "checksum mismatch")
        }
        val remote = try {
            HolidayPackageCodec.parse(remoteBytes)
        } catch (e: IllegalArgumentException) {
            return PackageLoadResult.FellBackToBuiltIn(builtIn, "malformed package: ${e.message}")
        }
        // A remote package never removes years the app already knows about.
        val merged = HolidayPackage(remote.version, builtIn.years + remote.years)
        return PackageLoadResult.Loaded(merged)
    }

    /** Years whose data changed between two packages; only those years are rebuilt (PRD 7.1 v2.4, W4-01). */
    fun changedYears(old: HolidayPackage, new: HolidayPackage): Set<Int> =
        (old.years.keys + new.years.keys).filter { old.years[it] != new.years[it] }.toSet()
}
