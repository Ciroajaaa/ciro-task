package com.ciro.alarm.ui

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.drawable.Drawable
import android.graphics.Typeface
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.ReplacementSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.MotionEvent
import android.view.animation.LinearInterpolator
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.RecyclerView
import com.ciro.alarm.data.RepeatUnit
import com.ciro.alarm.data.TaskItem
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

sealed class TaskRow {
    // key = kunci stabil untuk prefs collapse (collapse_task_<key>);
    // title = judul yang ditampilkan. Default key = title biar pemanggil
    // lama (header kosong) tidak berubah perilaku.
    data class Header(
        val title: String, val count: Int, val collapsed: Boolean = false,
        val key: String = title
    ) : TaskRow()
    // isPreview = pratinjau kejadian berikutnya dari task berulang
    // (ala TickTick), bukan task tersimpan: hanya untuk dilihat/diedit,
    // aksi yang mengubah data dimatikan di bindTask/attachSwipe.
    data class Task(val item: TaskItem, val isPreview: Boolean = false) : TaskRow()
}

class DashedLineView(ctx: android.content.Context, private val vertical: Boolean = false) : View(ctx) {
    private val d = ctx.resources.displayMetrics.density
    private val p = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = d
        pathEffect = DashPathEffect(floatArrayOf(3f * d, 3f * d), 0f)
    }
    var lineColor: Int = 0
        set(v) { field = v; p.color = v; invalidate() }

    override fun onDraw(c: Canvas) {
        if (vertical) c.drawLine(width / 2f, 0f, width / 2f, height.toFloat(), p)
        else c.drawLine(0f, height / 2f, width.toFloat(), height / 2f, p)
    }
}

/**
 * #tag di dalam kotak garis putus-putus amber seperti mockup, bukan cuma
 * tulisan. ReplacementSpan menggambar sendiri teks + kotaknya di dalam
 * baris meta (baris 2: #tag + pin).
 */
class DashedTagSpan(
    ctx: android.content.Context,
    private val textColor: Int,
    private val borderColor: Int
) : ReplacementSpan() {
    private val density = ctx.resources.displayMetrics.density
    private val padX = 5f * density
    private val padY = 2f * density
    private val boldMono = TerminalTheme.monoBold(ctx)

    private fun textPaint(base: Paint): Paint = Paint(base).apply {
        typeface = boldMono
        color = textColor
    }

    override fun getSize(
        paint: Paint, text: CharSequence?, start: Int, end: Int,
        fm: Paint.FontMetricsInt?
    ): Int {
        val p = textPaint(paint)
        if (fm != null) {
            val m = p.fontMetricsInt
            fm.ascent = m.ascent - padY.toInt()
            fm.descent = m.descent + padY.toInt()
            fm.top = fm.ascent
            fm.bottom = fm.descent
        }
        val w = if (text == null) 0f else p.measureText(text, start, end)
        return kotlin.math.ceil(w + padX * 2).toInt()
    }

    override fun draw(
        canvas: Canvas, text: CharSequence?, start: Int, end: Int,
        x: Float, top: Int, y: Int, bottom: Int, paint: Paint
    ) {
        if (text == null) return
        val p = textPaint(paint)
        val textW = p.measureText(text, start, end)
        val rect = android.graphics.RectF(
            x,
            y + p.fontMetrics.ascent - padY,
            x + textW + padX * 2,
            y + p.fontMetrics.descent + padY
        )
        // Isi amber sangat tipis seperti mockup, lalu garis putus-putus.
        canvas.drawRect(rect, Paint().apply {
            style = Paint.Style.FILL
            color = ColorUtils.setAlphaComponent(borderColor, 18)
        })
        canvas.drawRect(rect, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = density
            color = borderColor
            pathEffect = DashPathEffect(floatArrayOf(4f * density, 3f * density), 0f)
        })
        canvas.drawText(text, start, end, x + padX, y.toFloat(), p)
    }
}

/**
 * Border nyala berputar untuk kartu task terdekat (eksperimen mockup):
 * segmen hijau-amber (SweepGradient) mengelilingi kartu sambil glow.
 * Sudut digerakkan animator di adapter; drawable ini hanya menggambar.
 */
class RotatingBorderDrawable(
    private val fill: Int,
    private val accent: Int,
    private val amber: Int,
    private val baseBorder: Int,
    private val density: Float
) : Drawable() {
    var angle: Float = 0f
        set(v) { field = v; invalidateSelf() }
    private val fillPaint = Paint().apply { style = Paint.Style.FILL; color = fill }
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = density; color = baseBorder
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private var gradient: SweepGradient? = null
    private val matrix = Matrix()

    override fun onBoundsChange(bounds: Rect) {
        gradient = SweepGradient(
            bounds.exactCenterX(), bounds.exactCenterY(),
            intArrayOf(
                ColorUtils.setAlphaComponent(accent, 0),
                accent, amber,
                ColorUtils.setAlphaComponent(amber, 0),
                ColorUtils.setAlphaComponent(accent, 0)
            ),
            floatArrayOf(0f, 0.18f, 0.32f, 0.5f, 1f)
        )
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val r = 2f * density
        val rect = RectF(b.left + density, b.top + density, b.right - density, b.bottom - density)
        canvas.drawRoundRect(rect, r, r, fillPaint)
        canvas.drawRoundRect(rect, r, r, basePaint)
        val g = gradient ?: return
        matrix.setRotate(angle, b.exactCenterX(), b.exactCenterY())
        g.setLocalMatrix(matrix)
        // Glow lebar redup di bawah garis terang 2dp.
        glowPaint.shader = g
        glowPaint.strokeWidth = 5f * density
        glowPaint.alpha = 70
        canvas.drawRoundRect(rect, r, r, glowPaint)
        linePaint.shader = g
        linePaint.strokeWidth = 2f * density
        linePaint.alpha = 255
        canvas.drawRoundRect(rect, r, r, linePaint)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}

/**
 * Kartu task gaya mockup terminal + aksi geser:
 * - geser kanan penuh (>55% lebar) = auto selesai
 * - geser kiri penuh = hapus (undo di Snackbar pemanggil)
 * - geser separuh = berhenti terbuka, muncul tombol sesuai slot Profil
 *   (kanan 2 slot, kiri 3 slot; default kanan selesai+tanggal,
 *    kiri wontdo+pin+hapus; slot kosong disembunyikan)
 * - tap kartu = edit, tap [ ] = selesai, tap subtask = toggle subtask
 * - tahan lama kartu = border aksen hijau selama jari menempel (mockup),
 *   lepas/geser/scroll = border kembali biasa; lepas setelah tahan-lama
 *   tidak membuka edit
 */
class TaskAdapter(
    private var rows: List<TaskRow>,
    private var palette: TerminalPalette,
    private val categoryName: (String) -> String,
    private val onToggleDone: (TaskItem) -> Unit,
    private val onToggleSubtask: (TaskItem, String) -> Unit,
    private val onEditClick: (TaskItem) -> Unit,
    private val onSwipeComplete: (TaskItem) -> Unit,
    private val onSwipeDelete: (TaskItem) -> Unit,
    private val onPin: (TaskItem) -> Unit,
    private val onWontDo: (TaskItem) -> Unit,
    private val onHeaderClick: (String) -> Unit = {},
    // Jam task terdekat tiba selagi daftar terbuka: pemanggil me-refresh
    // baris supaya border pindah ke task mendatang berikutnya dan tanda
    // terlewat muncul, bukan tulisan "sebentar lagi" selamanya.
    private val onNearestExpired: () -> Unit = {}
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    // Chip kategori yang sedang dibuka jadi nama penuh (PRI -> PRIBADI),
    // per task; klik lagi kembali ke singkatan 3 huruf pertama nama.
    private val expandedCatTaskIds = mutableSetOf<String>()

    fun update(newRows: List<TaskRow>, newPalette: TerminalPalette) {
        rows = newRows
        palette = newPalette
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int = if (rows[position] is TaskRow.Header) 0 else 1
    override fun getItemCount(): Int = rows.size

    /** Matikan border tahan-lama dan batalkan timer-nya, kembali ke border biasa. */
    private fun clearLongPressHighlight(h: TaskVH) {
        h.longPressRunnable?.let { h.card.removeCallbacks(it) }
        h.longPressRunnable = null
        if (h.longPressHighlighted) {
            h.longPressHighlighted = false
            val rb = h.rotatingBorder
            if (h.isNearest && rb != null) h.card.background = rb
            else TerminalTheme.applySharpBorder(
                h.card, palette.surface, palette.border, dp(h.card.context, 1)
            )
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        if (holder is TaskVH) {
            clearLongPressHighlight(holder)
            stopNearestAnimation(holder)
            holder.boundTaskId = null
        }
        super.onViewRecycled(holder)
    }

    override fun onViewDetachedFromWindow(holder: RecyclerView.ViewHolder) {
        if (holder is TaskVH) holder.nearestAnimator?.pause()
        super.onViewDetachedFromWindow(holder)
    }

    override fun onViewAttachedToWindow(holder: RecyclerView.ViewHolder) {
        super.onViewAttachedToWindow(holder)
        if (holder is TaskVH && holder.isNearest) holder.nearestAnimator?.resume()
    }

    /** Hentikan animasi terdekat dan kembalikan isi kartu terlihat penuh. */
    private fun stopNearestAnimation(h: TaskVH) {
        h.nearestAnimator?.cancel()
        h.nearestAnimator = null
        h.rotatingBorder = null
        h.isNearest = false
        h.countdownTv.alpha = 0f
        h.countdownTv.visibility = View.GONE
        listOf(h.checkTv, h.catTv, h.main, h.side).forEach { it.alpha = 1f }
        setContentClickable(h, true)
    }

    /** Anak kartu yang bisa diklik ([ ], chip kategori, edit, subtask).
     *  Saat isi kartu memudar jadi tulisan hitung mundur, klik mereka
     *  dimatikan: yang tidak terlihat tidak boleh bisa kepencet
     *  (mis. [ ] tak terlihat malah menyelesaikan task). Sentuhan
     *  tembus ke kartu, jadi tap tetap membuka edit seperti biasa. */
    private fun setContentClickable(h: TaskVH, clickable: Boolean) {
        h.checkTv.isClickable = clickable
        h.catTv.isClickable = clickable
        h.editTv.isClickable = clickable
        for (i in 0 until h.subsBox.childCount) h.subsBox.getChildAt(i).isClickable = clickable
    }

    private fun dueMillis(item: TaskItem): Long? {
        if (item.isDone || item.wontDo || item.dateMillis <= 0 || item.timeHour < 0) return null
        return java.util.Calendar.getInstance().apply {
            timeInMillis = item.dateMillis
            set(java.util.Calendar.HOUR_OF_DAY, item.timeHour)
            set(java.util.Calendar.MINUTE, item.timeMinute.coerceAtLeast(0))
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    /** Posisi baris task belum selesai berikutnya yang paling dekat (satu saja,
     *  walau task pinned tampil dobel di Ditandai + seksi tanggal). */
    private fun nearestPosition(): Int {
        val now = System.currentTimeMillis()
        var bestPos = -1
        var bestDue = Long.MAX_VALUE
        rows.forEachIndexed { i, row ->
            if (row is TaskRow.Task && !row.isPreview) {
                val due = dueMillis(row.item)
                if (due != null && due > now && due < bestDue) {
                    bestDue = due; bestPos = i
                }
            }
        }
        return bestPos
    }

    private fun countdownLabel(due: Long): String {
        if (due <= System.currentTimeMillis()) return "terlewat"
        val mins = ((due - System.currentTimeMillis()) / 60_000L).toInt()
        return when {
            mins < 1 -> "sebentar lagi"
            mins < 60 -> "$mins menit lagi"
            mins < 60 * 24 -> {
                val jam = mins / 60; val sisa = mins % 60
                if (sisa == 0) "$jam jam lagi" else "$jam jam $sisa menit lagi"
            }
            else -> {
                val hari = mins / (60 * 24); val jam = (mins % (60 * 24)) / 60
                if (jam == 0) "$hari hari lagi" else "$hari hari $jam jam lagi"
            }
        }
    }

    /**
     * Border berputar + isi kartu bergantian memudar jadi tulisan gede
     * hitung mundur lalu kembali, terus-menerus. Siklus 6 detik:
     * isi 2,6 dtk -> memudar 0,4 -> hitung mundur 2,6 -> memudar 0,4.
     * Overlay tidak clickable dan isi hanya alpha-nya yang berubah,
     * jadi tinggi kartu tetap dan klik/geser tidak terganggu.
     */
    private fun startNearestAnimation(h: TaskVH, item: TaskItem) {
        val due = dueMillis(item) ?: return
        val ctx = h.frame.context
        h.isNearest = true
        val border = RotatingBorderDrawable(
            palette.surface, palette.accent, palette.amber, palette.border,
            ctx.resources.displayMetrics.density
        )
        h.rotatingBorder = border
        h.card.background = border
        h.countdownTv.visibility = View.VISIBLE
        h.countdownTv.alpha = 0f
        TerminalTheme.styleText(h.countdownTv, palette.accent, 20f, true)
        var lastLabel = ""
        var contentClickable = true
        var expiryReported = false
        val content = listOf(h.checkTv, h.catTv, h.main, h.side)
        h.nearestAnimator = ValueAnimator.ofFloat(0f, 6000f).apply {
            duration = 6000L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                if (h.boundTaskId != item.id) return@addUpdateListener
                val t = anim.animatedValue as Float
                border.angle = (t / 2400f * 360f) % 360f
                val label = countdownLabel(due)
                if (label != lastLabel) { lastLabel = label; h.countdownTv.text = label }
                val countdownAlpha = when {
                    t < 2600f -> 0f
                    t < 3000f -> (t - 2600f) / 400f
                    t < 5600f -> 1f
                    else -> 1f - (t - 5600f) / 400f
                }
                h.countdownTv.alpha = countdownAlpha
                // Ikuti kartu saat digeser biar tulisan tidak melayang di tempat.
                h.countdownTv.translationX = h.card.translationX
                content.forEach { it.alpha = 1f - countdownAlpha }
                // Isi yang sudah hampir hilang tidak boleh bisa diklik.
                val clickable = countdownAlpha < 0.5f
                if (clickable != contentClickable) {
                    contentClickable = clickable
                    setContentClickable(h, clickable)
                }
                // Jamnya tiba selagi daftar terbuka: minta refresh sekali
                // (di-post biar tidak rebind di tengah callback animator)
                // supaya border pindah ke task berikutnya.
                if (!expiryReported && due <= System.currentTimeMillis()) {
                    expiryReported = true
                    h.card.post { if (h.boundTaskId == item.id) onNearestExpired() }
                }
            }
            start()
        }
    }

    class HeaderVH(
        val root: LinearLayout, val label: TextView, val count: TextView, val line: DashedLineView
    ) : RecyclerView.ViewHolder(root)

    class TaskVH(
        val frame: FrameLayout,
        val card: LinearLayout,
        val leftActions: LinearLayout,
        val rightActions: LinearLayout,
        val checkTv: TextView,
        val catTv: TextView,
        val titleTv: TextView,
        val prioTv: TextView,
        val recurTv: TextView,
        val editTv: TextView,
        val metaTv: TextView,
        val meta2Tv: TextView,
        val repeatTv: TextView,
        val reminderTv: TextView,
        val noteTv: TextView,
        val subsWrap: LinearLayout,
        val subsLine: DashedLineView,
        val subsBox: LinearLayout,
        val main: LinearLayout,
        val side: LinearLayout,
        val countdownTv: TextView
    ) : RecyclerView.ViewHolder(frame) {
        // Untuk border hijau tahan-lama: callback tertunda harus bisa
        // dibatalkan saat jari lepas / ViewHolder dipakai ulang, dan tidak
        // boleh menyalakan border untuk task lain setelah rebind.
        var boundTaskId: String? = null
        var longPressRunnable: Runnable? = null
        var longPressHighlighted: Boolean = false
        // Animasi task terdekat: animator + drawable border berputar.
        var nearestAnimator: ValueAnimator? = null
        var rotatingBorder: RotatingBorderDrawable? = null
        var isNearest: Boolean = false
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val ctx = parent.context
        if (viewType == 0) {
            val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
            val label = TextView(ctx)
            val count = TextView(ctx)
            val line = DashedLineView(ctx)
            val head = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap)
                    .apply { setMargins(dp(ctx, 1), dp(ctx, 12), dp(ctx, 1), dp(ctx, 6)) }
                addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.BOTTOM
                    setPadding(0, 0, 0, dp(ctx, 4))
                    addView(label, LinearLayout.LayoutParams(0, wrap, 1f))
                    addView(count)
                })
                addView(line, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 1)))
            }
            return HeaderVH(head, label, count, line)
        }
        fun actionBtn(label: String): TextView = TextView(ctx).apply {
            text = label
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(ctx, 62), ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val leftActions = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.INVISIBLE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START
            )
            addView(actionBtn("[x]\nSELESAI"))
            addView(actionBtn("[ ]\nTANGGAL"))
        }
        val rightActions = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.INVISIBLE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END
            )
            addView(actionBtn("[SKIP]"))
            addView(actionBtn("📌\nPin"))
            addView(actionBtn("[DEL]"))
        }

        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val checkTv = TextView(ctx).apply {
            letterSpacing = 0.02f
            setPadding(0, dp(ctx, 1), 0, 0)
            layoutParams = LinearLayout.LayoutParams(wrap, wrap).apply { marginEnd = dp(ctx, 8) }
        }
        val catTv = TextView(ctx).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.04f
            minWidth = dp(ctx, 36); minHeight = dp(ctx, 22)
            setPadding(dp(ctx, 5), 0, dp(ctx, 5), 0)
            layoutParams = LinearLayout.LayoutParams(wrap, wrap).apply { marginEnd = dp(ctx, 8) }
        }
        val titleTv = TextView(ctx)
        val metaTv = TextView(ctx).apply { setPadding(0, dp(ctx, 2), 0, 0) }
        val meta2Tv = TextView(ctx).apply { setPadding(0, dp(ctx, 2), 0, 0) }
        val repeatTv = TextView(ctx).apply { setPadding(0, dp(ctx, 2), 0, 0) }
        val reminderTv = TextView(ctx).apply { setPadding(0, dp(ctx, 2), 0, 0) }
        val noteTv = TextView(ctx).apply { setPadding(0, dp(ctx, 3), 0, 0) }
        val subsLine = DashedLineView(ctx, vertical = true)
        val subsBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 8), 0, 0, 0)
        }
        val subsWrap = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(ctx, 2), dp(ctx, 5), 0, 0)
            addView(subsLine, LinearLayout.LayoutParams(dp(ctx, 1), ViewGroup.LayoutParams.MATCH_PARENT))
            addView(subsBox, LinearLayout.LayoutParams(0, wrap, 1f))
        }
        val main = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, wrap, 1f)
            addView(titleTv); addView(metaTv); addView(meta2Tv)
            addView(repeatTv); addView(reminderTv); addView(noteTv); addView(subsWrap)
        }
        val prioTv = TextView(ctx)
        val recurTv = TextView(ctx).apply { setPadding(0, dp(ctx, 4), 0, 0) }
        val editTv = TextView(ctx).apply { setPadding(0, dp(ctx, 4), 0, 0) }
        val side = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(wrap, wrap).apply { marginStart = dp(ctx, 8) }
            addView(prioTv); addView(recurTv); addView(editTv)
        }
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(ctx, 8), dp(ctx, 7), dp(ctx, 8), dp(ctx, 7))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap)
            addView(checkTv); addView(catTv); addView(main); addView(side)
        }
        // Tulisan gede hitung mundur task terdekat: overlay di atas kartu,
        // tidak clickable (sentuhan tembus ke kartu), awalnya sembunyi.
        val countdownTv = TextView(ctx).apply {
            gravity = Gravity.CENTER
            isClickable = false
            isFocusable = false
            alpha = 0f
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val frame = FrameLayout(ctx).apply {
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, wrap)
                .apply { setMargins(0, 0, 0, dp(ctx, 5)) }
            addView(leftActions); addView(rightActions); addView(card); addView(countdownTv)
        }
        return TaskVH(
            frame, card, leftActions, rightActions, checkTv, catTv, titleTv,
            prioTv, recurTv, editTv, metaTv, meta2Tv, repeatTv, reminderTv,
            noteTv, subsWrap, subsLine, subsBox, main, side, countdownTv
        )
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is TaskRow.Header -> {
                val h = holder as HeaderVH
                // Header seksi bisa ditekan: ">" terbuka, "»" terlipat (mockup).
                val collapsible = row.count > 0
                val s = SpannableString("${if (row.collapsed) "»" else ">"} ${row.title}")
                s.setSpan(ForegroundColorSpan(palette.amber), 0, 1, 0)
                h.label.text = s
                h.label.letterSpacing = 0.05f
                TerminalTheme.styleText(
                    h.label,
                    if (row.collapsed) palette.fgMuted else palette.accent, 12.5f, true
                )
                h.count.text = if (row.count > 0) "[${row.count}]" else ""
                TerminalTheme.styleText(h.count, palette.fgMuted, 11.8f, true)
                h.line.lineColor = palette.border
                h.root.isClickable = collapsible
                h.root.isFocusable = collapsible
                h.root.contentDescription = if (collapsible)
                    "${row.title}, ${if (row.collapsed) "terlipat, tekan untuk buka daftar" else "tekan untuk lipat daftar"}"
                else null
                h.root.setOnClickListener(if (collapsible) View.OnClickListener { onHeaderClick(row.key) } else null)
            }
            is TaskRow.Task -> bindTask(
                holder as TaskVH, row.item, position == nearestPosition(), row.isPreview
            )
        }
    }

    private fun bindTask(
        h: TaskVH, item: TaskItem, isNearest: Boolean = false, isPreview: Boolean = false
    ) {
        val ctx = h.frame.context
        clearLongPressHighlight(h)
        stopNearestAnimation(h)
        h.boundTaskId = item.id
        h.card.translationX = 0f
        h.leftActions.visibility = View.INVISIBLE
        h.rightActions.visibility = View.INVISIBLE
        TerminalTheme.applySharpBorder(h.card, palette.surface, palette.border, dp(ctx, 1))

        h.checkTv.text = if (item.isDone) "[x]" else "[ ]"
        TerminalTheme.styleText(h.checkTv, if (item.isDone) palette.amber else palette.accent, 13f, true)
        // Preview kejadian berikutnya tidak boleh dicentang: item-nya
        // salinan bertanggal masa depan, mencentangnya akan menimpa
        // task asli. Tap kartu/edit tetap membuka task asli.
        h.checkTv.alpha = if (isPreview) 0.45f else 1f
        h.checkTv.isClickable = !isPreview
        h.checkTv.setOnClickListener(if (isPreview) null else View.OnClickListener { onToggleDone(item) })

        // Chip = 3 huruf pertama nama kategori (pribadi -> PRI, bukan kode
        // internal DEF). Klik chip memanjang jadi nama penuh PRIBADI di
        // tempat, klik lagi kembali PRI. Nama kategori tidak lagi ditulis
        // di samping tanggal.
        val catName = categoryName(item.categoryCode)
        val catShort = catName.filter { it.isLetterOrDigit() }.take(3).uppercase()
            .ifBlank { item.categoryCode }
        val catFull = catName.uppercase()
        fun renderCatChip() {
            h.catTv.text = if (item.id in expandedCatTaskIds) catFull else catShort
            h.catTv.contentDescription =
                if (item.id in expandedCatTaskIds) "Kategori $catName, tekan untuk singkat"
                else "Kategori $catShort, tekan untuk lihat nama penuh"
        }
        renderCatChip()
        h.catTv.isClickable = true
        h.catTv.setOnClickListener {
            if (item.id in expandedCatTaskIds) expandedCatTaskIds.remove(item.id)
            else expandedCatTaskIds.add(item.id)
            renderCatChip()
        }
        TerminalTheme.styleText(h.catTv, palette.accent, 9.9f, true)
        TerminalTheme.applySharpBorder(h.catTv, palette.surfaceAlt, palette.border, dp(ctx, 1))

        h.titleTv.text = item.title
        TerminalTheme.styleText(h.titleTv, palette.fg, 12.8f, true)
        val faded = item.isDone || item.wontDo
        h.titleTv.alpha = if (faded) 0.5f else 1f
        h.titleTv.paintFlags = if (faded)
            h.titleTv.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        else h.titleTv.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()

        h.prioTv.visibility = if (item.priority > 0) View.VISIBLE else View.GONE
        h.prioTv.text = if (item.priority == 1) "!≪" else "!≫"
        TerminalTheme.styleText(h.prioTv, if (item.priority >= 3) palette.danger else palette.fgMuted, 11.5f, true)
        h.recurTv.visibility = if (item.repeatUnit != RepeatUnit.NONE) View.VISIBLE else View.GONE
        h.recurTv.text = "↻ loop"
        TerminalTheme.styleText(h.recurTv, palette.fgMuted, 10.5f, false)
        h.editTv.text = "edit ›"
        TerminalTheme.styleText(h.editTv, palette.amber, 9.6f, true)
        h.editTv.setOnClickListener { onEditClick(item) }

        // dateMillis <= 0 = tanpa tanggal (sentinel), jangan format epoch.
        val dateStr = if (item.dateMillis > 0)
            SimpleDateFormat("dd MMM", Locale("id", "ID")).format(Date(item.dateMillis))
        else "tanpa tanggal"
        val timeStr = if (item.dateMillis > 0 && item.timeHour >= 0)
            String.format(Locale.getDefault(), " %02d:%02d", item.timeHour, item.timeMinute) else ""
        // Terlewat: belum selesai dan jatuh temponya sudah lewat.
        // Berjam = tanggal+jam itu sudah lewat dari sekarang; tanpa jam =
        // harinya sudah sebelum hari ini. Task selesai/SKIP tidak ditandai.
        val overdue = if (item.isDone || item.wontDo || item.dateMillis <= 0) false else {
            val due = java.util.Calendar.getInstance().apply {
                timeInMillis = item.dateMillis
                if (item.timeHour >= 0) {
                    // Berjam: lewat begitu jamnya terlewati.
                    set(java.util.Calendar.HOUR_OF_DAY, item.timeHour)
                    set(java.util.Calendar.MINUTE, item.timeMinute)
                    set(java.util.Calendar.SECOND, 0)
                    set(java.util.Calendar.MILLISECOND, 0)
                } else {
                    // Tanpa jam: jatuh tempo habis di akhir hari itu.
                    set(java.util.Calendar.HOUR_OF_DAY, 23)
                    set(java.util.Calendar.MINUTE, 59)
                    set(java.util.Calendar.SECOND, 59)
                    set(java.util.Calendar.MILLISECOND, 999)
                }
            }
            due.timeInMillis < System.currentTimeMillis()
        }
        // Urutan kartu: 1 tanggal/jam (tanpa nama kategori — kategori
        // cukup chip PRI/PRIBADI); 2 #tag + pin; 3 ulangi; 4 pengingat;
        // 5 catatan; 6 subtask. Baris kosong disembunyikan (GONE).
        h.metaTv.text = if (overdue) {
            // Tanggal/jam merah + "terlewat" di samping jamnya.
            SpannableStringBuilder(dateStr + timeStr + " Terlewat").apply {
                setSpan(
                    ForegroundColorSpan(palette.danger),
                    0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
                setSpan(
                    StyleSpan(Typeface.BOLD),
                    0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
                )
            }
        } else dateStr + timeStr
        TerminalTheme.styleText(h.metaTv, palette.fgMuted, 10.5f, false)
        val sb2 = SpannableStringBuilder()
        fun addTag(text: String, color: Int) {
            if (sb2.isNotEmpty()) sb2.append("  ")
            val start = sb2.length
            sb2.append(text.replace(' ', '\u00A0'))
            sb2.setSpan(ForegroundColorSpan(color), start, sb2.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb2.setSpan(StyleSpan(Typeface.BOLD), start, sb2.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        val snoozed = !item.isDone && item.snoozeUntilMillis > System.currentTimeMillis()
        // #tag tampil di kotak dashed amber seperti mockup, bukan tulisan saja.
        item.tags.forEach { tag ->
            if (sb2.isNotEmpty()) sb2.append("  ")
            val start = sb2.length
            sb2.append("#$tag".replace(' ', '\u00A0'))
            sb2.setSpan(
                DashedTagSpan(ctx, palette.amber, palette.amber),
                start, sb2.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        if (item.pinned) addTag("📌", palette.amber)
        if (isPreview) addTag("[berikutnya]", palette.amber)
        if (item.wontDo) addTag("[SKIP · tidak dilakukan]", palette.accent)
        h.meta2Tv.text = sb2
        h.meta2Tv.visibility = if (sb2.isEmpty()) View.GONE else View.VISIBLE
        TerminalTheme.styleText(h.meta2Tv, palette.fgMuted, 10.5f, false)

        // Baris 3: jenis ulangi saja.
        if (item.repeatUnit != RepeatUnit.NONE) {
            h.repeatTv.text = "↻ ${repeatLabel(item)}"
            h.repeatTv.visibility = View.VISIBLE
            TerminalTheme.styleText(h.repeatTv, palette.accent, 10.5f, true)
        } else h.repeatTv.visibility = View.GONE

        // Baris 4: jenis pengingat saja.
        if (snoozed || item.constantReminder || item.reminderEnabled) {
            h.reminderTv.text = when {
                snoozed -> "⏰ tunda hingga " +
                    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(item.snoozeUntilMillis))
                item.constantReminder -> "[CONST]"
                item.reminderMinutes > 0 -> "⏰ ${item.reminderMinutes}m"
                else -> "⏰ tepat waktu"
            }
            h.reminderTv.visibility = View.VISIBLE
            TerminalTheme.styleText(h.reminderTv, palette.amber, 10.5f, true)
        } else h.reminderTv.visibility = View.GONE

        if (item.notes.isNotBlank()) {
            val s = SpannableString("// ${item.notes}")
            s.setSpan(ForegroundColorSpan(palette.amber), 0, 2, 0)
            s.setSpan(StyleSpan(Typeface.BOLD), 0, 2, 0)
            h.noteTv.text = s
            h.noteTv.visibility = View.VISIBLE
            TerminalTheme.styleText(h.noteTv, palette.fgMuted, 11.2f, false)
        } else h.noteTv.visibility = View.GONE

        h.subsBox.removeAllViews()
        h.subsLine.lineColor = palette.border
        item.subtasks.forEachIndexed { i, st ->
            val tv = TextView(ctx).apply {
                val s = SpannableString("└─ ${if (st.isDone) "[x]" else "[ ]"} ${st.title}")
                s.setSpan(ForegroundColorSpan(palette.amber), 0, 2, 0)
                s.setSpan(StyleSpan(Typeface.BOLD), 0, 2, 0)
                s.setSpan(ForegroundColorSpan(if (st.isDone) palette.amber else palette.accent), 3, 6, 0)
                s.setSpan(StyleSpan(Typeface.BOLD), 3, 6, 0)
                if (st.isDone) {
                    s.setSpan(ForegroundColorSpan(ColorUtils.setAlphaComponent(palette.fg, 128)), 7, s.length, 0)
                    s.setSpan(StrikethroughSpan(), 7, s.length, 0)
                }
                text = s
                setPadding(0, if (i == 0) 0 else dp(ctx, 3), 0, 0)
                isClickable = !isPreview
                setOnClickListener(
                    if (isPreview) null
                    else View.OnClickListener { onToggleSubtask(item, st.id) }
                )
            }
            TerminalTheme.styleText(tv, palette.fg, 11.5f, false)
            h.subsBox.addView(tv)
        }
        h.subsWrap.visibility = if (item.subtasks.isEmpty()) View.GONE else View.VISIBLE

        // Tombol aksi separuh-geser mengikuti slot di Profil (aksi --geser),
        // tersimpan di prefs ciro_task_settings sebagai swipe_right_0..1 dan
        // swipe_left_0..2. Slot "none" disembunyikan. Label/warna persis mockup
        // (.sw-act-* dan SWIPE_ACT). Geser penuh tetap selesai/hapus.
        val swipePrefs = ctx.getSharedPreferences("ciro_task_settings", android.content.Context.MODE_PRIVATE)
        fun swipeSlot(side: String, index: Int, default: String): String =
            swipePrefs.getString("swipe_${side}_$index", default) ?: default
        fun runSwipeAction(action: String) {
            closeCard(h)
            when (action) {
                "selesai" -> onSwipeComplete(item)
                "tanggal" -> onEditClick(item)
                "pin" -> onPin(item)
                "wontdo" -> onWontDo(item)
                "hapus" -> onSwipeDelete(item)
            }
        }
        fun configureSwipeActions(container: LinearLayout, actions: List<String>) {
            for (i in 0 until container.childCount) {
                val tv = container.getChildAt(i) as TextView
                val action = actions.getOrNull(i) ?: "none"
                if (action == "none") {
                    tv.visibility = View.GONE
                    tv.setOnClickListener(null)
                    continue
                }
                tv.visibility = View.VISIBLE
                val (label, bg, fg) = when (action) {
                    "selesai" -> Triple("[x]\nSelesai", 0xFF22C55E.toInt(), 0xFF04150A.toInt())
                    "tanggal" -> Triple("[TGL]\nTanggal", 0xFFFFB000.toInt(), 0xFF191200.toInt())
                    "pin" -> Triple("📌\nPin", 0xFFFF8C42.toInt(), 0xFF1F0E00.toInt())
                    "wontdo" -> Triple("[SKIP]\nTidak Akan Dilakukan", 0xFF3F4A3F.toInt(), 0xFFE6F2E6.toInt())
                    else -> Triple("[DEL]\nHapus", 0xFFE5484D.toInt(), 0xFFFFFFFF.toInt())
                }
                tv.text = label
                TerminalTheme.styleText(tv, fg, 9f, true)
                TerminalTheme.applySharpBorder(tv, bg, palette.border, dp(ctx, 1))
                tv.setOnClickListener { runSwipeAction(action) }
                tv.setOnLongClickListener(null)
            }
        }
        configureSwipeActions(
            h.leftActions,
            if (isPreview) listOf("none", "none")
            else listOf(swipeSlot("right", 0, "selesai"), swipeSlot("right", 1, "tanggal"))
        )
        configureSwipeActions(
            h.rightActions,
            if (isPreview) listOf("none", "none", "none")
            else listOf(
                swipeSlot("left", 0, "wontdo"),
                swipeSlot("left", 1, "pin"),
                swipeSlot("left", 2, "hapus")
            )
        )

        attachSwipe(h, item, isPreview)
        if (isNearest) startNearestAnimation(h, item)
    }

    private fun repeatLabel(item: TaskItem): String {
        val unit = when (item.repeatUnit) {
            RepeatUnit.DAY -> "hari"; RepeatUnit.WEEK -> "minggu"
            RepeatUnit.MONTH -> "bulan"; RepeatUnit.YEAR -> "tahun"; RepeatUnit.NONE -> ""
        }
        val days = item.repeatDays.sorted().joinToString(",") { dayName(it) }
        return "tiap ${item.repeatInterval} $unit" + if (days.isNotEmpty()) " · $days" else ""
    }

    private fun dayName(calDay: Int): String = when (calDay) {
        java.util.Calendar.MONDAY -> "Sen"; java.util.Calendar.TUESDAY -> "Sel"
        java.util.Calendar.WEDNESDAY -> "Rab"; java.util.Calendar.THURSDAY -> "Kam"
        java.util.Calendar.FRIDAY -> "Jum"; java.util.Calendar.SATURDAY -> "Sab"
        else -> "Min"
    }

    private fun closeCard(h: TaskVH) {
        h.card.animate().translationX(0f).setDuration(160).start()
        h.leftActions.visibility = View.INVISIBLE
        h.rightActions.visibility = View.INVISIBLE
    }

    private fun attachSwipe(h: TaskVH, item: TaskItem, isPreview: Boolean = false) {
        var downX = 0f
        var downY = 0f
        var downTime = 0L
        var startTx = 0f
        var dragging = false
        var verticalScroll = false
        var movedBeyondSlop = false
        var pressActive = false

        // Tahan lama tanpa geser = border aksen (hijau di tema hijau)
        // seperti mockup; lepas jari / mulai geser / scroll = border mati.
        fun scheduleLongPressHighlight() {
            clearLongPressHighlight(h)
            val runnable = Runnable {
                if (pressActive && !dragging && !verticalScroll && !movedBeyondSlop &&
                    h.boundTaskId == item.id
                ) {
                    h.longPressHighlighted = true
                    TerminalTheme.applySharpBorder(
                        h.card, palette.surface, palette.accent, dp(h.card.context, 2)
                    )
                }
            }
            h.longPressRunnable = runnable
            h.card.postDelayed(runnable, ViewConfiguration.getLongPressTimeout().toLong())
        }

        // Anak kartu yang clickable ([ ], edit ›, subtask) menelan sentuhan
        // sendiri, jadi border tahan-lama diamati di sana juga tanpa
        // menghalangi kliknya (return false = klik tetap jalan seperti biasa).
        fun observeChildLongPress(view: View) {
            var childDownX = 0f
            var childDownY = 0f
            view.setOnTouchListener { v, e ->
                val touchSlop = ViewConfiguration.get(v.context).scaledTouchSlop.toFloat()
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        childDownX = e.rawX
                        childDownY = e.rawY
                        dragging = false
                        verticalScroll = false
                        movedBeyondSlop = false
                        pressActive = true
                        scheduleLongPressHighlight()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (abs(e.rawX - childDownX) > touchSlop ||
                            abs(e.rawY - childDownY) > touchSlop
                        ) {
                            movedBeyondSlop = true
                            clearLongPressHighlight(h)
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        pressActive = false
                        clearLongPressHighlight(h)
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> {
                        movedBeyondSlop = true
                        clearLongPressHighlight(h)
                    }
                }
                false
            }
        }
        observeChildLongPress(h.checkTv)
        observeChildLongPress(h.catTv)
        observeChildLongPress(h.editTv)
        for (i in 0 until h.subsBox.childCount) observeChildLongPress(h.subsBox.getChildAt(i))

        fun restoreCardPosition() {
            h.card.animate().cancel()
            h.card.translationX = startTx
            h.leftActions.visibility = if (startTx > 4) View.VISIBLE else View.INVISIBLE
            h.rightActions.visibility = if (startTx < -4) View.VISIBLE else View.INVISIBLE
        }

        h.card.setOnTouchListener { v, e ->
            val touchSlop = ViewConfiguration.get(v.context).scaledTouchSlop.toFloat()
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    downTime = e.eventTime
                    startTx = h.card.translationX
                    dragging = false
                    verticalScroll = false
                    movedBeyondSlop = false
                    pressActive = true
                    scheduleLongPressHighlight()
                    // Jangan tahan intercept di sini: RecyclerView harus bebas
                    // mengambil alih begitu gerakan terbukti scroll vertikal.
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (verticalScroll) {
                        // Gesture ini sudah milik scroll daftar, bukan klik/swipe kartu.
                        return@setOnTouchListener false
                    }

                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        movedBeyondSlop = true
                        // Sudah bergerak: bukan tahan-lama lagi.
                        clearLongPressHighlight(h)
                    }

                    if (!dragging && abs(dy) > touchSlop && abs(dy) > abs(dx)) {
                        verticalScroll = true
                        restoreCardPosition()
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        return@setOnTouchListener false
                    }

                    // Preview tidak bisa digeser (geser penuh = selesai/
                    // hapus task asli); tap bersih tetap membuka edit.
                    if (!isPreview && !dragging && abs(dx) > touchSlop && abs(dx) > abs(dy)) {
                        dragging = true
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (dragging) {
                        val tx = (startTx + dx).coerceIn(-v.width.toFloat(), v.width.toFloat())
                        h.card.translationX = tx
                        h.leftActions.visibility = if (tx > 4) View.VISIBLE else View.INVISIBLE
                        h.rightActions.visibility = if (tx < -4) View.VISIBLE else View.INVISIBLE
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    pressActive = false
                    clearLongPressHighlight(h)
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    val cleanTap = !dragging && !verticalScroll && !movedBeyondSlop &&
                        abs(dx) <= touchSlop && abs(dy) <= touchSlop &&
                        e.eventTime - downTime <= ViewConfiguration.getLongPressTimeout()
                    val tx = h.card.translationX
                    val w = v.width.toFloat().coerceAtLeast(1f)
                    when {
                        cleanTap -> {
                            if (abs(startTx) > 4f) closeCard(h) else onEditClick(item)
                        }
                        !dragging -> restoreCardPosition()
                        tx > w * 0.55f -> {
                            h.card.animate().translationX(w).setDuration(160)
                                .withEndAction { onSwipeComplete(item) }.start()
                        }
                        tx < -w * 0.55f -> {
                            h.card.animate().translationX(-w).setDuration(160)
                                .withEndAction { onSwipeDelete(item) }.start()
                        }
                        tx > dp(v.context, 48) -> {
                            val openPx = visibleSwipeWidth(h.leftActions, v.context)
                            if (openPx > 0) h.card.animate().translationX(openPx.toFloat()).setDuration(160).start()
                            else closeCard(h)
                        }
                        tx < -dp(v.context, 48) -> {
                            val openPx = visibleSwipeWidth(h.rightActions, v.context)
                            if (openPx > 0) h.card.animate().translationX(-openPx.toFloat()).setDuration(160).start()
                            else closeCard(h)
                        }
                        else -> closeCard(h)
                    }
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    pressActive = false
                    clearLongPressHighlight(h)
                    // Parent mengambil alih untuk scroll (atau sistem membatalkan
                    // gesture). Cancel bukan tap: jangan buka edit/aksi apa pun.
                    if (!verticalScroll) restoreCardPosition()
                    dragging = false
                    verticalScroll = false
                    movedBeyondSlop = false
                    v.parent?.requestDisallowInterceptTouchEvent(false)
                    true
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    // Jari kedua membatalkan kemungkinan tap bersih.
                    movedBeyondSlop = true
                    clearLongPressHighlight(h)
                    true
                }
                else -> false
            }
        }
    }

    private fun visibleSwipeWidth(container: LinearLayout, ctx: android.content.Context): Int {
        var count = 0
        for (i in 0 until container.childCount) {
            if (container.getChildAt(i).visibility == View.VISIBLE) count++
        }
        return dp(ctx, 62 * count)
    }

    private fun dp(ctx: android.content.Context, v: Int): Int =
        (v * ctx.resources.displayMetrics.density).toInt()
}
