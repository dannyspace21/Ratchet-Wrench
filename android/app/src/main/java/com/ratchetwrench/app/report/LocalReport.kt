// LocalReport.kt — builds the "Vehicle History Report" PDF ON THE PHONE
// (phone-only mode; when connected, the computer/server builds it).
//
// Uses Android's built-in PdfDocument (no extra library).  Same layout as the
// server's report: logo + title, vehicle summary with cost totals, specs with
// their source labels, then every maintenance/repair entry in date order
// with its icon, details and photos.  The file is saved to Downloads.
package com.ratchetwrench.app.report

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.ContextCompat
import com.ratchetwrench.app.R
import com.ratchetwrench.app.domain.EntryDetails
import com.ratchetwrench.app.domain.Kinds
import com.ratchetwrench.app.data.AppDatabase
import com.ratchetwrench.app.data.Attachment
import com.ratchetwrench.app.data.Vehicle
import com.ratchetwrench.app.domain.Catalog
import com.ratchetwrench.app.domain.ReportConfig
import com.ratchetwrench.app.domain.ReportMetrics
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.ratchetwrench.app.ui.miles
import com.ratchetwrench.app.ui.money
import com.ratchetwrench.app.ui.prettyDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter

object LocalReport {
    private const val W = 612 // US Letter, in points
    private const val H = 792
    private const val M = 40f // margin
    private val BRAND = Color.rgb(234, 88, 12)
    private val INK = Color.rgb(17, 24, 39)
    private val MUTED = Color.rgb(100, 116, 139)
    private val LINE = Color.rgb(226, 232, 240)
    private val MAINT = Color.rgb(13, 148, 136)
    private val REPAIR = Color.rgb(220, 38, 38)
    private val INSPECT = Color.rgb(37, 99, 235)
    private val EXPENSE = Color.rgb(124, 58, 237)

    /** Build the PDF and save it to Downloads.  Returns a message for the user.
     *  No [config] = the complete report.  [onProgress] gets (records done, records in the report). */
    suspend fun createAndSave(context: Context, vehicle: Vehicle, currency: String, config: ReportConfig? = null,
                              preparedBy: String = "", onProgress: ((Int, Int) -> Unit)? = null): String = withContext(Dispatchers.IO) {
        val cfg = config ?: ReportConfig.fromQuery(emptyMap(), Catalog.get(context).report)
        // The complete report's contents page needs page numbers: a quick first pass (no pictures decoded) finds them.
        val toc = if (cfg.frontMatter) render(context, vehicle, currency, cfg, preparedBy, null, measure = true, toc = emptyList()).second else emptyList()
        val bytes = render(context, vehicle, currency, cfg, preparedBy, onProgress, measure = false, toc = toc).first
        currentCoroutineContext().ensureActive()  // cancelled: nothing is saved or opened
        val name = (vehicle.fullName().ifBlank { vehicle.displayName() }).replace(Regex("[^A-Za-z0-9]+"), "-") + "-history.pdf"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("Could not save the file.")
        resolver.openOutputStream(uri)!!.use { it.write(bytes) }
        values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        withContext(Dispatchers.Main) {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/pdf")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
        "Saved to Downloads: $name"
    }

    /** A tiny page "pen" that moves down the page and starts new pages. */
    /** A section of the report and the page it starts on (contents page, issue #86). */
    data class Sec(val name: String, val level: Int, val page: Int)

    private class Pen(val doc: PdfDocument, val title: String, val measure: Boolean = false, val front: Boolean = false) {
        val sections = mutableListOf<Sec>()
        var pageNo = 0
        lateinit var page: PdfDocument.Page
        lateinit var canvas: Canvas
        var y = 0f

        fun newPage() {
            if (pageNo > 0) finish()
            pageNo++
            page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, pageNo).create())
            canvas = page.canvas
            y = M
        }

        /** Mark where a section starts (complete report only): a heading never sits alone at the bottom of a page. */
        fun section(name: String, level: Int = 0) {
            if (!front) return
            if (level == 0) ensure(110f)
            sections += Sec(name, level, pageNo)
        }

        fun finish() {
            if (front && pageNo == 1) { doc.finishPage(page); return }  // the cover has no footer
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 8f; color = MUTED }
            canvas.drawText("Ratchet Wrench - $title", M, H - 22f, p)
            val right = "Page $pageNo"
            canvas.drawText(right, W - M - p.measureText(right), H - 22f, p)
            doc.finishPage(page)
        }

        /** Make sure `need` points fit; otherwise start a new page. */
        fun ensure(need: Float) { if (y + need > H - 50f) newPage() }

        fun text(s: String, size: Float, color: Int, bold: Boolean = false, x: Float = M, width: Float = W - 2 * M): Float {
            val p = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size; this.color = color; typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
            val layout = StaticLayout.Builder.obtain(s, 0, s.length, p, width.toInt()).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
            ensure(layout.height.toFloat())
            canvas.save(); canvas.translate(x, y); layout.draw(canvas); canvas.restore()
            y += layout.height
            return layout.height.toFloat()
        }
    }

    private suspend fun render(context: Context, v: Vehicle, currency: String, cfg: ReportConfig, preparedBy: String,
                               onProgress: ((Int, Int) -> Unit)?, measure: Boolean, toc: List<Sec>): Pair<ByteArray, List<Sec>> {
        val db = AppDatabase.get(context)
        val entries = db.entries().observeFor(v.id).first().sortedWith(compareBy({ it.date }, { it.mileage ?: 0 }))
            .filter { cfg.includes(it.kind, it.date) }
        val specs = db.specs().observeFor(v.id).first().filter { it.value.isNotBlank() }
        val allFiles = db.attachments().observeForVehicle(v.id).first()
        val photos = allFiles.filter { it.entry_id != null && it.content_type.startsWith("image/") && cfg.photoOk(it.id) }.groupBy { it.entry_id!! }
        val installed = db.entryParts().observeForVehicle(v.id).first().groupBy { it.entry_id }
        val catalog = Catalog.get(context)
        val order = catalog.specs.mapIndexed { i, s -> s.key to i }.toMap()
        val unit = v.mileage_unit
        val title = v.displayName()

        val doc = PdfDocument()
        val pen = Pen(doc, title, measure, cfg.frontMatter)
        if (cfg.frontMatter) {
            val nPhotos = entries.sumOf { e -> photos[e.id]?.count { a -> a.localPath?.let { File(it).isFile } == true } ?: 0 }
            pen.newPage()
            if (!measure) cover(context, pen, v, cfg, entries, allFiles, preparedBy, currency, unit, nPhotos)
            pen.newPage()
            if (!measure) contents(pen, toc, cfg, entries, specs.size, nPhotos, catalog.report.sections.map { it.key to it.label })
        }
        pen.newPage()
        val c = { pen.canvas }

        // ---- Header: logo tile + title -------------------------------------
        val tile = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BRAND }
        c().drawRoundRect(RectF(M, M, M + 40, M + 40), 9f, 9f, tile)
        ContextCompat.getDrawable(context, R.drawable.ic_launcher_foreground)?.let { d ->
            d.setBounds((M - 10).toInt(), (M - 10).toInt(), (M + 50).toInt(), (M + 50).toInt()); d.draw(c())
        }
        pen.y = M
        pen.text(cfg.title, 20f, INK, bold = true, x = M + 52)
        val day = DateTimeFormatter.ofPattern("MMMM dd, yyyy", java.util.Locale.US)
        val span = cfg.to?.let { "  -  ${cfg.from?.format(day) ?: "start"} to ${it.format(day)}" } ?: ""
        pen.text("$title$span  -  generated ${LocalDate.now().format(DateTimeFormatter.ofPattern("MMMM d, yyyy"))}", 10f, MUTED, x = M + 52)
        pen.y = M + 52
        c().drawRect(M, pen.y, W - M, pen.y + 2, tile)
        pen.y += 16

        // ---- Summary ----------------------------------------------------------
        // Same figures as the server's PDF (report.py): one per record class that has records, then the total.
        val cost = Kinds.ORDER.associateWith { k -> entries.filter { it.kind == k }.sumOf { it.cost_cents ?: 0 } }
        val count = Kinds.ORDER.associateWith { k -> entries.count { it.kind == k } }
        val shown = Kinds.ORDER.filter { cfg.has(it) }
        pen.section("Summary")
        pen.text("Summary", 13f, INK, bold = true); pen.y += 4
        val rows = listOf(
            "Vehicle" to v.fullName().ifBlank { "-" }, "Nickname" to v.nickname.ifBlank { "-" },
            "Type" to if (v.kind == "motorcycle") "Motorcycle" else "Car", "VIN" to v.vin.ifBlank { "-" },
            "Current mileage" to miles(v.current_mileage, unit),
            "Records" to shown.filter { count.getValue(it) > 0 || it == "maintenance" || it == "repair" }
                .joinToString(", ") { "${count.getValue(it)} ${Kinds.LABEL.getValue(it).lowercase()}" }.ifEmpty { "-" },
        ) + shown.filter { it == "maintenance" || it == "repair" || count.getValue(it) > 0 }
            .map { (if (it == "maintenance" || it == "repair") it.replaceFirstChar { c -> c.uppercase() } else Kinds.LABEL.getValue(it)) + " cost" to money(cost.getValue(it), currency) } +
            listOf("Total cost" to money(cost.values.sum(), currency))
        val summaryRows = if (cfg.has("summary")) rows else rows.filter { it.first in setOf("Vehicle", "VIN", "Current mileage") }
        val colW = (W - 2 * M) / 2
        summaryRows.chunked(2).forEach { pair ->
            val top = pen.y
            var bottom = top
            pair.forEachIndexed { i, (k, value) ->
                pen.y = top
                val x = M + i * colW
                pen.text(k, 8.5f, MUTED, x = x, width = 90f)
                pen.y = top
                pen.text(value, 10f, INK, bold = true, x = x + 92, width = colW - 96)
                bottom = maxOf(bottom, pen.y)
            }
            pen.y = bottom + 4
        }
        pen.y += 10

        // ---- Costs & metrics (issue #86): only when ticked ------------------------
        if (cfg.has("metrics")) metrics(context, pen, entries, installed, currency, unit)

        // ---- Specs ------------------------------------------------------------
        if (cfg.has("specs")) {
        pen.section("Specifications")
        pen.text("Specifications", 13f, INK, bold = true); pen.y += 4
        if (specs.isEmpty()) pen.text("No specs recorded yet.", 10f, MUTED)
        specs.sortedBy { order[it.key] ?: 999 }.forEachIndexed { i, s ->
            pen.ensure(16f)
            if (i % 2 == 0) c().drawRect(M, pen.y, W - M, pen.y + 15, Paint().apply { color = Color.rgb(248, 250, 252) })
            val top = pen.y
            pen.text(Catalog.specLabel(context, s.key), 9f, MUTED, x = M + 2, width = 200f); pen.y = top
            pen.text(s.value, 10f, INK, bold = true, x = M + 210, width = 200f); pen.y = top
            pen.text(catalog.spec_sources[s.source] ?: s.source, 8f, MUTED, x = W - M - 110, width = 108f)
            pen.y = top + 15
        }
        pen.y += 14
        }

        // ---- Entries ----------------------------------------------------------
        pen.section("Service history")
        pen.text("Service history", 13f, INK, bold = true); pen.y += 4
        val full = cfg.to == null && Kinds.ORDER.all { cfg.has(it) }
        if (entries.isEmpty()) pen.text(if (full) "No records yet." else "No records match these choices.", 10f, MUTED)
        for ((n, e) in entries.withIndex()) {
            currentCoroutineContext().ensureActive()  // Cancel on the report screen stops here
            if (!measure) onProgress?.invoke(n, entries.size)
            pen.ensure(70f)
            c().drawRect(M, pen.y, W - M, pen.y + 0.6f, Paint().apply { color = LINE })
            pen.y += 8
            val top = pen.y
            val color = when (e.kind) { "repair" -> REPAIR; "inspection" -> INSPECT; "expense" -> EXPENSE; else -> MAINT }
            ContextCompat.getDrawable(context, Catalog.iconRes(context, e.type_key))?.mutate()?.let { d ->
                d.setTint(color); d.setBounds(M.toInt(), top.toInt(), (M + 22).toInt(), (top + 22).toInt()); d.draw(c())
            }
            val tx = M + 32
            val tw = W - M - tx
            pen.text(e.custom_type.ifBlank { Catalog.typeLabel(context, e.type_key) }, 12f, INK, bold = true, x = tx, width = tw - 90)
            val kindText = Kinds.label(e.kind).uppercase()
            val kp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 8f; this.color = color; typeface = Typeface.DEFAULT_BOLD }
            c().drawText(kindText, W - M - kp.measureText(kindText), top + 10, kp)
            val who = if (e.performed_by == "shop") (if (e.shop_name.isNotBlank()) "Shop: ${e.shop_name}" else "Shop") else "DIY"
            pen.text(listOfNotNull(prettyDate(e.date), e.mileage?.let { miles(it, unit) }, e.cost_cents?.let { money(it, currency) } ?: "cost not recorded", who,
                "Imported from Carfax".takeIf { e.source == "carfax" })
                .joinToString("   |   "), 9f, MUTED, x = tx, width = tw)
            pen.y += 2
            if (e.description.isNotBlank()) pen.text(e.description, 9.5f, INK, x = tx, width = tw)
            if (e.parts_used.isNotBlank()) pen.text("Parts: ${e.parts_used}", 9.5f, INK, bold = true, x = tx, width = tw)
            // Same lines as the computer's report: what the owner listed as installed, and the cost breakdown if one was given.
            if (cfg.has("parts")) {
                for (p in installed[e.id].orEmpty()) pen.text("Installed: " + EntryDetails.partLine(p) { money(it, currency) }, 9.5f, INK, bold = true, x = tx, width = tw)
                EntryDetails.breakdownLine(e.parts_cost_cents, e.labor_cost_cents, e.other_cost_cents) { money(it, currency) }.takeIf { it.isNotEmpty() }
                    ?.let { pen.text("Cost breakdown: $it", 9.5f, INK, bold = true, x = tx, width = tw) }
            }
            if (cfg.notes && e.notes.isNotBlank()) pen.text("Notes: ${e.notes}", 9.5f, INK, bold = true, x = tx, width = tw)
            drawPhotos(pen, photos[e.id].orEmpty(), tx, tw)
            pen.y += 8
        }
        if (cfg.docs.isNotEmpty()) documents(pen, allFiles, cfg, catalog.report.documents)
        if (cfg.frontMatter) about(pen, cfg, catalog.report.documents)
        if (!measure) onProgress?.invoke(entries.size, entries.size)
        pen.finish()
        if (measure) { doc.close(); return ByteArray(0) to pen.sections.toList() }
        val out = ByteArrayOutputStream()
        doc.writeTo(out)
        doc.close()
        return out.toByteArray() to pen.sections.toList()
    }

    /** Supporting documents (issue #86): the chosen ones listed, then each attached one as an exhibit.
     *  Same list, caps and wording as the computer's report.  Only files kept on this phone can be attached. */
    /** The "Costs & metrics" page: the same figures as the computer (ReportMetrics / report_metrics.py), each with its basis. */
    private fun metrics(context: Context, pen: Pen, entries: List<com.ratchetwrench.app.data.Entry>,
                        installed: Map<String, List<com.ratchetwrench.app.data.EntryPart>>, currency: String, unit: String) {
        val catalog = Catalog.get(context)
        val rules = catalog.report.metrics
        val m = ReportMetrics.compute(entries.map { ReportMetrics.Rec(it.kind, it.type_key, LocalDate.parse(it.date), it.mileage, it.cost_cents?.toLong()) }, catalog)
        val us = java.util.Locale.US
        fun cash(cents: Long) = money(cents.toInt(), currency)
        fun day(d: LocalDate) = d.format(DateTimeFormatter.ofPattern("MMMM dd, yyyy", us))
        fun plural(n: Int) = if (n == 1) "record" else "records"
        pen.ensure(140f)
        pen.section("Costs & metrics")
        pen.text("Costs & metrics", 13f, INK, bold = true); pen.y += 2
        val span = if (m.first != null && m.last != null) " from ${day(m.first)} to ${day(m.last)}" else ""
        pen.text("Calculated from the ${m.service.count} service ${plural(m.service.count)} in this report$span. Totals count only records " +
            "with a recorded cost: a missing cost is never counted as $0.00, and parts listed on a record are part of its total, not added " +
            "again. Ownership expenses are shown separately.", 8.5f, MUTED)
        pen.y += 6
        // Cards: one per kind with records, then other expenses.
        val cards = Kinds.ORDER.filter { it in m.byKind }.map { (if (it == "expense") "Other expenses" else Kinds.LABEL.getValue(it)) to m.byKind.getValue(it) }
        if (cards.isNotEmpty()) {
            val cw = (W - 2 * M - 10f * (cards.size - 1)) / cards.size
            val top = pen.y
            val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = LINE; style = Paint.Style.STROKE; strokeWidth = 0.8f }
            cards.forEachIndexed { i, (label, t) ->
                val x = M + i * (cw + 10f)
                pen.canvas.drawRect(x, top, x + cw, top + 54f, border)
                pen.y = top + 4; pen.text(label, 8f, MUTED, x = x + 6, width = cw - 12)
                pen.text(if (t.withCost > 0) cash(t.total) else "No cost recorded", 12f, INK, bold = true, x = x + 6, width = cw - 12)
                pen.text("${t.withCost} of ${t.count} ${plural(t.count)} with a cost", 7.5f, MUTED, x = x + 6, width = cw - 12)
            }
            pen.y = top + 64
        }
        val bar = Paint().apply { color = BRAND }
        fun table(title: String, rows: List<Pair<String, ReportMetrics.Tally>>) {
            if (rows.isEmpty()) return
            pen.ensure(40f)
            pen.text(title, 10.5f, INK, bold = true); pen.y += 3
            val biggest = rows.maxOf { it.second.total }.coerceAtLeast(1)
            val w = W - 2 * M
            for ((label, t) in rows) {
                pen.ensure(16f)
                val top = pen.y
                pen.text(label, 9f, INK, width = w * 0.30f); pen.y = top
                val bw = w * 0.30f * t.total / biggest
                if (bw > 0) pen.canvas.drawRect(M + w * 0.30f, top + 4, M + w * 0.30f + bw, top + 11, bar)
                pen.text("${t.withCost} of ${t.count} with a cost", 8.5f, MUTED, x = M + w * 0.62f, width = w * 0.20f); pen.y = top
                val amount = if (t.withCost > 0) cash(t.total) else "not recorded"
                val ap = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9f; color = INK; typeface = Typeface.DEFAULT_BOLD }
                pen.canvas.drawText(amount, W - M - ap.measureText(amount), top + 10, ap)
                pen.y = top + 16
            }
            pen.y += 6
        }
        table("Service spending by category", m.byGroup.map { it.second to it.third })
        table("Service spending by year", m.byYear.map { it.first.toString() to it.second })

        // Calculated values, each with its basis or the reason it isn't shown.
        val missing = m.service.count - m.service.withCost
        val why = mapOf(
            "none" to "no service records in this report",
            "miles" to "needs at least two mileage readings ${"%,d".format(us, rules.min_miles)} $unit apart",
            "costs" to "too many records have no cost ($missing of ${m.service.count})",
            "days" to "the records cover less than a year",
        )
        val calc = mutableListOf<Triple<String, String, String>>()
        val mi = m.miles
        calc += if (m.perMileTenthsCent != null && mi != null) {
            val driven = mi.high - mi.low
            Triple("Service cost per " + (if (unit == "mi") "mile" else unit), "%.1f cents per %s".format(us, m.perMileTenthsCent / 10.0, unit),
                "${cash(m.service.total)} of service spending / ${"%,d".format(us, driven)} $unit between the lowest and highest readings " +
                    "(${"%,d".format(us, mi.low)} to ${"%,d".format(us, mi.high)})")
        } else Triple("Service cost per " + (if (unit == "mi") "mile" else unit), "Not shown", why.getValue(m.perMileReason ?: "none"))
        calc += if (m.perYearCents != null && m.first != null && m.last != null) {
            Triple("Average service cost per year", cash(m.perYearCents),
                "${cash(m.service.total)} over ${"%,d".format(us, java.time.temporal.ChronoUnit.DAYS.between(m.first, m.last))} days (${day(m.first)} to ${day(m.last)})")
        } else Triple("Average service cost per year", "Not shown", why.getValue(m.perYearReason ?: "none"))
        pen.ensure(60f)
        pen.text("Calculated values", 10.5f, INK, bold = true); pen.y += 3
        val lw = (W - 2 * M) * 0.36f
        for ((label, value, basis) in calc) {
            pen.ensure(34f)
            val top = pen.y
            pen.text(label, 9f, INK, width = lw); pen.y = top
            pen.text(value, 9.5f, INK, bold = true, x = M + lw, width = W - 2 * M - lw)
            pen.text("Calculated: $basis", 8f, MUTED, x = M + lw, width = W - 2 * M - lw)
            pen.y += 4
        }

        // Mileage over time.
        val pts = entries.filter { it.mileage != null && it.kind in ReportMetrics.SERVICE }
            .map { LocalDate.parse(it.date) to it.mileage!! }.sortedWith(compareBy({ it.first }, { it.second }))
        if (pts.size >= 2) {
            pen.ensure(120f); pen.y += 4
            pen.text("Mileage over time", 10.5f, INK, bold = true); pen.y += 4
            val x0 = M + 50f; val y0 = pen.y; val w = W - M - x0; val h = 80f
            val d0 = pts.first().first.toEpochDay(); val d1 = pts.last().first.toEpochDay()
            val lo = pts.minOf { it.second }; val hi = pts.maxOf { it.second }
            pen.canvas.drawRect(x0, y0, x0 + w, y0 + h, Paint().apply { color = LINE; style = Paint.Style.STROKE; strokeWidth = 0.8f })
            val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 7f; color = MUTED }
            val hiT = "%,d".format(us, hi); val loT = "%,d".format(us, lo)
            pen.canvas.drawText(hiT, x0 - 4 - small.measureText(hiT), y0 + 7, small)
            pen.canvas.drawText(loT, x0 - 4 - small.measureText(loT), y0 + h, small)
            val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BRAND; strokeWidth = 1.6f }
            val xy = pts.map { (d, v) ->
                (x0 + w * (d.toEpochDay() - d0) / maxOf(1L, d1 - d0)) to (y0 + h - h * (v - lo) / maxOf(1, hi - lo))
            }
            xy.zipWithNext().forEach { (a, b) -> pen.canvas.drawLine(a.first, a.second, b.first, b.second, line) }
            val first = day(pts.first().first); val last = day(pts.last().first)
            pen.canvas.drawText(first, x0, y0 + h + 10, small)
            pen.canvas.drawText(last, x0 + w - small.measureText(last), y0 + h + 10, small)
            pen.y = y0 + h + 20
        }

        if (m.repeats.isNotEmpty()) {
            pen.ensure(40f)
            pen.text("Repairs done more than once", 10.5f, INK, bold = true); pen.y += 3
            val short = DateTimeFormatter.ofPattern("MMM dd, yyyy", us)
            for (r in m.repeats) pen.text("${Catalog.typeLabel(context, r.typeKey)}: ${r.count} times (${r.days.joinToString(", ") { it.format(short) }})", 9f, INK)
            pen.y += 6
        }

        // Parts installed (component replacement history), from the parts listed on the records.
        val parts = entries.flatMap { e -> installed[e.id].orEmpty().map { e to it } }
        if (parts.isNotEmpty()) {
            pen.ensure(40f)
            pen.text("Parts installed", 10.5f, INK, bold = true); pen.y += 3
            val w = W - 2 * M
            for ((e, p) in parts) {
                val top = pen.y
                pen.text(EntryDetails.partLine(p) { money(it, currency) }, 9f, INK, width = w * 0.55f)
                val bottom = pen.y; pen.y = top
                pen.text(listOfNotNull(prettyDate(e.date), e.mileage?.let { miles(it, unit) }).joinToString("   |   "), 9f, MUTED, x = M + w * 0.57f, width = w * 0.43f)
                pen.y = maxOf(bottom, pen.y) + 2
            }
        }
        pen.y += 14
    }

    private suspend fun documents(pen: Pen, files: List<Attachment>, cfg: ReportConfig, rules: com.ratchetwrench.app.domain.ReportDocs) {
        val docs = files.filter { it.category in rules.categories && it.deleted_at == null }.sortedWith(compareBy({ it.created_at }, { it.id }))
        val byId = docs.associateBy { it.id }
        val plan = cfg.planDocuments(docs.map { it.id to (if (it.content_type.startsWith("image/")) 1 else it.page_count) }, rules)
        if (plan.isEmpty()) return
        fun local(a: Attachment) = a.localPath?.let { File(it) }?.takeIf { it.isFile }
        // How many pages each attached PDF really gives (0 = not on this phone or can't be read).
        val got = plan.filter { it.mode == "att" && byId.getValue(it.id).content_type == "application/pdf" }.associate { p ->
            p.id to (local(byId.getValue(p.id))?.let { f -> runCatching { pdfPageCount(f) }.getOrDefault(0) }?.let { minOf(it, p.pages) } ?: 0)
        }
        pen.newPage()
        pen.section("Supporting documents")
        pen.text("Supporting documents", 13f, INK, bold = true)
        pen.text("Documents the owner chose to include. Attached ones follow this list as exhibits; listed ones are kept in Ratchet Wrench.", 9f, MUTED)
        pen.y += 6
        var exhibit = 0
        val rows = plan.map { p ->
            val a = byId.getValue(p.id)
            val image = a.content_type.startsWith("image/")
            val total = if (image) 1 else a.page_count
            val k = got[p.id] ?: 0
            val how = when {
                p.mode == "att" && image && local(a) != null -> "Attached as Exhibit ${++exhibit}"
                p.mode == "att" && !image && k > 0 -> "Attached as Exhibit ${++exhibit} " +
                    if (total == null || k >= total) "($k page${if (k != 1) "s" else ""})" else "(first $k of $total pages; the rest is kept in Ratchet Wrench)"
                p.mode == "att" && local(a) == null -> "Listed only: the file isn't on this phone, so it isn't attached"
                p.mode == "att" -> "Listed only: the file couldn't be read, so it isn't attached"
                else -> "Listed only: kept in Ratchet Wrench"
            }
            Triple(a, how, if (how.startsWith("Attached")) exhibit else null)
        }
        for ((a, how, _) in rows) {
            pen.ensure(50f)
            pen.canvas.drawRect(M, pen.y, W - M, pen.y + 0.6f, Paint().apply { color = LINE })
            pen.y += 5
            pen.text(docName(a, rules), 10f, INK, bold = true)
            val image = a.content_type.startsWith("image/")
            val size = if (image) "image" else a.page_count?.let { "$it page${if (it != 1) "s" else ""}" } ?: "PDF"
            val added = runCatching { prettyDate(a.created_at.take(10)) }.getOrDefault("")
            pen.text(listOf(rules.categories[a.category] ?: "Document", if (added.isNotBlank()) "added $added" else "", size).filter { it.isNotBlank() }.joinToString("   |   "), 9f, MUTED)
            pen.text(how, 9f, INK)
            pen.y += 4
        }
        for ((a, _, number) in rows) {
            if (number == null) continue
            currentCoroutineContext().ensureActive()
            pen.newPage()
            pen.section("Exhibit $number - ${docName(a, rules)}", level = 1)
            pen.text("Exhibit $number", 16f, INK, bold = true)
            pen.text(docName(a, rules), 10f, MUTED)
            pen.y += 8
            val f = local(a) ?: continue
            if (pen.measure) {  // first pass: only the page count matters
                if (!a.content_type.startsWith("image/")) repeat(got[a.id] ?: 0) { pen.newPage() }
                continue
            }
            if (a.content_type.startsWith("image/")) {
                decodeScaled(f, 1600)?.let { bmp -> drawFit(pen, bmp, pen.y); bmp.recycle() }
            } else {
                val k = got[a.id] ?: 0
                pen.text("$k page${if (k != 1) "s" else ""} follow.", 10f, INK)
                renderPdfPages(f, k) { bmp ->
                    pen.newPage()
                    drawFit(pen, bmp, M)
                }
            }
        }
    }

    private fun docName(a: Attachment, rules: com.ratchetwrench.app.domain.ReportDocs) =
        a.caption.ifBlank { a.original_name }.ifBlank { rules.categories[a.category] ?: "Document" }

    /** Draw a picture as large as fits between [top] and the footer, keeping its shape. */
    private fun drawFit(pen: Pen, bmp: Bitmap, top: Float) {
        val boxW = W - 2 * M
        val boxH = H - 50f - top
        val s = minOf(boxW / bmp.width, boxH / bmp.height)
        val w = bmp.width * s; val h = bmp.height * s
        val x = M + (boxW - w) / 2
        pen.canvas.drawBitmap(bmp, null, RectF(x, top, x + w, top + h), Paint(Paint.FILTER_BITMAP_FLAG))
        pen.y = top + h
    }

    private fun pdfPageCount(file: File): Int =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { it.pageCount } }

    /** The first [n] pages of a PDF on this phone as pictures (one at a time, to keep memory low). */
    private suspend fun renderPdfPages(file: File, n: Int, onPage: (Bitmap) -> Unit) {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                for (i in 0 until minOf(n, r.pageCount)) {
                    currentCoroutineContext().ensureActive()
                    val page = r.openPage(i)
                    try {
                        val scale = minOf(2f, 1700f / maxOf(page.width, page.height))
                        val bmp = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        onPage(bmp)
                        bmp.recycle()
                    } finally { page.close() }
                }
            }
        }
    }

    /** Photos two per row, scaled to fit (only photos stored on this phone). */
    private fun drawPhotos(pen: Pen, list: List<Attachment>, x0: Float, width: Float) {
        val files = list.mapNotNull { a -> a.localPath?.let { File(it) }?.takeIf { it.isFile } }
        if (files.isEmpty()) return
        pen.y += 6
        val gap = 8f
        val cellW = (width - gap) / 2
        files.chunked(2).forEach { row ->
            // The layout comes from each file's size (right way up), so the quick first pass places them exactly as the real one.
            val sizes = row.mapNotNull { f -> uprightSize(f)?.let { f to it } }
            if (sizes.isEmpty()) return@forEach
            val rowH = sizes.maxOf { (_, d) -> minOf(cellW * d.second / d.first, 190f) }
            pen.ensure(rowH + 6)
            sizes.forEachIndexed { i, (f, d) ->
                val h = minOf(cellW * d.second / d.first, 190f)
                val w = h * d.first / d.second
                val x = x0 + i * (cellW + gap)
                if (!pen.measure) decodeScaled(f, 900)?.let { bmp ->
                    pen.canvas.drawBitmap(bmp, null, RectF(x, pen.y, x + w, pen.y + h), Paint(Paint.FILTER_BITMAP_FLAG))
                    bmp.recycle()
                }
            }
            pen.y += rowH + 6
        }
    }

    /** An image file's width and height the right way up, without decoding it. */
    private fun uprightSize(file: File): Pair<Float, Float>? = try {
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, b)
        if (b.outWidth <= 0 || b.outHeight <= 0) null
        else if (com.ratchetwrench.app.camera.Photos.orientationOf(file) in 5..8) b.outHeight.toFloat() to b.outWidth.toFloat()
        else b.outWidth.toFloat() to b.outHeight.toFloat()
    } catch (e: Exception) { null }

    // ---- Cover, contents and "About this report" (issue #86): the complete report only; same wording as the computer ----

    private fun span(entries: List<com.ratchetwrench.app.data.Entry>): String {
        val days = entries.mapNotNull { runCatching { LocalDate.parse(it.date.take(10)) }.getOrNull() }
        if (days.isEmpty()) return ""
        val f = DateTimeFormatter.ofPattern("MMM yyyy", java.util.Locale.US)
        val lo = days.min(); val hi = days.max()
        return if (lo.year == hi.year && lo.month == hi.month) lo.format(f) else "${lo.format(f)} - ${hi.format(f)}"
    }

    private val LONG_DAY = DateTimeFormatter.ofPattern("MMMM dd, yyyy", java.util.Locale.US)

    private fun datesText(cfg: ReportConfig) =
        if (cfg.to == null) "all records" else "${cfg.from?.format(LONG_DAY) ?: "the first record"} to ${cfg.to.format(LONG_DAY)}"

    private fun coversLine(cfg: ReportConfig, nPhotos: Int): String {
        val parts = mutableListOf<String>()
        if (cfg.has("specs")) parts += "specifications"
        parts += "service history"
        if (nPhotos > 0) parts += "photos"
        if (cfg.has("metrics")) parts += "costs & metrics"
        if (cfg.docs.isNotEmpty()) parts += "${cfg.docs.size} supporting document${if (cfg.docs.size != 1) "s" else ""}"
        val covers = if (cfg.to == null) "Covers all records." else "Covers ${datesText(cfg)}."
        return "$covers Includes ${if (parts.size > 1) parts.dropLast(1).joinToString(", ") + " and " + parts.last() else parts.first()}."
    }

    private fun cover(context: Context, pen: Pen, v: Vehicle, cfg: ReportConfig, entries: List<com.ratchetwrench.app.data.Entry>,
                      files: List<Attachment>, preparedBy: String, currency: String, unit: String, nPhotos: Int) {
        val c = pen.canvas
        val brand = Paint().apply { color = BRAND }
        c.drawRect(0f, 0f, W.toFloat(), 17f, brand)
        c.drawRoundRect(RectF(M, 62f, M + 50, 112f), 11f, 11f, brand)
        ContextCompat.getDrawable(context, R.drawable.ic_launcher_foreground)?.let { d ->
            d.setBounds((M - 12).toInt(), 50, (M + 62).toInt(), 124); d.draw(c)
        }
        pen.y = 68f; pen.text("Ratchet Wrench", 12f, INK, bold = true, x = M + 62)
        pen.text("Vehicle records report", 9f, MUTED, x = M + 62)
        pen.y = 165f
        pen.text(cfg.title.uppercase(), 11f, BRAND)
        pen.text(v.fullName().ifBlank { v.displayName() }, 28f, INK, bold = true)
        if (v.vin.isNotBlank()) pen.text("VIN  ${v.vin}", 12f, MUTED)
        val name = preparedBy.trim().replace(Regex("\\s+"), " ")
        if (name.isNotEmpty()) { pen.y += 2; pen.text("Prepared by $name", 10.5f, MUTED) }  // left out entirely when no name is set
        var y = pen.y + 22
        // The chosen cover photo, else the vehicle's own photo; "none" = no photo.  Only photos kept on this phone.
        val id = if (cfg.cover == "none") null else (cfg.cover ?: v.photo_attachment_id)
        val file = files.firstOrNull { it.id == id && it.deleted_at == null && it.content_type.startsWith("image/") }
            ?.localPath?.let { File(it) }?.takeIf { it.isFile }
        val bmp = file?.let { decodeScaled(it, 1600) }
        if (bmp != null) {
            val boxW = W - 2 * M; val boxH = H - 230f - y
            val s = minOf(boxW / bmp.width, boxH / bmp.height)
            val w = bmp.width * s; val h = bmp.height * s
            val x = M + (boxW - w) / 2
            c.drawBitmap(bmp, null, RectF(x, y, x + w, y + h), Paint(Paint.FILTER_BITMAP_FLAG))
            bmp.recycle()
            y += h + 22
        } else y += 16
        val known = entries.mapNotNull { it.cost_cents }
        val facts = listOf(
            "Current mileage" to miles(v.current_mileage, unit),
            "Records" to "${entries.size}" + (span(entries).takeIf { it.isNotEmpty() }?.let { ", $it" } ?: ""),
            "Recorded spending" to (if (known.isEmpty()) "No costs recorded" else money(known.sum(), currency)),
            "Report date" to LocalDate.now().format(LONG_DAY),
        )
        val shares = listOf(0.22f, 0.32f, 0.22f, 0.24f)
        var x = M
        facts.forEachIndexed { i, (label, value) ->
            val cw = (W - 2 * M) * shares[i]
            pen.y = y; pen.text(label, 8.5f, MUTED, x = x, width = cw - 4)
            pen.y = y + 16; pen.text(value, 12f, INK, bold = true, x = x, width = cw - 4)
            x += cw
        }
        c.drawRect(M, y + 50, W - M, y + 50.6f, Paint().apply { color = LINE })
        pen.y = y + 58
        pen.text(coversLine(cfg, nPhotos), 8.5f, MUTED)
        pen.y = H - 70f
        pen.text("Kept by the owner in Ratchet Wrench. Please read \"About this report\" at the end for what the records are based on and what they don't show.", 8f, MUTED)
    }

    private fun contents(pen: Pen, toc: List<Sec>, cfg: ReportConfig, entries: List<com.ratchetwrench.app.data.Entry>, nSpecs: Int, nPhotos: Int,
                         sectionLabels: List<Pair<String, String>>) {
        val c = pen.canvas
        pen.y = 56f
        pen.text("Contents", 18f, INK, bold = true)
        c.drawRect(M, pen.y + 3, W - M, pen.y + 5, Paint().apply { color = BRAND })
        pen.y += 22
        val count = Kinds.ORDER.associateWith { k -> entries.count { it.kind == k } }
        val kinds = Kinds.ORDER.filter { count.getValue(it) > 0 }.joinToString(", ") { "${count.getValue(it)} ${Kinds.LABEL.getValue(it).lowercase().removePrefix("ownership ")}" }
        val notes = mapOf(
            "Summary" to "Vehicle, mileage and cost totals",
            "Costs & metrics" to "Spending by type, category and year; cost per mile",
            "Specifications" to "$nSpecs value${if (nSpecs != 1) "s" else ""}, each with where it came from",
            "Service history" to "${entries.size} record${if (entries.size != 1) "s" else ""}" + (if (kinds.isNotEmpty()) ": $kinds" else ""),
            "Supporting documents" to "${cfg.docs.size} document${if (cfg.docs.size != 1) "s" else ""}",
            "About this report" to "What the records are based on and what they don't show",
        )
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10f; color = LINE }
        val num = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11f; color = INK; typeface = Typeface.DEFAULT_BOLD }
        for (sec in toc) {
            if (pen.y > H - 200f) break  // one page; every exhibit is also on the Supporting documents page
            val indent = if (sec.level > 0) 22f else 0f
            val top = pen.y
            val head = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = if (sec.level > 0) 10.5f else 12f; color = INK
                typeface = if (sec.level > 0) Typeface.DEFAULT else Typeface.DEFAULT_BOLD }
            val maxW = W - 2 * M - indent - 60
            val label = android.text.TextUtils.ellipsize(sec.name, head, maxW, android.text.TextUtils.TruncateAt.END).toString()
            c.drawText(label, M + indent, top + 13, head)
            val pageText = sec.page.toString()
            val right = W - M - num.measureText(pageText)
            var dx = M + indent + head.measureText(label) + 6
            while (dx < right - 10) { c.drawText(".", dx, top + 13, dot); dx += 5f }
            c.drawText(pageText, right, top + 13, num)
            pen.y = top + 18
            notes[sec.name]?.let { pen.text(it, 8.5f, MUTED, x = M + indent) }
            pen.y += 8
        }
        // How the report was set up.
        val leftOut = sectionLabels.filter { !cfg.has(it.first) }.map { it.second }
        val photoText = when (cfg.photos) { "none" -> "none"; "selected" -> "$nPhotos chosen"; else -> if (nPhotos > 0) "all ($nPhotos)" else "all" }
        pen.y += 10
        val top = pen.y
        pen.y += 8
        pen.text("Report choices", 9.5f, INK, bold = true, x = M + 10, width = W - 2 * M - 20)
        pen.text("Started from: ${cfg.title}.  Dates: ${datesText(cfg)}.  Photos: $photoText.  Owner's notes: ${if (cfg.notes) "included" else "left out"}.\n" +
            "Left out: ${if (leftOut.isEmpty()) "nothing" else leftOut.joinToString(", ")}.", 8.5f, MUTED, x = M + 10, width = W - 2 * M - 20)
        pen.y += 8
        c.drawRect(M, top, W - M, pen.y, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = LINE; style = Paint.Style.STROKE; strokeWidth = 0.8f })
    }

    private fun about(pen: Pen, cfg: ReportConfig, rules: com.ratchetwrench.app.domain.ReportDocs) {
        pen.newPage()
        pen.section("About this report")
        pen.text("About this report", 18f, INK, bold = true)
        pen.canvas.drawRect(M, pen.y + 3, W - M, pen.y + 5, Paint().apply { color = BRAND })
        pen.y += 22
        val paras = listOf(
            "Where the records come from" to "The records were entered by the owner in Ratchet Wrench, or imported from a Carfax report (marked \"Imported from Carfax\"). Ratchet Wrench has not inspected the vehicle and does not check that the work was done as described.",
            "Specifications" to "Each value says where it came from: the VIN (decoded by the U.S. NHTSA), the door sticker, the owner's manual, or the owner. Values from the VIN describe the model as built, not this vehicle's current state.",
            "Costs" to "Amounts are as entered. A record with no cost says \"cost not recorded\" and is not counted as $0.00. Parts listed on a record are part of its total and are not added again.",
            "Calculated figures" to "Cost per mile and average cost per year are worked out from the records in this report only. Each figure shows how it was calculated; it is left out when there are too few records to give a fair number.",
            "What this report doesn't show" to "Work that was never recorded, accidents or damage not entered by the owner, open recalls after the report date, and anything outside the dates chosen for this report (${datesText(cfg)}).",
            "Supporting documents" to "Attached pages are copies of the owner's files; at most ${rules.pages_per_document} pages per document and ${rules.pages_total} in all. Links and form fields in attached files are removed.",
        )
        for ((head, body) in paras) {
            if (head == "Supporting documents" && cfg.docs.isEmpty()) continue
            pen.text(head, 10.5f, INK, bold = true); pen.y += 2
            pen.text(body, 9.5f, Color.rgb(55, 65, 81)); pen.y += 9
        }
        pen.canvas.drawRect(M, pen.y, W - M, pen.y + 0.6f, Paint().apply { color = LINE })
        pen.y += 8
        pen.text("Generated by Ratchet Wrench on ${LocalDate.now().format(LONG_DAY)}. This report is information from the owner's records, not a warranty, inspection or appraisal.", 8.5f, MUTED)
    }

    /** Decode an image file at a reduced size (keeps memory low). */
    private fun decodeScaled(file: File, maxSide: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
        com.ratchetwrench.app.camera.Photos.decodeUpright(file, sample) // right way up
    } catch (e: Exception) { null }
}
