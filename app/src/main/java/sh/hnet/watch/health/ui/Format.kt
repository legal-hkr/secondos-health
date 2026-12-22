package sh.hnet.watch.health.ui

import android.content.Context
import android.icu.text.MeasureFormat
import android.icu.text.NumberFormat
import android.icu.util.LocaleData
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.icu.util.ULocale
import android.text.format.DateFormat
import sh.hnet.watch.health.data.Energy
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale

/**
 * Numbers, units and dates as the watch's language and region write them (design SPEC §7.1, §8: no switch of its
 * own; the platform's formats where it has them). Distance follows the region – miles where it measures in them
 * (owner's D106); the profile's values stay metric, as its editors are.
 */
object Format {
    fun number(value: Long, locale: Locale): String = NumberFormat.getIntegerInstance(locale).format(value)

    fun number(value: Int, locale: Locale): String = number(value.toLong(), locale)

    /** Whether [locale]'s region measures the way in miles: the United States' system, and the United Kingdom's. */
    fun miles(locale: Locale): Boolean = LocaleData.getMeasurementSystem(ULocale.forLocale(locale)).let { it == LocaleData.MeasurementSystem.US || it == LocaleData.MeasurementSystem.UK }

    /** A distance of [mm] millimetres: "4,3 km", or "2.7 mi". */
    fun distance(mm: Long, locale: Locale): String {
        val miles = miles(locale)
        return measure(mm / (if (miles) MM_PER_MILE else MM_PER_KM), if (miles) MeasureUnit.MILE else MeasureUnit.KILOMETER, locale, fraction = 1)
    }

    /** A distance of [mm] millimetres as its number and its unit, for where the two are set in different sizes: "4,3" and "km". */
    fun distanceParts(mm: Long, locale: Locale): Pair<String, String> {
        val miles = miles(locale)
        return decimal(mm / (if (miles) MM_PER_MILE else MM_PER_KM), locale) to unit(if (miles) MeasureUnit.MILE else MeasureUnit.KILOMETER, locale)
    }

    /** A workout's way of [mm] millimetres as its number and its unit, to the hundredth: "4,61" and "km" (design SPEC §4.2). */
    fun wayParts(mm: Long, locale: Locale): Pair<String, String> {
        val miles = miles(locale)
        val number = NumberFormat.getInstance(locale).apply {
            minimumFractionDigits = 2
            maximumFractionDigits = 2
        }.format(mm / (if (miles) MM_PER_MILE else MM_PER_KM))
        return number to unit(if (miles) MeasureUnit.MILE else MeasureUnit.KILOMETER, locale)
    }

    /** The same as one, the number and the unit never parted: "4,61 km". */
    fun way(mm: Long, locale: Locale): String = wayParts(mm, locale).let { it.first + NO_BREAK + it.second }

    /**
     * How long a kilometre – a mile where the way is measured in them – takes at [speed] millimetres a second, "10:56";
     * null for standing, or next to it: a pace of an hour says nothing.
     */
    fun pace(speed: Int, locale: Locale): String? {
        if (speed <= 0) return null
        val ms = ((if (miles(locale)) MM_PER_MILE else MM_PER_KM) * 1000 / speed).toLong()
        return if (ms < SLOWEST_MS) clock(ms) else null
    }

    /** A speed of [speed] millimetres a second as its number and its unit: "9,4" and "km/h". */
    fun speedParts(speed: Int, locale: Locale): Pair<String, String> {
        val miles = miles(locale)
        val number = NumberFormat.getInstance(locale).apply {
            minimumFractionDigits = 1
            maximumFractionDigits = 1
        }.format(speed * 3600.0 / (if (miles) MM_PER_MILE else MM_PER_KM))
        return number to unit(if (miles) MeasureUnit.MILE_PER_HOUR else MeasureUnit.KILOMETER_PER_HOUR, locale)
    }

    /** A climb of [mm] millimetres as its number and its unit, in whole metres, or feet: "29" and "m". */
    fun climbParts(mm: Long, locale: Locale): Pair<String, String> {
        val miles = miles(locale)
        return number((mm / (if (miles) MM_PER_FOOT else MM_PER_M)).toLong(), locale) to unit(if (miles) MeasureUnit.FOOT else MeasureUnit.METER, locale)
    }

    private fun unit(unit: MeasureUnit, locale: Locale): String = MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.SHORT).getUnitDisplayName(unit)

    /** A number with one digit after the point at most: "78", "78,5". */
    fun decimal(value: Double, locale: Locale): String = NumberFormat.getInstance(locale).apply {
        minimumFractionDigits = 0
        maximumFractionDigits = 1
    }.format(value)

    fun centimetres(cm: Int, locale: Locale): String = measure(cm.toDouble(), MeasureUnit.CENTIMETER, locale, fraction = 0)

    /** A weight of [grams]: "78 kg", "78,5 kg". */
    fun kilograms(grams: Int, locale: Locale): String = measure(grams / 1000.0, MeasureUnit.KILOGRAM, locale, fraction = 1)

    /** A step length of [mm] millimetres, in whole centimetres: "74 cm". */
    fun stride(mm: Int, locale: Locale): String = centimetres((mm + 5) / 10, locale)

    fun percent(value: Int, locale: Locale): String = NumberFormat.getPercentInstance(locale).format(value / 100.0)

    /** The day [day] (days since 1970) as a day of a month: "12 gru". */
    fun dayOfMonth(day: Long, locale: Locale): String = LocalDate.ofEpochDay(day).format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "dMMM"), locale))

    /** The letter of [day]'s day of the week ("P", "M"), as the family's calendars write it where there is no room for more: seven of them stand under seven bars. */
    fun weekday(day: Long, locale: Locale): String = LocalDate.ofEpochDay(day).dayOfWeek.getDisplayName(TextStyle.NARROW_STANDALONE, locale)

    /** [time] of the day as the watch writes its time, by the user's choice of 12 or 24 hours: "22:00", "10:00 PM". */
    fun time(context: Context, time: LocalTime): String =
        DateFormat.getTimeFormat(context).format(Date.from(time.atDate(LocalDate.now()).atZone(ZoneId.systemDefault()).toInstant()))

    /** An energy of [calories] in whole kilocalories with its [unit], the two never parted: "210 kcal". */
    fun kcal(calories: Long, locale: Locale, unit: String): String = number(Energy.kcal(calories), locale) + NO_BREAK + unit

    /** A length of time of [ms] as a clock counts it: "4:05", "1:02:14". Whole seconds. */
    fun clock(ms: Long): String {
        val seconds = ms / 1000
        val (h, m, s) = Triple(seconds / 3600, seconds / 60 % 60, seconds % 60)
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%d:%02d", m, s)
    }

    /**
     * [text] with nothing to break it at: a value and its unit, or a count and what it counts, stay on one line where
     * several of them are joined into a row's second line – "8 500 kroków, 10 godz." breaks after the comma, not
     * before "godz.".
     */
    fun together(text: String): String = text.replace(' ', NO_BREAK)

    private fun measure(value: Double, unit: MeasureUnit, locale: Locale, fraction: Int): String {
        val numbers = NumberFormat.getInstance(locale).apply {
            minimumFractionDigits = 0
            maximumFractionDigits = fraction
        }
        return MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.SHORT, numbers).format(Measure(value, unit))
    }

    private const val NO_BREAK = '\u00A0'
    private const val MM_PER_KM = 1_000_000.0
    private const val MM_PER_MILE = 1_609_344.0
    private const val MM_PER_M = 1_000.0
    private const val MM_PER_FOOT = 304.8

    /** A kilometre, or a mile, in more than an hour is no pace. */
    private const val SLOWEST_MS = 3_600_000L
}
