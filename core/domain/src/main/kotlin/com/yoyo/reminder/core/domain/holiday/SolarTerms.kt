package com.yoyo.reminder.core.domain.holiday

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * The 24 solar terms (二十四节气), computed rather than tabulated: a term begins at the instant the Sun's apparent
 * geocentric ecliptic longitude reaches a multiple of 15°, and its date is the civil date of that instant in Beijing
 * time (UTC+8), which is how the official Chinese calendar dates them regardless of where the phone is.
 *
 * Method: J. Meeus, Astronomical Algorithms (2nd ed.), ch. 25 "higher accuracy" — the Sun from the truncated VSOP87
 * series for the Earth (appendix III), conversion to FK5, nutation in longitude (ch. 22, 0.5" terms) and aberration;
 * ΔT from the Espenak–Meeus polynomials. The result is good to well under a minute over [MIN_YEAR, MAX_YEAR], so a
 * date can only be wrong when a term falls within seconds of midnight. Unit tests pin 2025–2035 against the Hong Kong
 * Observatory tables (HKO also uses UTC+8).
 */
object SolarTerms {
    const val MIN_YEAR = 1900
    const val MAX_YEAR = 2100

    /** In Gregorian-year order: 小寒 (285°) opens the year, 冬至 (270°) closes it. */
    val NAMES: List<String> = listOf(
        "小寒", "大寒", "立春", "雨水", "惊蛰", "春分", "清明", "谷雨", "立夏", "小满", "芒种", "夏至",
        "小暑", "大暑", "立秋", "处暑", "白露", "秋分", "寒露", "霜降", "立冬", "小雪", "大雪", "冬至",
    )

    private val BEIJING: ZoneOffset = ZoneOffset.ofHours(8)

    data class Term(val name: String, val longitudeDeg: Int, val instant: Instant) {
        val dateBeijing: LocalDate get() = instant.atOffset(BEIJING).toLocalDate()
    }

    fun supports(year: Int): Boolean = year in MIN_YEAR..MAX_YEAR

    /** The 24 terms of a Gregorian year, or null outside the supported range (nothing is extrapolated). */
    fun of(year: Int): List<Term>? {
        if (!supports(year)) return null
        val marchEquinoxGuess = julianDay(year, 3, 20.5)
        return NAMES.mapIndexed { i, name ->
            val lon = (285 + 15 * i) % 360
            // Days from the March equinox: the five terms before it (285°..345°) are negative offsets.
            val offsetDeg = if (lon >= 285) lon - 360 else lon
            val jde = solve(lon.toDouble(), marchEquinoxGuess + offsetDeg * DAYS_PER_DEGREE)
            val jdUt = jde - deltaTSeconds(year + (jde - julianDay(year, 1, 1.0)) / DAYS_PER_YEAR) / SECONDS_PER_DAY
            Term(name, lon, instantOf(jdUt))
        }
    }

    /** Dates in the shape [HolidayCalendarSource] consumes. */
    fun datesOf(year: Int): List<Pair<String, LocalDate>>? = of(year)?.map { it.name to it.dateBeijing }

    // ---- solver ------------------------------------------------------------------------------------------------

    private fun solve(targetDeg: Double, guessJde: Double): Double {
        var jde = guessJde
        repeat(MAX_ITERATIONS) {
            val diff = normalize180(targetDeg - apparentLongitudeDeg(jde))
            jde += diff * DAYS_PER_DEGREE
            if (abs(diff) < CONVERGED_DEG) return jde
        }
        return jde
    }

    /** Apparent geocentric longitude of the Sun in degrees, for a Julian Ephemeris Day (TT). */
    fun apparentLongitudeDeg(jde: Double): Double {
        val tau = (jde - J2000) / DAYS_PER_MILLENNIUM
        val t = tau * 10
        val l = series(L, tau)
        val b = series(B, tau)
        val r = series(R, tau)
        var theta = Math.toDegrees(l) + 180.0
        val beta = -Math.toDegrees(b)
        // FK5 correction (Meeus 25.9); the latitude part of it is below 0.0001" and dropped with beta itself.
        val lambdaPrime = theta - 1.397 * t - 0.00031 * t * t
        theta += (-0.09033 + 0.03916 * (cos(rad(lambdaPrime)) + sin(rad(lambdaPrime))) * kotlin.math.tan(rad(beta))) / ARCSEC_PER_DEG
        val omega = 125.04452 - 1934.136261 * t
        val lSun = 280.4665 + 36000.7698 * t
        val lMoon = 218.3165 + 481267.8813 * t
        val dPsi = -17.20 * sin(rad(omega)) - 1.32 * sin(rad(2 * lSun)) - 0.23 * sin(rad(2 * lMoon)) + 0.21 * sin(rad(2 * omega))
        val aberration = -20.4898 / r
        return normalize360(theta + (dPsi + aberration) / ARCSEC_PER_DEG)
    }

    private fun series(terms: List<DoubleArray>, tau: Double): Double {
        var sum = 0.0
        var power = 1.0
        for (row in terms) {
            var s = 0.0
            var i = 0
            while (i < row.size) {
                s += row[i] * cos(row[i + 1] + row[i + 2] * tau)
                i += 3
            }
            sum += s * power
            power *= tau
        }
        return sum / SERIES_SCALE
    }

    // ---- time ----------------------------------------------------------------------------------------------------

    /** TT − UT in seconds (Espenak & Meeus, "Polynomial expressions for Delta T", NASA eclipse site). */
    fun deltaTSeconds(y: Double): Double = when {
        y < 1920 -> { val t = y - 1900; -2.79 + 1.494119 * t - 0.0598939 * t * t + 0.0061966 * t * t * t - 0.000197 * t * t * t * t }
        y < 1941 -> { val t = y - 1920; 21.20 + 0.84493 * t - 0.076100 * t * t + 0.0020936 * t * t * t }
        y < 1961 -> { val t = y - 1950; 29.07 + 0.407 * t - t * t / 233 + t * t * t / 2547 }
        y < 1986 -> { val t = y - 1975; 45.45 + 1.067 * t - t * t / 260 - t * t * t / 718 }
        y < 2005 -> { val t = y - 2000; 63.86 + 0.3345 * t - 0.060374 * t * t + 0.0017275 * t * t * t + 0.000651814 * t * t * t * t + 0.00002373599 * t * t * t * t * t }
        y < 2050 -> { val t = y - 2000; 62.92 + 0.32217 * t + 0.005589 * t * t }
        else -> { val u = (y - 1820) / 100; -20 + 32 * u * u - 0.5628 * (2150 - y) }
    }

    /** Julian Day of a Gregorian date with a fractional day (Meeus 7.1). */
    fun julianDay(year: Int, month: Int, day: Double): Double {
        var y = year
        var m = month
        if (m <= 2) { y -= 1; m += 12 }
        val a = floor(y / 100.0)
        val b = 2 - a + floor(a / 4)
        return floor(365.25 * (y + 4716)) + floor(30.6001 * (m + 1)) + day + b - 1524.5
    }

    private fun instantOf(jdUt: Double): Instant {
        val millis = Math.round((jdUt - UNIX_EPOCH_JD) * SECONDS_PER_DAY * 1000)
        return Instant.ofEpochMilli(millis)
    }

    private fun rad(deg: Double) = deg * PI / 180
    private fun normalize360(d: Double) = ((d % 360) + 360) % 360
    private fun normalize180(d: Double): Double { val n = normalize360(d); return if (n > 180) n - 360 else n }

    private const val J2000 = 2451545.0
    private const val UNIX_EPOCH_JD = 2440587.5
    private const val DAYS_PER_MILLENNIUM = 365250.0
    private const val DAYS_PER_YEAR = 365.2422
    private const val DAYS_PER_DEGREE = DAYS_PER_YEAR / 360
    private const val SECONDS_PER_DAY = 86400.0
    private const val ARCSEC_PER_DEG = 3600.0
    private const val SERIES_SCALE = 1e8
    private const val MAX_ITERATIONS = 20
    private const val CONVERGED_DEG = 1e-7

    // Truncated VSOP87D series for the Earth (Meeus, appendix III): triples of A, B, C for A·cos(B + C·τ), in 1e-8 rad / AU.
    private val L: List<DoubleArray> = listOf(
        doubleArrayOf(
            175347046.0, 0.0, 0.0, 3341656.0, 4.6692568, 6283.0758500, 34894.0, 4.62610, 12566.15170, 3497.0, 2.7441, 5753.3849,
            3418.0, 2.8289, 3.5231, 3136.0, 3.6277, 77713.7715, 2676.0, 4.4181, 7860.4194, 2343.0, 6.1352, 3930.2097,
            1324.0, 0.7425, 11506.7698, 1273.0, 2.0371, 529.6910, 1199.0, 1.1096, 1577.3435, 990.0, 5.233, 5884.927,
            902.0, 2.045, 26.298, 857.0, 3.508, 398.149, 780.0, 1.179, 5223.694, 753.0, 2.533, 5507.553,
            505.0, 4.583, 18849.228, 492.0, 4.205, 775.523, 357.0, 2.920, 0.067, 317.0, 5.849, 11790.629,
            284.0, 1.899, 796.298, 271.0, 0.315, 10977.079, 243.0, 0.345, 5486.778, 206.0, 4.806, 2544.314,
            205.0, 1.869, 5573.143, 202.0, 2.458, 6069.777, 156.0, 0.833, 213.299, 132.0, 3.411, 2942.463,
            126.0, 1.083, 20.775, 115.0, 0.645, 0.980, 103.0, 0.636, 4694.003, 102.0, 0.976, 15720.839,
            102.0, 4.267, 7.114, 99.0, 6.21, 2146.17, 98.0, 0.68, 155.42, 86.0, 5.98, 161000.69,
            85.0, 1.30, 6275.96, 85.0, 3.67, 71430.70, 80.0, 1.81, 17260.15, 79.0, 3.04, 12036.46,
            75.0, 1.76, 5088.63, 74.0, 3.50, 3154.69, 74.0, 4.68, 801.82, 70.0, 0.83, 9437.76,
            62.0, 3.98, 8827.39, 61.0, 1.82, 7084.90, 57.0, 2.78, 6286.60, 56.0, 4.39, 14143.50,
            56.0, 3.47, 6279.55, 52.0, 0.19, 12139.55, 52.0, 1.33, 1748.02, 51.0, 0.28, 5856.48,
            49.0, 0.49, 1194.45, 41.0, 5.37, 8429.24, 41.0, 2.40, 19651.05, 39.0, 6.17, 10447.39,
            37.0, 6.04, 10213.29, 37.0, 2.57, 1059.38, 36.0, 1.71, 2352.87, 36.0, 1.78, 6812.77,
            33.0, 0.59, 17789.85, 30.0, 0.44, 83996.85, 30.0, 2.74, 1349.87, 25.0, 3.16, 4690.48,
        ),
        doubleArrayOf(
            628331966747.0, 0.0, 0.0, 206059.0, 2.678235, 6283.075850, 4303.0, 2.6351, 12566.1517, 425.0, 1.590, 3.523,
            119.0, 5.796, 26.298, 109.0, 2.966, 1577.344, 93.0, 2.59, 18849.23, 72.0, 1.14, 529.69,
            68.0, 1.87, 398.15, 67.0, 4.41, 5507.55, 59.0, 2.89, 5223.69, 56.0, 2.17, 155.42,
            45.0, 0.40, 796.30, 36.0, 0.47, 775.52, 29.0, 2.65, 7.11, 21.0, 5.34, 0.98,
            19.0, 1.85, 5486.78, 19.0, 4.97, 213.30, 17.0, 2.99, 6275.96, 16.0, 0.03, 2544.31,
            16.0, 1.43, 2146.17, 15.0, 1.21, 10977.08, 12.0, 2.83, 1748.02, 12.0, 3.26, 5088.63,
            12.0, 5.27, 1194.45, 12.0, 2.08, 4694.00, 11.0, 0.77, 553.57, 10.0, 1.30, 6286.60,
            10.0, 4.24, 1349.87, 9.0, 2.70, 242.73, 9.0, 5.64, 951.72, 8.0, 5.30, 2352.87,
            6.0, 2.65, 9437.76, 6.0, 4.67, 4690.48,
        ),
        doubleArrayOf(
            52919.0, 0.0, 0.0, 8720.0, 1.0721, 6283.0758, 309.0, 0.867, 12566.152, 27.0, 0.05, 3.52,
            16.0, 5.19, 26.30, 16.0, 3.68, 155.42, 10.0, 0.76, 18849.23, 9.0, 2.06, 77713.77,
            7.0, 0.83, 775.52, 5.0, 4.66, 1577.34, 4.0, 1.03, 7.11, 4.0, 3.44, 5573.14,
            3.0, 5.14, 796.30, 3.0, 6.05, 5507.55, 3.0, 1.19, 242.73, 3.0, 6.12, 529.69,
            3.0, 0.31, 398.15, 3.0, 2.28, 553.57, 2.0, 4.38, 5223.69, 2.0, 3.75, 0.98,
        ),
        doubleArrayOf(289.0, 5.844, 6283.076, 35.0, 0.0, 0.0, 17.0, 5.49, 12566.15, 3.0, 5.20, 155.42, 1.0, 4.72, 3.52, 1.0, 5.30, 18849.23, 1.0, 5.97, 242.73),
        doubleArrayOf(114.0, 3.142, 0.0, 8.0, 4.13, 6283.08, 1.0, 3.84, 12566.15),
        doubleArrayOf(1.0, 3.14, 0.0),
    )

    private val B: List<DoubleArray> = listOf(
        doubleArrayOf(280.0, 3.199, 84334.662, 102.0, 5.422, 5507.553, 80.0, 3.88, 5223.69, 44.0, 3.70, 2352.87, 32.0, 4.00, 1577.34),
        doubleArrayOf(9.0, 3.90, 5507.55, 6.0, 1.73, 5223.69),
    )

    private val R: List<DoubleArray> = listOf(
        doubleArrayOf(
            100013989.0, 0.0, 0.0, 1670700.0, 3.0984635, 6283.0758500, 13956.0, 3.05525, 12566.15170, 3084.0, 5.1985, 77713.7715,
            1628.0, 1.1739, 5753.3849, 1576.0, 2.8469, 7860.4194, 925.0, 5.453, 11506.770, 542.0, 4.564, 3930.210,
            472.0, 3.661, 5884.927, 346.0, 0.964, 5507.553, 329.0, 5.900, 5223.694, 307.0, 0.299, 5573.143,
            243.0, 4.273, 11790.629, 212.0, 5.847, 1577.344, 186.0, 5.022, 10977.079, 175.0, 3.012, 18849.228,
            110.0, 5.055, 5486.778, 98.0, 0.89, 6069.78, 86.0, 5.69, 15720.84, 86.0, 1.27, 161000.69,
            65.0, 0.27, 17260.15, 63.0, 0.92, 529.69, 57.0, 2.01, 83996.85, 56.0, 5.24, 71430.70,
            49.0, 3.25, 2544.31, 47.0, 2.58, 775.52, 45.0, 5.54, 9437.76, 43.0, 6.01, 6275.96,
            39.0, 5.36, 4694.00, 38.0, 2.39, 8827.39, 37.0, 0.83, 19651.05, 37.0, 4.90, 12139.55,
            36.0, 1.67, 12036.46, 35.0, 1.84, 2942.46, 33.0, 0.24, 7084.90, 32.0, 0.18, 5088.63,
            32.0, 1.78, 398.15, 28.0, 1.21, 6286.60, 28.0, 1.90, 6279.55, 26.0, 4.59, 10447.39,
        ),
        doubleArrayOf(103019.0, 1.107490, 6283.075850, 1721.0, 1.0644, 12566.1517, 702.0, 3.142, 0.0, 32.0, 1.02, 18849.23, 31.0, 2.84, 5507.55, 25.0, 1.32, 5223.69, 18.0, 1.42, 1577.34, 10.0, 5.91, 10977.08, 9.0, 1.42, 6275.96, 9.0, 0.27, 5486.78),
        doubleArrayOf(4359.0, 5.7846, 6283.0758, 124.0, 5.579, 12566.152, 12.0, 3.14, 0.0, 9.0, 3.63, 77713.77, 6.0, 1.87, 5573.14, 3.0, 5.47, 18849.23),
        doubleArrayOf(145.0, 4.273, 6283.076, 7.0, 3.92, 12566.15),
        doubleArrayOf(4.0, 2.56, 6283.08),
    )
}
