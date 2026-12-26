package az.pdr.earning

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

enum class ShareScope(val prefKey: String, val dialogTitle: String, val allowHideCreditNet: Boolean) {
    CURRENT("current", "مشاركة الفترة الحالية", true),
    BATCH("batch", "مشاركة كشف الدفعة", true),
    ALL_BATCHES("all_batches", "مشاركة كل الدفعات", false),
    SUMMARY("summary", "مشاركة ملخص العمل", true)
}

data class ShareOptions(
    val withDetail: Boolean = true,
    val hideCreditNet: Boolean = false,
    val includeJobs: Boolean = true,
    val includeJobPrices: Boolean = true
)

data class ShareRequest(
    val scope: ShareScope,
    val title: String,
    val subtitle: String,
    val currency: String,
    val records: List<RecordRow>,
    val jobs: List<JobRow>,
    val liveOldIds: Set<Long>,
    val carryCents: Long = 0L,
    val batch: PaymentRow? = null,
    val batchKind: RemKind = RemKind.LAST,
    val batchSubPays: List<PayRow> = emptyList(),
    val allBatches: List<PaymentRow> = emptyList(),
    val allPaysByBatch: Map<Long, List<PayRow>> = emptyMap(),
    val allRecordsByBatch: Map<Long, List<RecordRow>> = emptyMap(),
    val allJobsByBatch: Map<Long, List<JobRow>> = emptyMap(),
    val fileName: String
) {
    val hasJobs: Boolean
        get() = when (scope) {
            ShareScope.ALL_BATCHES -> allBatches.any { allJobsByBatch[it.id].orEmpty().isNotEmpty() }
            else -> jobs.isNotEmpty()
        }
}

data class PdfSummaryMetric(
    val label: String,
    val value: String,
    val tone: PdfTone = PdfTone.NEUTRAL
)

enum class PdfTone { NEUTRAL, POSITIVE, NEGATIVE, WARN }

data class PdfEntry(
    val date: String,
    val title: String,
    val detail: String,
    val amount: String,
    val tone: PdfTone = PdfTone.NEUTRAL,
    val isJob: Boolean = false
)

data class PdfReportData(
    val title: String,
    val subtitle: String,
    val footerNote: String,
    val metrics: List<PdfSummaryMetric>,
    val keyLabel: String?,
    val keyValue: String?,
    val keyTone: PdfTone = PdfTone.POSITIVE,
    val extraRows: List<Pair<String, String>>,
    val entries: List<PdfEntry>,
    val jobEntries: List<PdfEntry>,
    val fileName: String
)

internal object ShareFormatter {
    private const val RLM = "\u200F"
    private const val SEP = "━━━━━━━━━━━━━━"
    private const val BOX = "▬▬▬▬▬▬▬▬▬▬▬▬▬▬"
    private val shortDateFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.forLanguageTag("ar"))

    private fun bold(s: String) = "*$s*"

    internal fun clean(s: String): String =
        s.trim()
            .replace('*', '×')
            .replace('_', 'ـ')
            .replace('~', '∼')
            .replace('`', 'ʼ')

    private fun formatShortDate(iso: String): String =
        runCatching { LocalDate.parse(iso).format(shortDateFmt) }.getOrDefault(iso)

    private fun formatDayTitle(iso: String): String =
        runCatching { LocalDate.parse(iso).format(day) }.getOrDefault(iso)

    private fun formatDuration(minutes: Int): String {
        val safe = minutes.coerceAtLeast(0)
        val h = safe / 60
        val m = safe % 60
        return if (h > 0) "${ltr("$h:${m.toString().padStart(2, '0')}")} ساعة" else "${ltr("$m")} دقيقة"
    }

    private fun rangeText(records: List<RecordRow>, jobs: List<JobRow>): String {
        val dates = (records.map { it.date } + jobs.map { it.date }).filter { it.isNotBlank() }.sorted()
        return when {
            dates.isEmpty() -> "بلا تواريخ"
            dates.first() == dates.last() -> formatShortDate(dates.first())
            else -> "${formatShortDate(dates.first())} ← ${formatShortDate(dates.last())}"
        }
    }

    private fun applyRtl(lines: List<String>): String =
        lines.joinToString("\n").split('\n').joinToString("\n") { line ->
            if (line.isEmpty()) "" else "$RLM$line"
        }

    fun buildText(req: ShareRequest, options: ShareOptions): String {
        val hide = req.scope.allowHideCreditNet && options.hideCreditNet
        val showJobs = options.includeJobs && req.hasJobs
        val showPrices = showJobs && options.includeJobPrices

        return when (req.scope) {
            ShareScope.ALL_BATCHES -> buildAllBatchesText(req, options.withDetail, showJobs, showPrices)
            ShareScope.CURRENT -> buildCurrentText(req, options.withDetail, hide, showJobs, showPrices)
            ShareScope.BATCH -> buildBatchText(req, options.withDetail, hide, showJobs, showPrices)
            ShareScope.SUMMARY -> buildSummaryText(req, options.withDetail, hide, showJobs, showPrices)
        }
    }

    private fun totalsBlock(records: List<RecordRow>, currency: String, hideCreditNet: Boolean, showNet: Boolean): List<String> {
        val workDays = records.asSequence().filter { it.type == "work" }.map { it.date }.toSet().size
        val mins = kotlin.math.round(Money.totalMinutes(records)).toInt()
        val workCents = Money.workTotalCents(records)
        val remoteCents = Money.remoteWorkCents(records)
        val advCents = Money.advancesCents(records)

        return buildList {
            add("📆 أيام العمل: ${ltr("$workDays")}")
            add("⌛ مجموع الساعات: ${formatDuration(mins)}")
            add("💰 الأجور: ${Money.format(workCents, currency)}")
            if (remoteCents > 0L) add("🏠 منها عن بعد: ${Money.format(remoteCents, currency)}")
            if (!hideCreditNet) {
                add("🔻 الكريدي: ${Money.formatSigned(-advCents, currency)}")
                if (showNet) add("✅ الصافي: ${Money.formatSigned(workCents - advCents, currency)}")
            }
        }
    }

    private fun recordLine(r: RecordRow, currency: String): String {
        val note = if (r.note.isNotBlank()) " • ${clean(r.note)}" else ""
        return when {
            r.type != "work" -> "🔻 ${bold(Money.formatSigned(-r.cents, currency))} • كريدي$note"
            r.remote -> "🏠 ${bold(Money.format(r.cents, currency))} • عن بعد$note"
            else -> {
                val range = if (r.startTime.isNotBlank() && r.endTime.isNotBlank()) {
                    "${ltr("${r.startTime}–${r.endTime}")} • "
                } else ""
                "💰 ${bold(Money.format(pay(r), currency))} • $range${formatDuration(kotlin.math.round(r.mins).toInt())}$note"
            }
        }
    }

    private fun jobLine(j: JobRow, currency: String, liveOldIds: Set<Long>, showPrices: Boolean): String {
        val parts = buildList {
            val dev = j.dev.ifBlank { j.pr }
            if (dev.isNotBlank()) add(Jobs.isoName(clean(dev)))
            if (j.dev.isNotBlank() && j.pr.isNotBlank()) add(Jobs.isoName(clean(j.pr)))
            if (j.remote) {
                add(if (Jobs.isSettled(j, liveOldIds)) "عن بعد" else "عن بعد (غير محسوب)")
            }
        }
        val label = parts.joinToString(" • ").ifEmpty { "عنصر" }
        val price = if (showPrices) " • ${bold(Money.format(j.cents, currency))}" else ""
        return "🔧 $label$price"
    }

    private fun dayGroups(
        records: List<RecordRow>,
        jobs: List<JobRow>,
        currency: String,
        liveOldIds: Set<Long>,
        hideCreditNet: Boolean,
        showJobs: Boolean,
        showPrices: Boolean
    ): List<String> {
        val visibleRecs = if (hideCreditNet) records.filter { it.type == "work" } else records
        val recByDay = visibleRecs.groupBy { it.date }
        val jobByDay = if (showJobs) jobs.groupBy { it.date } else emptyMap()
        val days = (recByDay.keys + jobByDay.keys).filter { it.isNotBlank() }.sorted()

        val out = mutableListOf<String>()
        days.forEachIndexed { idx, d ->
            if (idx > 0) out += ""
            val dayRecs = recByDay[d].orEmpty().sortedWith(compareBy({ if (it.type == "work") 0 else 1 }, { it.startTime }, { it.oldId }))
            val dayJobs = jobByDay[d].orEmpty().sortedWith(compareBy({ it.t }, { it.oldId }))

            if (dayRecs.size > 1) {
                val net = Money.workTotalCents(dayRecs) - Money.advancesCents(dayRecs)
                out += "📌 ${bold(formatDayTitle(d))} • ${Money.formatSigned(net, currency)}"
            } else {
                out += "📌 ${bold(formatDayTitle(d))}"
            }
            dayRecs.forEach { out += recordLine(it, currency) }
            dayJobs.forEach { out += jobLine(it, currency, liveOldIds, showPrices) }
        }
        return out
    }

    private fun payLines(subPays: List<PayRow>, currency: String): List<String> {
        val sorted = Batches.sortSubPays(subPays)
        if (sorted.size <= 1) return emptyList()
        return sorted.mapIndexed { i, sp ->
            val note = if (sp.note.isNotBlank()) " • ${clean(sp.note)}" else ""
            "   ${ltr("${i + 1})") } ${formatShortDate(sp.date)}: ${Money.format(sp.cents, currency)}$note"
        }
    }

    private fun remLine(remain: Long, kind: RemKind, currency: String): String? {
        if (remain == 0L) return null
        return when {
            kind == RemKind.CARRIED -> "📎 متبقٍّ (رُحِّل إلى الدفعة التالية): ${Money.formatSigned(remain, currency)}"
            kind == RemKind.OLD -> "📎 رصيد قديم (سُوّي خارج التطبيق): ${Money.formatSigned(remain, currency)}"
            remain > 0L -> "⏳ بقي لك (رُحِّل): ${Money.format(remain, currency)}"
            else -> "➕ زيادة (خُصمت لاحقاً): ${Money.format(-remain, currency)}"
        }
    }

    private fun buildCurrentText(
        req: ShareRequest,
        withDetail: Boolean,
        hide: Boolean,
        showJobs: Boolean,
        showPrices: Boolean
    ): String {
        val recs = req.records.sortedWith(compareBy({ it.date }, { it.oldId }))
        val due = Money.dueCents(req.carryCents, recs)
        val out = mutableListOf(
            "📋 ${bold(req.title)}",
            "🗓 ${rangeText(recs, if (showJobs) req.jobs else emptyList())}",
            SEP
        )
        out += totalsBlock(recs, req.currency, hideCreditNet = hide, showNet = false)
        if (!hide && req.carryCents != 0L) {
            out += "↩️ مرحّل من الدفعة السابقة: ${Money.formatSigned(req.carryCents, req.currency)}"
        }
        if (showJobs) {
            out += jobSummaryLine(req.jobs, req.currency, req.liveOldIds, showPrices)
        }
        if (!hide) {
            out += listOf("", BOX, "🧾 ${bold("المستحق الآن: ${Money.formatSigned(due, req.currency)}")}", BOX)
        }
        if (withDetail && (recs.isNotEmpty() || (showJobs && req.jobs.isNotEmpty()))) {
            out += ""
            out += "📑 ${bold("التفاصيل")}"
            out += dayGroups(recs, req.jobs, req.currency, req.liveOldIds, hide, showJobs, showPrices)
        }
        return applyRtl(out)
    }

    private fun buildSummaryText(
        req: ShareRequest,
        withDetail: Boolean,
        hide: Boolean,
        showJobs: Boolean,
        showPrices: Boolean
    ): String {
        val recs = req.records.sortedWith(compareBy({ it.date }, { it.oldId }))
        val net = Money.workTotalCents(recs) - Money.advancesCents(recs)
        val out = mutableListOf(
            "📋 ${bold(req.title)}",
            "🗓 ${req.subtitle}",
            SEP
        )
        out += totalsBlock(recs, req.currency, hideCreditNet = hide, showNet = false)
        if (showJobs) {
            out += jobSummaryLine(req.jobs, req.currency, req.liveOldIds, showPrices)
        }
        if (!hide) {
            out += listOf("", BOX, "✅ ${bold("الصافي: ${Money.formatSigned(net, req.currency)}")}", BOX)
        }
        if (withDetail && (recs.isNotEmpty() || (showJobs && req.jobs.isNotEmpty()))) {
            out += ""
            out += "📑 ${bold("التفاصيل")}"
            out += dayGroups(recs, req.jobs, req.currency, req.liveOldIds, hide, showJobs, showPrices)
        }
        return applyRtl(out)
    }

    private fun buildBatchText(
        req: ShareRequest,
        withDetail: Boolean,
        hide: Boolean,
        showJobs: Boolean,
        showPrices: Boolean
    ): String {
        val b = req.batch ?: return buildSummaryText(req, withDetail, hide, showJobs, showPrices)
        val recs = req.records.sortedWith(compareBy({ it.date }, { it.oldId }))
        val subPays = Batches.sortSubPays(req.batchSubPays)
        val out = mutableListOf(
            "📋 ${bold(req.title)}",
            "🗓 ${(if (subPays.size > 1) "أول استلام: " else "تاريخ الاستلام: ")}${formatShortDate(b.paidAt)}",
            "🗓 الفترة: ${rangeText(recs, if (showJobs) req.jobs else emptyList())}",
            SEP
        )
        out += totalsBlock(recs, req.currency, hideCreditNet = hide, showNet = false)
        if (!hide) {
            if (b.carryIn != 0L) out += "↩️ مرحّل قبلها: ${Money.formatSigned(b.carryIn, req.currency)}"
            out += "🧾 المستحق: ${Money.formatSigned(b.due, req.currency)}"
            out += payLines(subPays, req.currency)
            if (b.adj != 0L) out += "↪️ تسوية من دفعة سابقة: ${Money.formatSigned(b.adj, req.currency)}"
            remLine(b.remain, req.batchKind, req.currency)?.let { out += it }
            if (subPays.size == 1 && subPays[0].note.isNotBlank()) out += "📝 ${clean(subPays[0].note)}"
        }
        if (showJobs) {
            out += jobSummaryLine(req.jobs, req.currency, req.liveOldIds, showPrices)
        }
        if (!hide) {
            out += listOf("", BOX, "💵 ${bold("المستلم: ${Money.format(b.received, req.currency)}")}", BOX)
        }
        if (withDetail && (recs.isNotEmpty() || (showJobs && req.jobs.isNotEmpty()))) {
            out += ""
            out += "📑 ${bold("التفاصيل")}"
            out += dayGroups(recs, req.jobs, req.currency, req.liveOldIds, hide, showJobs, showPrices)
        }
        return applyRtl(out)
    }

    private fun buildAllBatchesText(
        req: ShareRequest,
        withDetail: Boolean,
        showJobs: Boolean,
        showPrices: Boolean
    ): String {
        val ordered = Batches.sortPayments(req.allBatches)
        var total = 0L
        val out = mutableListOf(
            "📋 ${bold("كشف الدفعات")}",
            "🗂 عدد الدفعات: ${ltr("${ordered.size}")}",
            SEP
        )
        ordered.forEachIndexed { idx, b ->
            val recs = req.allRecordsByBatch[b.id].orEmpty().sortedWith(compareBy({ it.date }, { it.oldId }))
            val jobs = req.allJobsByBatch[b.id].orEmpty()
            val subPays = req.allPaysByBatch[b.id].orEmpty()
            total += b.received
            out += ""
            out += "📌 ${bold("${idx + 1}) ${formatShortDate(b.paidAt)}")}"
            out += "🗓 ${rangeText(recs, if (showJobs) jobs else emptyList())}"
            if (b.carryIn != 0L) out += "↩️ مرحّل قبلها: ${Money.formatSigned(b.carryIn, req.currency)}"
            out += "🧾 المستحق: ${Money.formatSigned(b.due, req.currency)}"
            out += "💵 المستلم: ${Money.format(b.received, req.currency)}"
            out += payLines(subPays, req.currency)
            if (b.adj != 0L) out += "↪️ تسوية من دفعة سابقة: ${Money.formatSigned(b.adj, req.currency)}"
            remLine(b.remain, Batches.remKind(ordered, idx), req.currency)?.let { out += it }
            if (withDetail && (recs.isNotEmpty() || (showJobs && jobs.isNotEmpty()))) {
                out += ""
                out += dayGroups(recs, jobs, req.currency, req.liveOldIds, false, showJobs, showPrices)
            }
        }
        out += listOf("", BOX, "💵 ${bold("مجموع المستلم: ${Money.format(total, req.currency)}")}", BOX)
        return applyRtl(out)
    }

    private fun jobSummaryLine(jobs: List<JobRow>, currency: String, liveOldIds: Set<Long>, showPrices: Boolean): String {
        val uncounted = jobs.count { it.remote && !Jobs.isSettled(it, liveOldIds) }
        val base = if (showPrices) {
            "🔧 العناصر: ${ltr("${jobs.size}")} (${Money.format(jobs.sumOf { it.cents }, currency)})"
        } else {
            "🔧 العناصر: ${ltr("${jobs.size}")}"
        }
        return if (uncounted > 0) "$base • منها ${ltr("$uncounted")} غير محسوب" else base
    }

    fun buildPdfData(req: ShareRequest, options: ShareOptions): PdfReportData {
        val hide = req.scope.allowHideCreditNet && options.hideCreditNet
        val showJobs = options.includeJobs && req.hasJobs
        val showPrices = showJobs && options.includeJobPrices

        val allRecs = when (req.scope) {
            ShareScope.ALL_BATCHES -> req.allBatches.flatMap { req.allRecordsByBatch[it.id].orEmpty() }
            else -> req.records
        }.sortedWith(compareBy({ it.date }, { it.oldId }))

        val allJobs = when (req.scope) {
            ShareScope.ALL_BATCHES -> req.allBatches.flatMap { req.allJobsByBatch[it.id].orEmpty() }
            else -> req.jobs
        }.sortedWith(compareBy({ it.date }, { it.t }, { it.oldId }))

        val workDays = allRecs.asSequence().filter { it.type == "work" }.map { it.date }.toSet().size
        val mins = Money.totalMinutes(allRecs).toInt()
        val workCents = Money.workTotalCents(allRecs)
        val advCents = Money.advancesCents(allRecs)
        val netCents = workCents - advCents

        val metrics = mutableListOf(
            PdfSummaryMetric("أيام العمل", ltr("$workDays")),
            PdfSummaryMetric("مجموع الساعات", formatDuration(mins)),
            PdfSummaryMetric("الأجور", Money.format(workCents, req.currency), PdfTone.POSITIVE)
        )
        if (!hide && req.scope != ShareScope.ALL_BATCHES) {
            metrics += PdfSummaryMetric("الكريدي", Money.formatSigned(-advCents, req.currency), PdfTone.NEGATIVE)
        }
        if (showJobs) {
            metrics += PdfSummaryMetric(
                "العناصر",
                if (showPrices) "${ltr("${allJobs.size}")} · ${Money.format(allJobs.sumOf { it.cents }, req.currency)}" else ltr("${allJobs.size}"),
                PdfTone.WARN
            )
        }

        val extras = mutableListOf<Pair<String, String>>()
        var keyLabel: String? = null
        var keyValue: String? = null
        var keyTone = PdfTone.POSITIVE

        when (req.scope) {
            ShareScope.CURRENT -> if (!hide) {
                if (req.carryCents != 0L) extras += "مرحّل من الدفعة السابقة" to Money.formatSigned(req.carryCents, req.currency)
                val due = Money.dueCents(req.carryCents, allRecs)
                keyLabel = "المستحق الآن"
                keyValue = Money.formatSigned(due, req.currency)
                keyTone = if (due < 0L) PdfTone.NEGATIVE else PdfTone.POSITIVE
            }
            ShareScope.SUMMARY -> if (!hide) {
                keyLabel = "الصافي"
                keyValue = Money.formatSigned(netCents, req.currency)
                keyTone = if (netCents < 0L) PdfTone.NEGATIVE else PdfTone.POSITIVE
            }
            ShareScope.BATCH -> {
                val b = req.batch
                if (!hide && b != null) {
                    if (b.carryIn != 0L) extras += "مرحّل قبلها" to Money.formatSigned(b.carryIn, req.currency)
                    extras += "المستحق" to Money.formatSigned(b.due, req.currency)
                    Batches.sortSubPays(req.batchSubPays).takeIf { it.size > 1 }?.forEach { sp ->
                        extras += "استلام ${formatShortDate(sp.date)}" to Money.format(sp.cents, req.currency)
                    }
                    if (b.adj != 0L) extras += "تسوية من دفعة سابقة" to Money.formatSigned(b.adj, req.currency)
                    if (b.remain != 0L) {
                        val lbl = when {
                            req.batchKind == RemKind.CARRIED -> "رُحِّل للدفعة التالية"
                            req.batchKind == RemKind.OLD -> "رصيد قديم"
                            b.remain > 0L -> "بقي لك (رُحِّل)"
                            else -> "زيادة (خُصمت لاحقاً)"
                        }
                        extras += lbl to Money.formatSigned(b.remain, req.currency)
                    }
                    keyLabel = "المستلم"
                    keyValue = Money.format(b.received, req.currency)
                    keyTone = PdfTone.POSITIVE
                }
            }
            ShareScope.ALL_BATCHES -> {
                val ordered = Batches.sortPayments(req.allBatches)
                ordered.forEachIndexed { idx, b ->
                    extras += "${idx + 1}) ${formatShortDate(b.paidAt)}" to Money.format(b.received, req.currency)
                }
                keyLabel = "مجموع المستلم"
                keyValue = Money.format(ordered.sumOf { it.received }, req.currency)
                keyTone = PdfTone.POSITIVE
            }
        }

        val entries = if (options.withDetail) {
            (if (hide) allRecs.filter { it.type == "work" } else allRecs).map { r ->
                when {
                    r.type != "work" -> PdfEntry(
                        date = r.date,
                        title = "كريدي",
                        detail = clean(r.note),
                        amount = Money.formatSigned(-r.cents, req.currency),
                        tone = PdfTone.NEGATIVE
                    )
                    r.remote -> PdfEntry(
                        date = r.date,
                        title = "عمل عن بعد",
                        detail = clean(r.note),
                        amount = Money.format(r.cents, req.currency),
                        tone = PdfTone.POSITIVE
                    )
                    else -> {
                        val span = if (r.startTime.isNotBlank() && r.endTime.isNotBlank()) "${r.startTime}–${r.endTime} · " else ""
                        val notePart = if (r.note.isNotBlank()) " · ${clean(r.note)}" else ""
                        PdfEntry(
                            date = r.date,
                            title = "عمل بالمحل",
                            detail = "${ltr(span)}${formatDuration(kotlin.math.round(r.mins).toInt())}$notePart",
                            amount = Money.format(pay(r), req.currency),
                            tone = PdfTone.POSITIVE
                        )
                    }
                }
            }
        } else emptyList()

        val jobEntries = if (options.withDetail && showJobs) {
            allJobs.map { j ->
                val title = clean(j.dev.ifBlank { j.pr }).ifEmpty { "عنصر" }
                val parts = buildList {
                    if (j.dev.isNotBlank() && j.pr.isNotBlank()) add(clean(j.pr))
                    if (j.remote) add(if (Jobs.isSettled(j, req.liveOldIds)) "عن بعد" else "عن بعد · غير محسوب")
                }
                PdfEntry(
                    date = j.date,
                    title = title,
                    detail = parts.joinToString(" · "),
                    amount = if (showPrices) Money.format(j.cents, req.currency) else "",
                    tone = if (j.remote && !Jobs.isSettled(j, req.liveOldIds)) PdfTone.WARN else PdfTone.NEUTRAL,
                    isJob = true
                )
            }
        } else emptyList()

        return PdfReportData(
            title = req.title,
            subtitle = req.subtitle,
            footerNote = "earning · تقرير PDF",
            metrics = metrics,
            keyLabel = keyLabel,
            keyValue = keyValue,
            keyTone = keyTone,
            extraRows = extras,
            entries = entries,
            jobEntries = jobEntries,
            fileName = req.fileName
        )
    }

    // ---- CSV Export (UTF-8 BOM, CRLF, formula-injection neutralization, 3 sections) ----

    private val numericRegex = Regex("^-?\\d+(?:\\.\\d+)?$")

    fun csvCell(value: Any?): String {
        var s = value?.toString() ?: ""
        if (s.isNotEmpty()) {
            val trimmedStart = s.trimStart()
            val first = trimmedStart.firstOrNull()
            val dangerous = first == '=' || first == '+' || first == '@' || first == '-' ||
                s[0] == '\t' || s[0] == '\r'
            if (dangerous && !numericRegex.matches(s.trim())) {
                s = "'$s"
            }
        }
        return if (s.any { it == '"' || it == ',' || it == '\n' || it == '\r' }) {
            "\"${s.replace("\"", "\"\"")}\""
        } else s
    }

    private fun round2(cents: Long): String {
        val absCents = abs(cents)
        val whole = absCents / 100
        val frac = absCents % 100
        val sign = if (cents < 0) "-" else ""
        return when {
            frac == 0L -> "$sign$whole"
            frac % 10L == 0L -> "$sign$whole.${frac / 10}"
            else -> "$sign$whole.${frac.toString().padStart(2, '0')}"
        }
    }

    fun hasCsvContent(data: Snapshot?): Boolean {
        if (data == null) return false
        return data.records.any { it.deletedAt == 0L } ||
            data.payments.isNotEmpty() ||
            data.jobs.any { it.deletedAt == 0L }
    }

    fun buildCsv(data: Snapshot): String {
        val cur = data.currency.trim()
        val curSuffix = if (cur.isNotEmpty()) " ($cur)" else ""
        val paidAtByBatch = data.payments.associate { it.id to it.paidAt }
        val liveOldIds = Jobs.liveRecordOldIds(data.records)
        val orderedBatches = Batches.sortPayments(data.payments)
        val paysByBatch = data.pays.groupBy { it.batch }

        val sections = mutableListOf<String>()

        // Section 1: Records
        val liveRecords = data.records
            .filter { it.deletedAt == 0L }
            .sortedWith(compareBy({ it.date }, { it.oldId }, { it.n }))
        val recordRows = mutableListOf<List<Any?>>(
            listOf("التاريخ", "النوع", "البداية", "النهاية", "استراحة (دقيقة)", "المدة (ساعة)", "المبلغ$curSuffix", "ملاحظة", "الفترة")
        )
        liveRecords.forEach { r ->
            val typeLabel = when {
                r.type != "work" -> "كريدي"
                r.remote -> "عن بعد"
                else -> "عمل"
            }
            val period = if (r.batch == 0L) "الحالية" else "دفعة ${paidAtByBatch[r.batch] ?: r.batch}"
            val hours = if (r.type == "work" && !r.remote) round2(Math.round(r.mins * 100.0 / 60.0)) else ""
            val signedAmount = if (r.type == "work") pay(r) else -r.cents
            recordRows += listOf(
                r.date,
                typeLabel,
                r.startTime,
                r.endTime,
                if (r.brk > 0.0) round2(Math.round(r.brk * 100.0)) else "",
                hours,
                round2(signedAmount),
                r.note,
                period
            )
        }
        sections += recordRows.joinToString("\r\n") { row -> row.joinToString(",") { csvCell(it) } }

        // Section 2: Payments received
        val paymentRows = mutableListOf<List<Any?>>()
        orderedBatches.forEach { b ->
            val subPays = Batches.sortSubPays(
                paysByBatch[b.id].orEmpty().ifEmpty {
                    listOf(PayRow(b.id, 1L, b.paidAt, b.received, ""))
                }
            )
            subPays.forEachIndexed { idx, sp ->
                paymentRows += listOf(
                    sp.date,
                    round2(sp.cents),
                    "دفعة ${b.paidAt}",
                    if (idx == 0) round2(b.due) else "",
                    sp.note
                )
            }
        }
        if (paymentRows.isNotEmpty()) {
            paymentRows.sortBy { it[0].toString() }
            val header = listOf("تاريخ الاستلام", "المبلغ المستلم$curSuffix", "الدفعة", "مستحق الدفعة", "ملاحظة")
            sections += (listOf(header) + paymentRows).joinToString("\r\n") { row -> row.joinToString(",") { csvCell(it) } }
        }

        // Section 3: Jobs (العناصر)
        val liveJobs = data.jobs
            .filter { it.deletedAt == 0L }
            .sortedWith(compareBy({ it.date }, { it.t }, { it.oldId }, { it.n }))
        if (liveJobs.isNotEmpty()) {
            val header = listOf("التاريخ", "الجهاز", "المشكلة", "النوع", "المبلغ$curSuffix", "الحالة", "الفترة")
            val rows = liveJobs.map { j ->
                val kind = if (j.remote) "عن بعد" else "بالمحل"
                val status = when {
                    !j.remote -> "محسوب"
                    Jobs.isSettled(j, liveOldIds) -> "مربوط بأجرة"
                    else -> "غير محسوب"
                }
                val period = if (j.batch == 0L) "الحالية" else "دفعة ${paidAtByBatch[j.batch] ?: j.batch}"
                listOf(j.date, j.dev, j.pr, kind, round2(j.cents), status, period)
            }
            sections += (listOf(header) + rows).joinToString("\r\n") { row -> row.joinToString(",") { csvCell(it) } }
        }

        return "\uFEFF" + sections.joinToString("\r\n\r\n")
    }

    // ---- Direct WhatsApp employer link (digits-only validation, https://wa.me only) ----

    private val phoneSeparatorsRegex = Regex("[\\s\\-().]+")
    private val digitsOnlyRegex = Regex("^\\d{7,15}$")

    /**
     * Normalizes a user-entered phone number to international E.164 digits without '+'.
     * Returns null if invalid or containing unexpected characters.
     */
    fun normalizeWhatsAppPhone(raw: String): String? {
        val cleaned = raw.trim().replace(phoneSeparatorsRegex, "")
        if (cleaned.isEmpty()) return null
        val stripped = when {
            cleaned.startsWith("+") -> cleaned.substring(1)
            cleaned.startsWith("00") -> cleaned.substring(2)
            else -> cleaned
        }
        return if (digitsOnlyRegex.matches(stripped)) stripped else null
    }

    fun isValidWhatsAppPhone(raw: String): Boolean = normalizeWhatsAppPhone(raw) != null

    fun needsCountryCodeHint(raw: String): Boolean {
        val cleaned = raw.trim().replace(phoneSeparatorsRegex, "")
        return cleaned.startsWith("0") && !cleaned.startsWith("00") && cleaned.length in 8..11
    }

    fun buildWhatsAppUrl(rawPhone: String, message: String): String? {
        val digits = normalizeWhatsAppPhone(rawPhone) ?: return null
        val encodedText = java.net.URLEncoder.encode(message, Charsets.UTF_8.name())
            .replace("+", "%20")
        return "https://wa.me/$digits?text=$encodedText"
    }
}
