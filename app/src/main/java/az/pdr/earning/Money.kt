package az.pdr.earning

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val decimalFormat = ThreadLocal.withInitial {
    DecimalFormat("#,##0.##", DecimalFormatSymbols(Locale.US))
}
internal val day = DateTimeFormatter.ofPattern("EEEE، d MMMM", Locale.forLanguageTag("ar"))
internal val fullDay = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.US)

internal object Money {
    fun cents(value: Double): Long = Math.round(value * 100.0)

    fun formatNum(cents: Long): String = (decimalFormat.get() ?: DecimalFormat("#,##0.##", DecimalFormatSymbols(Locale.US))).format(cents / 100.0)

    fun format(cents: Long, currency: String): String = ltr("${formatNum(cents)} $currency")

    fun formatSigned(cents: Long, currency: String): String {
        val sign = when {
            cents < 0 -> "−"
            cents > 0 -> "+"
            else -> ""
        }
        return ltr("$sign${formatNum(kotlin.math.abs(cents))} $currency")
    }

    fun recordPayCents(r: RecordRow): Long =
        if (r.type != "work") r.cents
        else if (r.remote) r.cents
        else Math.round(r.mins * r.rate * 100.0 / 60.0)

    fun hourlyWorkCents(records: List<RecordRow>): Long {
        val sum = records.asSequence()
            .filter { it.type == "work" && !it.remote }
            .sumOf { it.mins * it.rate }
        return cents(sum / 60.0)
    }

    fun remoteWorkCents(records: List<RecordRow>): Long =
        records.asSequence()
            .filter { it.type == "work" && it.remote }
            .sumOf { it.cents }

    fun workTotalCents(records: List<RecordRow>): Long =
        hourlyWorkCents(records) + remoteWorkCents(records)

    fun advancesCents(records: List<RecordRow>): Long =
        records.asSequence()
            .filter { it.type != "work" }
            .sumOf { it.cents }

    fun totalMinutes(records: List<RecordRow>): Double =
        records.asSequence()
            .filter { it.type == "work" && !it.remote }
            .sumOf { it.mins }

    fun dueCents(carry: Long, records: List<RecordRow>): Long =
        carry + workTotalCents(records) - advancesCents(records)

    fun isRateOdd(r: RecordRow): Boolean =
        r.type == "work" && !r.remote && r.rate <= 0

    fun timeSpan(date: String, start: String, end: String): LongRange? = runCatching {
        if (start.isBlank() || end.isBlank()) return@runCatching null
        val from = LocalDate.parse(date).toEpochDay() * 1440L + LocalTime.parse(start).toSecondOfDay() / 60L
        val length = workedMins(start, end, 0)
        from until (from + length)
    }.getOrNull()

    fun findOverlap(
        records: List<RecordRow>,
        editN: Long?,
        date: String,
        start: String,
        end: String,
        activeShift: Shift?,
        nowTime: String
    ): String? {
        val mine = timeSpan(date, start, end) ?: return null
        fun hits(other: LongRange) = mine.first <= other.last && other.first <= mine.last
        val clash = records.firstOrNull { r ->
            r.n != editN && r.type == "work" && !r.remote && r.deletedAt == 0L &&
                timeSpan(r.date, r.startTime, r.endTime)?.let(::hits) == true
        }
        if (clash != null) return "يتداخل مع سجل ${ltr("${clash.startTime}–${clash.endTime}")}"
        if (activeShift != null && timeSpan(activeShift.date, activeShift.start, nowTime)?.let(::hits) == true) {
            return "يتداخل مع الوردية الجارية"
        }
        return null
    }
}

internal fun num(cents: Long) = Money.formatNum(cents)
internal fun ltr(text: String) = "\u2066$text\u2069"
internal fun pay(r: RecordRow) = Money.recordPayCents(r)
