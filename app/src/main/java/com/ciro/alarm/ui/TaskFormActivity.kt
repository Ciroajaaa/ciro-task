package com.ciro.alarm.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ciro.alarm.data.RepeatBasis
import com.ciro.alarm.data.RepeatUnit
import com.ciro.alarm.data.SubTask
import com.ciro.alarm.data.TaskItem
import com.ciro.alarm.AlarmScheduler
import com.ciro.alarm.data.TaskRepository
import java.util.Calendar
import java.util.Locale

/** Baris chip yang turun ke baris berikutnya kalau tidak muat (pengganti Flexbox). */
class FlowLayout(context: Context) : ViewGroup(context) {
    private val gap = (6 * resources.displayMetrics.density).toInt()
    private val rowGap = (6 * resources.displayMetrics.density).toInt()
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val maxW = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        var x = 0; var y = 0; var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            measureChild(c, MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), heightMeasureSpec)
            val w = c.measuredWidth; val h = c.measuredHeight
            if (x > 0 && x + w > maxW) { x = 0; y += rowH + rowGap; rowH = 0 }
            x += w + gap; rowH = maxOf(rowH, h)
        }
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), y + rowH + paddingTop + paddingBottom)
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxW = r - l - paddingLeft - paddingRight
        var x = paddingLeft; var y = paddingTop; var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            val w = c.measuredWidth; val h = c.measuredHeight
            if (x > paddingLeft && x - paddingLeft + w > maxW) { x = paddingLeft; y += rowH + rowGap; rowH = 0 }
            c.layout(x, y, x + w, y + h)
            x += w + gap; rowH = maxOf(rowH, h)
        }
    }
}

class TerminalBorderDrawable(
    private val bg: Int,
    private val borderColor: Int,
    private val borderPx: Float,
    private val dash: FloatArray? = null,
    private val underlineColor: Int? = null,
    private val underlinePx: Float = 0f
) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(canvas: Canvas) {
        val r = RectF(bounds)
        // borderPx = 1dp, jadi radius token mockup = 4 x borderPx.
        val radius = 4f * borderPx
        p.style = Paint.Style.FILL; p.color = bg
        canvas.drawRoundRect(r, radius, radius, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = borderPx; p.color = borderColor
        p.pathEffect = dash?.let { DashPathEffect(it, 0f) }
        val h = borderPx / 2f
        canvas.drawRoundRect(h, h, r.right - h, r.bottom - h, radius, radius, p)
        p.pathEffect = null
        if (underlineColor != null) {
            p.style = Paint.Style.FILL; p.color = underlineColor
            canvas.drawRect(0f, r.bottom - underlinePx, r.right, r.bottom, p)
        }
    }
    override fun setAlpha(a: Int) { p.alpha = a }
    override fun setColorFilter(cf: ColorFilter?) { p.colorFilter = cf }
    @Deprecated("deprecated") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

class TaskFormActivity : AppCompatActivity() {
    private lateinit var repo: TaskRepository
    private lateinit var palette: TerminalPalette
    private var editingTask: TaskItem? = null
    private var selectedCat = "DEF"
    private var selectedDateMillis = System.currentTimeMillis()
    private var selectedHour = -1
    private var selectedMinute = -1
    private var repeatUnit = RepeatUnit.NONE
    private var repeatBasis = RepeatBasis.DUE_DATE
    private var repeatInterval = 1
    private val repeatDays = mutableSetOf<Int>()
    private var repeatSkipWeekend = false
    private var repeatMonthMode = "DATE"
    private var repeatMonthDay = 0
    private var repeatWeekOrdinal = 1
    private var repeatWeekDay = Calendar.MONDAY
    private var repeatWorkdayLast = false
    private var repeatYearMonth = -1
    private var repeatYearMode = "DATE"
    private val repeatSelectedDates = mutableSetOf<Long>()
    private var selCalYear = 2026
    private var selCalMonth = 11
    private val subtasks = mutableListOf<SubTask>()
    private var priority = 0
    private var pinnedOn = false
    private var noDate = false
    private var reminderMinutes = 0
    private var remCustom = false
    private var remAmount = 15
    private var remUnit = 1 // 1 = menit, 60 = jam, 1440 = hari
    private var constantOn = false
    private var repeatMode = "tidak"
    private var calYear = 2026
    private var calMonth = 11
    private var durDays = 1
    private var durTouched = false

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun dayStart(ms: Long): Long = Calendar.getInstance().apply {
        timeInMillis = ms
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun label(text: String): TextView = TextView(this).apply {
        this.text = text
        letterSpacing = 0.05f
        setPadding(0, dp(9), 0, dp(4))
        TerminalTheme.styleText(this, palette.fgMuted, 10f, true)
    }
    private fun subLabel(text: String): TextView = TextView(this).apply {
        this.text = text
        setPadding(0, dp(8), 0, dp(4))
        TerminalTheme.styleText(this, palette.fgMuted, 10f, true)
    }
    private fun hint(text: String): TextView = TextView(this).apply {
        this.text = SpannableStringBuilder("// $text").apply {
            setSpan(ForegroundColorSpan(palette.amber), 0, 2, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, 2, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        setLineSpacing(0f, 1.5f)
        setPadding(0, dp(5), 0, 0)
        TerminalTheme.styleText(this, palette.fgMuted, 10.5f, false)
    }
    private fun chip(text: String): TextView = TextView(this).apply {
        this.text = text
        gravity = Gravity.CENTER
        includeFontPadding = false
        setPadding(dp(8), dp(4), dp(8), dp(4))
        isClickable = true; isFocusable = true
    }
    private fun styleChip(tv: TextView, active: Boolean, sizeSp: Float = 10.5f) {
        TerminalTheme.styleText(tv, if (active) palette.accent else palette.fg, sizeSp, active)
        TerminalTheme.applySharpBorder(tv, palette.surface, if (active) palette.accent else palette.border)
    }
    private fun input(hintText: String, value: String = "", sizeSp: Float = 11.5f): EditText =
        EditText(this).apply {
            hint = hintText
            setText(value)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            TerminalTheme.styleText(this, palette.fg, sizeSp)
            setHintTextColor(palette.fgMuted)
            TerminalTheme.applySharpBorder(this, palette.surface, palette.border)
            setOnFocusChangeListener { _, has ->
                TerminalTheme.applySharpBorder(this, palette.surface, if (has) palette.accent else palette.border)
            }
        }
    private fun dashedBg(): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(4).toFloat()
            setColor(android.graphics.Color.TRANSPARENT)
            setStroke(dp(1), palette.border, dp(4).toFloat(), dp(3).toFloat())
        }
    private fun styleSwitch(tv: TextView, on: Boolean) {
        tv.text = if (on) "ON" else "OFF"
        TerminalTheme.styleText(tv, if (on) palette.onAccent else palette.fgMuted, 9.5f, true)
        TerminalTheme.applySharpBorder(
            tv,
            if (on) palette.accent else palette.surface,
            if (on) palette.accent else palette.border, dp(1)
        )
    }
    /** Kotak dashed: judul + deskripsi + switch OFF/ON. */
    private fun toggleBox(title: String, desc: String, get: () -> Boolean, set: (Boolean) -> Unit): LinearLayout {
        val sw = TextView(this).apply {
            gravity = Gravity.CENTER
            minWidth = dp(42)
            setPadding(dp(6), dp(3), dp(6), dp(3))
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), dp(8), dp(9), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(8), 0, 0) }
            background = dashedBg()
            isClickable = true
            setOnClickListener { set(!get()); styleSwitch(sw, get()) }
        }
        row.addView(TextView(this).apply {
            text = title
            maxWidth = dp(78)
            setLineSpacing(0f, 1.25f)
            setPadding(0, 0, dp(7), 0)
            TerminalTheme.styleText(this, palette.fg, 11.5f, true)
        })
        row.addView(TextView(this).apply {
            text = desc
            setLineSpacing(0f, 1.3f)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            TerminalTheme.styleText(this, palette.fgMuted, 10.5f, false)
        })
        styleSwitch(sw, get())
        row.addView(sw)
        return row
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = TaskRepository(this)
        palette = TerminalTheme.palette(repo.getThemeMode())
        TerminalTheme.applySystemBars(window, palette)

        val taskId = intent.getStringExtra("task_id")
        editingTask = if (taskId != null) repo.getTasks().find { it.id == taskId } else null
        editingTask?.let {
            selectedCat = it.categoryCode
            noDate = it.dateMillis <= 0
            selectedDateMillis = if (it.dateMillis > 0) it.dateMillis else System.currentTimeMillis()
            selectedHour = it.timeHour
            selectedMinute = it.timeMinute
            repeatUnit = it.repeatUnit
            repeatBasis = it.repeatBasis
            repeatInterval = it.repeatInterval
            repeatDays.addAll(it.repeatDays)
            repeatSkipWeekend = it.repeatSkipWeekend
            repeatMonthMode = it.repeatMonthMode
            repeatMonthDay = it.repeatMonthDay
            repeatWeekOrdinal = it.repeatWeekOrdinal
            repeatWeekDay = it.repeatWeekDay
            repeatWorkdayLast = it.repeatWorkdayLast
            repeatYearMonth = it.repeatYearMonth
            repeatYearMode = it.repeatYearMode
            repeatSelectedDates.addAll(it.repeatSelectedDates)
            subtasks.addAll(it.subtasks)
            priority = it.priority
            pinnedOn = it.pinned
            reminderMinutes = it.reminderMinutes
            constantOn = it.constantReminder
            if (reminderMinutes !in listOf(-1, 0, 5, 30, 60, 1440)) {
                remCustom = true
                when {
                    reminderMinutes % 1440 == 0 -> { remUnit = 1440; remAmount = reminderMinutes / 1440 }
                    reminderMinutes % 60 == 0 -> { remUnit = 60; remAmount = reminderMinutes / 60 }
                    else -> { remUnit = 1; remAmount = reminderMinutes }
                }
            }
            val d = it.durationMinutes
            durDays = if (d > 0 && d % 1440 == 0) d / 1440 else 1
        }
        repeatMode = when {
            repeatUnit == RepeatUnit.NONE -> "tidak"
            repeatUnit == RepeatUnit.DAY && repeatDays.containsAll(
                listOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY)
            ) && repeatInterval == 1 -> "kerja"
            repeatBasis != RepeatBasis.DUE_DATE || repeatSkipWeekend ||
                repeatMonthMode != "DATE" || repeatMonthDay != 0 || repeatYearMode != "DATE" ||
                repeatYearMonth >= 0 || repeatSelectedDates.isNotEmpty() -> "kustom"
            repeatInterval != 1 || repeatDays.isNotEmpty() -> "kustom"
            repeatUnit == RepeatUnit.DAY -> "harian"
            repeatUnit == RepeatUnit.WEEK -> "mingguan"
            repeatUnit == RepeatUnit.MONTH -> "bulanan"
            else -> "tahunan"
        }
        Calendar.getInstance().apply {
            timeInMillis = selectedDateMillis
            calYear = get(Calendar.YEAR); calMonth = get(Calendar.MONTH)
            selCalYear = calYear; selCalMonth = calMonth
        }

        val scroll = ScrollView(this).apply { setBackgroundColor(palette.bg) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(16))
        }
        scroll.addView(root)
        setContentView(scroll)
        fun scrollTo(v: View) = scroll.post { scroll.smoothScrollTo(0, v.top) }

        val monthNames = listOf("Januari", "Februari", "Maret", "April", "Mei", "Juni",
            "Juli", "Agustus", "September", "Oktober", "November", "Desember")
        val dayNames = listOf("Min", "Sen", "Sel", "Rab", "Kam", "Jum", "Sab")
        val idLocale = Locale("id", "ID")

        // Header
        root.addView(TextView(this).apply {
            text = TerminalTheme.amberDollar(
                if (editingTask == null) "$ nano task_baru.txt" else "$ nano task_edit.txt", palette
            )
            TerminalTheme.styleText(this, palette.accent, 13.5f, true)
        })

        root.addView(label("--JUDUL TASK"))
        val etTitle = input("cth. Belajar buat ujian besok", editingTask?.title ?: "", 12.5f)
        root.addView(etTitle)

        // Kategori
        root.addView(label("--KATEGORI"))
        val catFlow = FlowLayout(this)
        val catChips = mutableListOf<Pair<String, TextView>>()
        repo.getCategories().forEach { cat ->
            val c = chip(cat.code); catChips.add(cat.code to c); catFlow.addView(c)
        }
        fun refreshCat() = catChips.forEach { (code, c) -> styleChip(c, code == selectedCat) }
        catChips.forEach { (code, c) -> c.setOnClickListener { selectedCat = code; refreshCat() } }
        refreshCat()
        root.addView(catFlow)

        // Tag — tagar, terpisah dari kategori (mockup)
        root.addView(label("--TAG — TAGAR (TERPISAH DARI KATEGORI)"))
        val etTags = input("cth. mama, belanja, penting", editingTask?.tags?.joinToString(", ") ?: "", 11.5f)
        root.addView(etTags)
        root.addView(hint(
            "tulis bebas, pisah pakai koma atau spasi — tampil sebagai #tag di kartu task. " +
            "boleh pakai # di depan, nanti dibersihkan otomatis."
        ))

        // Prioritas
        root.addView(label("--PRIORITAS"))
        val prioFlow = FlowLayout(this)
        val prioChips = mutableListOf<Pair<Int, TextView>>()
        listOf(0 to "— Tanpa", 1 to "« Rendah", 2 to "» Sedang", 3 to "» Tinggi").forEach { (v, lbl) ->
            val c = chip(lbl); prioChips.add(v to c); prioFlow.addView(c)
        }
        fun refreshPrio() = prioChips.forEach { (v, c) -> styleChip(c, v == priority) }
        prioChips.forEach { (v, c) -> c.setOnClickListener { priority = v; refreshPrio() } }
        refreshPrio()
        root.addView(prioFlow)

        // Pin: kotak dashed + switch
        root.addView(label("--PIN"))
        root.addView(toggleBox(
            "Ditandai", "task tampil di bagian Ditandai, paling atas",
            { pinnedOn }, { pinnedOn = it }
        ))

        // Chip lompat dashed amber
        val jumpFlow = FlowLayout(this).apply { setPadding(0, dp(12), 0, 0) }
        val jumpTargets = mutableMapOf<String, View>()
        listOf("tanggal", "pengingat", "ulangi", "catatan", "subtask").forEach { name ->
            val c = chip("")
            TerminalTheme.styleText(c, palette.accent, 10.5f, true)
            c.text = SpannableStringBuilder("» $name").apply {
                setSpan(ForegroundColorSpan(palette.amber), 0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            c.background = TerminalBorderDrawable(
                bg = palette.bg, borderColor = palette.amber, borderPx = dp(1).toFloat(),
                dash = floatArrayOf(dp(4).toFloat(), dp(3).toFloat())
            )
            c.setOnClickListener { jumpTargets[name]?.let { scrollTo(it) } }
            jumpFlow.addView(c)
        }
        root.addView(jumpFlow)

        // Kotak jadwal
        val jadwalBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(9) }
            TerminalTheme.applySharpBorder(this, palette.bg, palette.border)
        }
        root.addView(jadwalBox)
        jadwalBox.addView(TextView(this).apply {
            text = "$ JADWAL --TANGGAL --PENGINGAT --ULANGI"
            TerminalTheme.styleText(this, palette.amber, 10.5f, true)
        })

        val tanggalLabel = label("--TANGGAL")
        jadwalBox.addView(tanggalLabel)
        jumpTargets["tanggal"] = jadwalBox

        val tabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val tabTanggal = TextView(this).apply {
            text = "Tanggal"; gravity = Gravity.CENTER; includeFontPadding = false
            setPadding(0, dp(5), 0, dp(6)); isClickable = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tabDurasi = TextView(this).apply {
            text = "Durasi"; gravity = Gravity.CENTER; includeFontPadding = false
            setPadding(0, dp(5), 0, dp(6)); isClickable = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        tabRow.addView(tabTanggal); tabRow.addView(tabDurasi)
        jadwalBox.addView(tabRow)

        val calContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        jadwalBox.addView(calContainer)

        // Durasi: dari s/d + chip cepat + ringkasan (mockup)
        val durContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }
        val durRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun dateBox(get: () -> Long, set: (Long) -> Unit): TextView = TextView(this).apply {
            setPadding(dp(8), dp(6), dp(8), dp(6))
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            TerminalTheme.styleText(this, palette.fg, 11.5f, true)
            TerminalTheme.applySharpBorder(this, palette.surface, palette.border)
            setOnClickListener {
                val c = Calendar.getInstance().apply { timeInMillis = get() }
                DatePickerDialog(this@TaskFormActivity, { _, y, m, d ->
                    val nc = Calendar.getInstance().apply {
                        timeInMillis = get(); set(y, m, d)
                    }
                    set(nc.timeInMillis)
                }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
            }
        }
        // diisi di bawah; dideklarasikan dulu karena listener durasi memanggilnya
        var renderCalendar: () -> Unit = {}
        var refreshDur: () -> Unit = {}
        val dariBox = dateBox({ selectedDateMillis }) {
            selectedDateMillis = it
            Calendar.getInstance().apply { timeInMillis = it; calYear = get(Calendar.YEAR); calMonth = get(Calendar.MONTH) }
            renderCalendar(); refreshDur()
        }
        val sdBox = dateBox({ selectedDateMillis + (durDays - 1) * 86_400_000L }) {
            val diff = ((dayStart(it) - dayStart(selectedDateMillis)) / 86_400_000L).toInt() + 1
            durDays = diff.coerceAtLeast(1); durTouched = true; refreshDur()
        }
        durRow.addView(dariBox)
        durRow.addView(TextView(this).apply {
            text = "s/d"
            setPadding(dp(6), 0, dp(6), 0)
            gravity = Gravity.CENTER
            TerminalTheme.styleText(this, palette.fgMuted, 10.5f, false)
        })
        durRow.addView(sdBox)
        durContainer.addView(durRow)
        val durFlow = FlowLayout(this).apply { setPadding(0, dp(8), 0, 0) }
        val durChips = mutableListOf<Pair<Int, TextView>>()
        listOf(1 to "1 hari", 2 to "2 hari", 3 to "3 hari", 7 to "1 minggu").forEach { (days, lbl) ->
            val c = chip(lbl); durChips.add(days to c)
            c.setOnClickListener { durDays = days; durTouched = true; refreshDur() }
            durFlow.addView(c)
        }
        durContainer.addView(durFlow)
        val durSummary = TextView(this).apply {
            setPadding(0, dp(7), 0, 0)
            TerminalTheme.styleText(this, palette.accent, 10.5f, true)
        }
        durContainer.addView(durSummary)
        jadwalBox.addView(durContainer)

        refreshDur = {
            val fmt = java.text.SimpleDateFormat("d MMM yyyy", idLocale)
            dariBox.text = fmt.format(java.util.Date(selectedDateMillis))
            sdBox.text = fmt.format(java.util.Date(selectedDateMillis + (durDays - 1) * 86_400_000L))
            durChips.forEach { (days, c) -> styleChip(c, durTouched && days == durDays) }
            val legacy = editingTask?.durationMinutes ?: 0
            durSummary.text = if (!durTouched && legacy > 0 && legacy % 1440 != 0) {
                "Durasi: $legacy menit"
            } else {
                val s = Calendar.getInstance().apply { timeInMillis = selectedDateMillis }
                val e = Calendar.getInstance().apply { timeInMillis = selectedDateMillis + (durDays - 1) * 86_400_000L }
                val range = if (durDays == 1)
                    "${s.get(Calendar.DAY_OF_MONTH)} ${monthNames[s.get(Calendar.MONTH)].take(3)}"
                else if (s.get(Calendar.MONTH) == e.get(Calendar.MONTH))
                    "${s.get(Calendar.DAY_OF_MONTH)}–${e.get(Calendar.DAY_OF_MONTH)} ${monthNames[e.get(Calendar.MONTH)].take(3)}"
                else
                    "${s.get(Calendar.DAY_OF_MONTH)} ${monthNames[s.get(Calendar.MONTH)].take(3)}–${e.get(Calendar.DAY_OF_MONTH)} ${monthNames[e.get(Calendar.MONTH)].take(3)}"
                "Durasi: $durDays hari ($range)"
            }
        }

        val noDateHint = hint("tanpa tanggal — task masuk daftar tanpa jatuh tempo, alarm tidak dijadwalkan.").apply {
            visibility = View.GONE
        }
        jadwalBox.addView(noDateHint)

        var durasiTab = false
        fun refreshTabs(showDurasi: Boolean) {
            durasiTab = showDurasi
            TerminalTheme.styleText(tabTanggal, if (!showDurasi) palette.accent else palette.fgMuted, 11f, !showDurasi)
            TerminalTheme.styleText(tabDurasi, if (showDurasi) palette.accent else palette.fgMuted, 11f, showDurasi)
            tabTanggal.background = TerminalBorderDrawable(
                if (!showDurasi) palette.accentSoft else palette.surface, palette.border, dp(1).toFloat(),
                underlineColor = if (!showDurasi) palette.accent else null, underlinePx = dp(2).toFloat()
            )
            tabDurasi.background = TerminalBorderDrawable(
                if (showDurasi) palette.accentSoft else palette.surface, palette.border, dp(1).toFloat(),
                underlineColor = if (showDurasi) palette.accent else null, underlinePx = dp(2).toFloat()
            )
            tabRow.visibility = if (noDate) View.GONE else View.VISIBLE
            calContainer.visibility = if (noDate || showDurasi) View.GONE else View.VISIBLE
            durContainer.visibility = if (!noDate && showDurasi) View.VISIBLE else View.GONE
            noDateHint.visibility = if (noDate) View.VISIBLE else View.GONE
        }
        tabTanggal.setOnClickListener { refreshTabs(false) }
        tabDurasi.setOnClickListener { refreshTabs(true) }

        // chip tanpa tanggal kecil di baris Dipilih (fitur tetap ada, tampilan tetap mockup)
        val chipNoDate = chip("tanpa tanggal")
        fun refreshNoDate() { styleChip(chipNoDate, noDate, 9.5f); refreshTabs(durasiTab) }
        chipNoDate.setOnClickListener { noDate = !noDate; refreshNoDate() }

        renderCalendar = {
            calContainer.removeAllViews()
            val head = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(4))
            }
            head.addView(TextView(this).apply {
                text = "${monthNames[calMonth]} $calYear"
                TerminalTheme.styleText(this, palette.accent, 11.5f, true)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            listOf("‹" to -1, "›" to 1).forEach { (sym, delta) ->
                val c = chip(sym); styleChip(c, false, 10.5f)
                (c.layoutParams as? ViewGroup.MarginLayoutParams)?.leftMargin = dp(6)
                c.setOnClickListener {
                    calMonth += delta
                    if (calMonth < 0) { calMonth = 11; calYear-- }
                    if (calMonth > 11) { calMonth = 0; calYear++ }
                    renderCalendar()
                }
                head.addView(c)
            }
            calContainer.addView(head)
            val weekRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            listOf("SEN", "SEL", "RAB", "KAM", "JUM", "SAB", "MIN").forEach { d ->
                weekRow.addView(TextView(this).apply {
                    text = d; gravity = Gravity.CENTER; includeFontPadding = false
                    letterSpacing = 0.06f
                    setPadding(0, dp(1), 0, dp(3))
                    TerminalTheme.styleText(this, palette.amber, 9f, true)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
            }
            calContainer.addView(weekRow)
            val taskDays = repo.getTasks().filter { it.dateMillis > 0 }.map {
                Calendar.getInstance().apply { timeInMillis = it.dateMillis }
                    .let { c -> Triple(c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)) }
            }.toSet()
            val sel = Calendar.getInstance().apply { timeInMillis = selectedDateMillis }
            val first = Calendar.getInstance().apply { set(calYear, calMonth, 1, 0, 0, 0); set(Calendar.MILLISECOND, 0) }
            val offset = (first.get(Calendar.DAY_OF_WEEK) + 5) % 7
            val start = (first.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, -offset) }
            for (week in 0 until 6) {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for (col in 0 until 7) {
                    val day = (start.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, week * 7 + col) }
                    val inMonth = day.get(Calendar.MONTH) == calMonth
                    val isSel = day.get(Calendar.YEAR) == sel.get(Calendar.YEAR) &&
                        day.get(Calendar.MONTH) == sel.get(Calendar.MONTH) &&
                        day.get(Calendar.DAY_OF_MONTH) == sel.get(Calendar.DAY_OF_MONTH)
                    val hasTask = Triple(day.get(Calendar.YEAR), day.get(Calendar.MONTH), day.get(Calendar.DAY_OF_MONTH)) in taskDays
                    val cell = TextView(this).apply {
                        val num = day.get(Calendar.DAY_OF_MONTH).toString()
                        text = if (hasTask) {
                            SpannableStringBuilder("$num\n*").apply {
                                val s = num.length + 1
                                setSpan(ForegroundColorSpan(if (isSel) palette.onAccent else palette.amber),
                                    s, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                                setSpan(RelativeSizeSpan(0.85f), s, length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                            }
                        } else num
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        setPadding(0, dp(4), 0, dp(4))
                        setLineSpacing(0f, 0.85f)
                        isClickable = true
                        layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
                            .apply { setMargins(dp(1), dp(2), dp(1), dp(2)) }
                        TerminalTheme.styleText(this,
                            when { isSel -> palette.onAccent; inMonth -> palette.fg; else -> palette.fgMuted },
                            11f, isSel)
                        TerminalTheme.applySharpBorder(this,
                            if (isSel) palette.accent else palette.surface,
                            if (isSel) palette.accent else palette.border)
                        setOnClickListener {
                            val keep = Calendar.getInstance().apply { timeInMillis = selectedDateMillis }
                            day.set(Calendar.HOUR_OF_DAY, keep.get(Calendar.HOUR_OF_DAY))
                            day.set(Calendar.MINUTE, keep.get(Calendar.MINUTE))
                            selectedDateMillis = day.timeInMillis
                            calYear = day.get(Calendar.YEAR); calMonth = day.get(Calendar.MONTH)
                            renderCalendar(); refreshDur()
                        }
                    }
                    row.addView(cell)
                }
                calContainer.addView(row)
                val nextWeekFirst = (start.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, (week + 1) * 7) }
                if (nextWeekFirst.get(Calendar.MONTH) != calMonth && nextWeekFirst.timeInMillis > first.timeInMillis) break
            }
            val dipilihRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, 0)
            }
            dipilihRow.addView(TextView(this).apply {
                val s = "> Dipilih: ${dayNames[sel.get(Calendar.DAY_OF_WEEK) - 1]}, " +
                    "${sel.get(Calendar.DAY_OF_MONTH)} ${monthNames[sel.get(Calendar.MONTH)].take(3)} ${sel.get(Calendar.YEAR)}"
                text = SpannableStringBuilder(s).apply {
                    setSpan(ForegroundColorSpan(palette.amber), 0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                TerminalTheme.styleText(this, palette.accent, 10.5f, true)
            })
            (chipNoDate.parent as? ViewGroup)?.removeView(chipNoDate)
            dipilihRow.addView(chipNoDate)
            calContainer.addView(dipilihRow)
        }
        renderCalendar()
        refreshDur()
        refreshNoDate()

        // Waktu: satu box "15.00" + ikon jam (mockup); hapus jam lewat tombol netral dialog
        jadwalBox.addView(label("--WAKTU"))
        val timeBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            TerminalTheme.applySharpBorder(this, palette.surface, palette.border)
            isClickable = true
        }
        val timeTv = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            TerminalTheme.styleText(this, palette.fg, 12.5f, true)
        }
        timeBox.addView(timeTv)
        timeBox.addView(TextView(this).apply {
            text = "◷"
            TerminalTheme.styleText(this, palette.fg, 24f, false)
        })
        fun refreshTime() {
            if (selectedHour >= 0) {
                timeTv.text = String.format(Locale.getDefault(), "%02d.%02d", selectedHour, selectedMinute)
                TerminalTheme.styleText(timeTv, palette.fg, 12.5f, true)
            } else {
                timeTv.text = "--.--"
                TerminalTheme.styleText(timeTv, palette.fgMuted, 12.5f, true)
            }
        }
        timeBox.setOnClickListener {
            val dlg = TimePickerDialog(this, { _, hh, mm ->
                selectedHour = hh; selectedMinute = mm; refreshTime()
            }, if (selectedHour >= 0) selectedHour else 9, if (selectedMinute >= 0) selectedMinute else 0, true)
            dlg.setButton(android.content.DialogInterface.BUTTON_NEUTRAL, "tanpa jam") { _, _ ->
                selectedHour = -1; selectedMinute = -1; refreshTime()
            }
            dlg.show()
        }
        refreshTime()
        jadwalBox.addView(timeBox)

        // Pengingat: label penuh + Kustom (mockup)
        val remLabel = label("--PENGINGAT")
        jadwalBox.addView(remLabel)
        jumpTargets["pengingat"] = remLabel
        val remFlow = FlowLayout(this)
        val remChips = mutableListOf<Pair<Int, TextView>>()
        listOf(
            -1 to "Tidak ada", 0 to "Tepat waktu", 5 to "5m lebih awal",
            30 to "30m lebih awal", 60 to "1 jam lebih awal", 1440 to "1 hari lebih awal"
        ).forEach { (v, lbl) ->
            val c = chip(lbl); remChips.add(v to c); remFlow.addView(c)
        }
        val chipRemCustom = chip("Kustom")
        remFlow.addView(chipRemCustom)
        jadwalBox.addView(remFlow)

        val remPanel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
            visibility = View.GONE
        }
        val etRemAmount = input("15", remAmount.toString(), 11f).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(56), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        remPanel.addView(etRemAmount)
        val remUnitFlow = FlowLayout(this).apply { setPadding(dp(8), 0, 0, 0) }
        val remUnitChips = mutableListOf<Pair<Int, TextView>>()
        listOf(1 to "menit", 60 to "jam", 1440 to "hari").forEach { (u, lbl) ->
            val c = chip(lbl); remUnitChips.add(u to c); remUnitFlow.addView(c)
        }
        remPanel.addView(remUnitFlow)
        remPanel.addView(TextView(this).apply {
            text = "lebih awal"
            setPadding(dp(8), 0, 0, 0)
            TerminalTheme.styleText(this, palette.fgMuted, 10.5f, false)
        })
        jadwalBox.addView(remPanel)

        fun computeCustomRem() {
            remAmount = etRemAmount.text.toString().toIntOrNull()?.coerceAtLeast(1) ?: 1
            reminderMinutes = remAmount * remUnit
        }
        fun refreshRem() {
            remChips.forEach { (v, c) -> styleChip(c, !remCustom && v == reminderMinutes) }
            styleChip(chipRemCustom, remCustom)
            remUnitChips.forEach { (u, c) -> styleChip(c, u == remUnit, 10f) }
            remPanel.visibility = if (remCustom) View.VISIBLE else View.GONE
        }
        remChips.forEach { (v, c) ->
            c.setOnClickListener { remCustom = false; reminderMinutes = v; refreshRem() }
        }
        chipRemCustom.setOnClickListener { remCustom = true; computeCustomRem(); refreshRem() }
        remUnitChips.forEach { (u, c) ->
            c.setOnClickListener { remUnit = u; computeCustomRem(); refreshRem() }
        }
        etRemAmount.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { if (remCustom) computeCustomRem() }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        refreshRem()

        // Pengingat Konstan: kotak dashed + switch
        jadwalBox.addView(toggleBox(
            "Pengingat Konstan", "bunyi terus s/d ditandai selesai",
            { constantOn }, { constantOn = it }
        ))

        // Ulangi
        val repLabel = label("--ULANGI")
        jadwalBox.addView(repLabel)
        jumpTargets["ulangi"] = repLabel
        val repFlow = FlowLayout(this)
        val repModes = listOf(
            "tidak" to "Tidak ada", "harian" to "Harian", "mingguan" to "Mingguan",
            "bulanan" to "Bulanan", "tahunan" to "Tahunan", "kerja" to "Setiap Hari Kerja",
            "kustom" to "Kustom"
        )
        val repChips = mutableListOf<Pair<String, TextView>>()
        repModes.forEach { (mode, lbl) ->
            val c = chip(lbl); repChips.add(mode to c); repFlow.addView(c)
        }
        jadwalBox.addView(repFlow)

        val customPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        customPanel.addView(subLabel("Jenis pengulangan"))
        val basisFlow = FlowLayout(this)
        val basisChips = mutableListOf<Pair<RepeatBasis, TextView>>()
        listOf(
            RepeatBasis.DUE_DATE to "Berdasarkan tanggal jatuh tempo",
            RepeatBasis.COMPLETION_DATE to "Berdasarkan tanggal selesai",
            RepeatBasis.SELECTED_DATE to "Berdasarkan tanggal tertentu"
        ).forEach { (v, lbl) ->
            val c = chip(lbl); basisChips.add(v to c); basisFlow.addView(c)
        }
        customPanel.addView(basisFlow)
        customPanel.addView(hint("jatuh tempo: jadwal tetap dari aturan · selesai: berikutnya dibuat setelah dicentang · tertentu: bebas pilih tanggal"))
        val freqLabel = subLabel("Frekuensi")
        customPanel.addView(freqLabel)
        val intervalRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        intervalRow.addView(TextView(this).apply {
            text = "Setiap "
            TerminalTheme.styleText(this, palette.fg, 11f)
        })
        val etInterval = input("1", repeatInterval.toString(), 11f).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        intervalRow.addView(etInterval)
        val unitFlow = FlowLayout(this).apply { setPadding(dp(8), 0, 0, 0) }
        val unitChips = mutableListOf<Pair<RepeatUnit, TextView>>()
        listOf(
            RepeatUnit.DAY to "Hari", RepeatUnit.WEEK to "Minggu",
            RepeatUnit.MONTH to "Bulan", RepeatUnit.YEAR to "Tahun"
        ).forEach { (u, lbl) ->
            val c = chip(lbl); unitChips.add(u to c); unitFlow.addView(c)
        }
        intervalRow.addView(unitFlow)
        customPanel.addView(intervalRow)

        val repSummary = TextView(this).apply {
            setPadding(0, dp(8), 0, 0)
            TerminalTheme.styleText(this, palette.accent, 10.5f, true)
        }
        fun refreshRepSummary() {
            val probe = (editingTask ?: TaskItem(title = "x")).copy(
                dateMillis = if (selectedDateMillis > 0) selectedDateMillis else System.currentTimeMillis(),
                repeatUnit = repeatUnit, repeatInterval = repeatInterval, repeatBasis = repeatBasis,
                repeatDays = repeatDays.toList(), repeatSkipWeekend = repeatSkipWeekend,
                repeatMonthMode = repeatMonthMode, repeatMonthDay = repeatMonthDay,
                repeatWeekOrdinal = repeatWeekOrdinal, repeatWeekDay = repeatWeekDay,
                repeatWorkdayLast = repeatWorkdayLast, repeatYearMonth = repeatYearMonth,
                repeatYearMode = repeatYearMode,
                repeatSelectedDates = repeatSelectedDates.sorted()
            )
            val fmt = java.text.SimpleDateFormat("EEE, d MMM yyyy", Locale("id", "ID"))
            var cur = probe; val preview = mutableListOf<String>()
            repeat(3) {
                val nx = cur.nextRepeatMillis() ?: return@repeat
                preview.add(fmt.format(java.util.Date(nx)))
                cur = cur.copy(dateMillis = nx)
            }
            repSummary.text = "> " + probe.repeatLabel() +
                if (preview.isNotEmpty()) "\n  berikutnya: " + preview.joinToString(" → ") else ""
        }
        // Lewati Akhir Pekan (hari/bulan tanggal/selesai)
        val skipBox = toggleBox("Lewati Akhir Pekan", "jatuh Sab/Min digeser ke Senin",
            { repeatSkipWeekend }, { repeatSkipWeekend = it; refreshRepSummary() })
        customPanel.addView(skipBox)

        // Hari dalam minggu (setiap x minggu)
        val dayLabel = subLabel("Hari dalam minggu")
        customPanel.addView(dayLabel)
        val dayFlow = FlowLayout(this)
        val dayChips = mutableListOf<Pair<Int, TextView>>()
        listOf(
            Calendar.MONDAY to "Sen", Calendar.TUESDAY to "Sel", Calendar.WEDNESDAY to "Rab",
            Calendar.THURSDAY to "Kam", Calendar.FRIDAY to "Jum", Calendar.SATURDAY to "Sab",
            Calendar.SUNDAY to "Min"
        ).forEach { (v, lbl) ->
            val c = chip(lbl); dayChips.add(v to c); dayFlow.addView(c)
        }
        customPanel.addView(dayFlow)

        // Panel bulanan: Berdasarkan tanggal / minggu / hari kerja
        val monthPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        monthPanel.addView(subLabel("Mode bulanan"))
        val monthModeFlow = FlowLayout(this)
        val monthModeChips = mutableListOf<Pair<String, TextView>>()
        listOf("DATE" to "Berdasarkan tanggal", "WEEK" to "Berdasarkan minggu",
            "WORKDAY" to "Berdasarkan hari kerja").forEach { (v, lbl) ->
            val c = chip(lbl); monthModeChips.add(v to c); monthModeFlow.addView(c)
        }
        monthPanel.addView(monthModeFlow)
        val monthDateFlow = FlowLayout(this)
        val monthDateChips = mutableListOf<Pair<Int, TextView>>()
        (1..31).forEach { d ->
            val c = chip(d.toString()); monthDateChips.add(d to c); monthDateFlow.addView(c)
        }
        val lastDayChip = chip("Hari Terakhir")
        monthDateChips.add(-1 to lastDayChip); monthDateFlow.addView(lastDayChip)
        monthPanel.addView(monthDateFlow)
        val ordinalFlow = FlowLayout(this)
        val ordinalChips = mutableListOf<Pair<Int, TextView>>()
        listOf(1 to "Pertama", 2 to "Kedua", 3 to "Ketiga", 4 to "Keempat", 5 to "Kelima")
            .forEach { (v, lbl) -> val c = chip(lbl); ordinalChips.add(v to c); ordinalFlow.addView(c) }
        monthPanel.addView(ordinalFlow)
        val weekDayFlow = FlowLayout(this)
        val weekDayChips = mutableListOf<Pair<Int, TextView>>()
        listOf(Calendar.MONDAY to "Senin", Calendar.TUESDAY to "Selasa", Calendar.WEDNESDAY to "Rabu",
            Calendar.THURSDAY to "Kamis", Calendar.FRIDAY to "Jumat", Calendar.SATURDAY to "Sabtu",
            Calendar.SUNDAY to "Minggu").forEach { (v, lbl) ->
            val c = chip(lbl); weekDayChips.add(v to c); weekDayFlow.addView(c)
        }
        monthPanel.addView(weekDayFlow)
        val workdayFlow = FlowLayout(this)
        val workdayChips = mutableListOf<Pair<Boolean, TextView>>()
        listOf(false to "Hari kerja pertama", true to "Hari kerja terakhir").forEach { (v, lbl) ->
            val c = chip(lbl); workdayChips.add(v to c); workdayFlow.addView(c)
        }
        monthPanel.addView(workdayFlow)
        customPanel.addView(monthPanel)

        // Panel tahunan: bulan + berdasarkan tanggal/minggu
        val yearPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        yearPanel.addView(subLabel("Mode tahunan"))
        val yearModeFlow = FlowLayout(this)
        val yearModeChips = mutableListOf<Pair<String, TextView>>()
        listOf("DATE" to "Berdasarkan tanggal", "WEEK" to "Berdasarkan minggu").forEach { (v, lbl) ->
            val c = chip(lbl); yearModeChips.add(v to c); yearModeFlow.addView(c)
        }
        yearPanel.addView(yearModeFlow)
        val yearMonthFlow = FlowLayout(this)
        val yearMonthChips = mutableListOf<Pair<Int, TextView>>()
        listOf("Jan","Feb","Mar","Apr","Mei","Jun","Jul","Agu","Sep","Okt","Nov","Des")
            .forEachIndexed { i, lbl ->
                val c = chip(lbl); yearMonthChips.add(i to c); yearMonthFlow.addView(c)
            }
        yearPanel.addView(yearMonthFlow)
        val yearDateFlow = FlowLayout(this)
        val yearDateChips = mutableListOf<Pair<Int, TextView>>()
        (1..31).forEach { d ->
            val c = chip(d.toString()); yearDateChips.add(d to c); yearDateFlow.addView(c)
        }
        yearPanel.addView(yearDateFlow)
        val yearOrdinalFlow = FlowLayout(this)
        val yearOrdinalChips = mutableListOf<Pair<Int, TextView>>()
        listOf(1 to "Pertama", 2 to "Kedua", 3 to "Ketiga", 4 to "Keempat", 5 to "Kelima")
            .forEach { (v, lbl) -> val c = chip(lbl); yearOrdinalChips.add(v to c); yearOrdinalFlow.addView(c) }
        yearPanel.addView(yearOrdinalFlow)
        val yearWeekDayFlow = FlowLayout(this)
        val yearWeekDayChips = mutableListOf<Pair<Int, TextView>>()
        listOf(Calendar.MONDAY to "Senin", Calendar.TUESDAY to "Selasa", Calendar.WEDNESDAY to "Rabu",
            Calendar.THURSDAY to "Kamis", Calendar.FRIDAY to "Jumat", Calendar.SATURDAY to "Sabtu",
            Calendar.SUNDAY to "Minggu").forEach { (v, lbl) ->
            val c = chip(lbl); yearWeekDayChips.add(v to c); yearWeekDayFlow.addView(c)
        }
        yearPanel.addView(yearWeekDayFlow)
        customPanel.addView(yearPanel)

        // Panel tanggal tertentu: kalender multi-pilih
        val selectedPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val selHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        }
        val selMonthTv = TextView(this).apply { TerminalTheme.styleText(this, palette.fg, 12f, true) }
        selHead.addView(selMonthTv.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val selPrev = chip("<"); val selNext = chip(">")
        selHead.addView(selPrev); selHead.addView(selNext)
        selectedPanel.addView(selHead)
        val selGrid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        selectedPanel.addView(selGrid)
        val selCountTv = TextView(this).apply {
            setPadding(0, dp(6), 0, 0); TerminalTheme.styleText(this, palette.fgMuted, 11f)
        }
        selectedPanel.addView(selCountTv)
        customPanel.addView(selectedPanel)

        customPanel.addView(repSummary)
        jadwalBox.addView(customPanel)

        fun refreshSelGrid() {
            val names = listOf("Januari","Februari","Maret","April","Mei","Juni","Juli",
                "Agustus","September","Oktober","November","Desember")
            selMonthTv.text = "${names[selCalMonth]} $selCalYear"
            selGrid.removeAllViews()
            val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            listOf("Sen","Sel","Rab","Kam","Jum","Sab","Min").forEach { d ->
                head.addView(TextView(this).apply {
                    text = d; gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    TerminalTheme.styleText(this, palette.amber, 10f, true)
                })
            }
            selGrid.addView(head)
            val first = Calendar.getInstance().apply {
                set(selCalYear, selCalMonth, 1, 0, 0, 0); set(Calendar.MILLISECOND, 0)
            }
            val lead = (first.get(Calendar.DAY_OF_WEEK) + 5) % 7
            val maxDay = first.getActualMaximum(Calendar.DAY_OF_MONTH)
            val today = dayStart(System.currentTimeMillis())
            var day = 1
            while (day <= maxDay) {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                for (col in 0..6) {
                    if ((day == 1 && col < lead) || day > maxDay) {
                        row.addView(TextView(this).apply {
                            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
                        })
                    } else {
                        val d = day
                        val ms = Calendar.getInstance().apply {
                            set(selCalYear, selCalMonth, d, 0, 0, 0); set(Calendar.MILLISECOND, 0)
                        }.timeInMillis
                        val past = ms < today
                        val cell = TextView(this).apply {
                            text = d.toString(); gravity = Gravity.CENTER
                            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
                                .apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
                            isClickable = !past
                            val active = ms in repeatSelectedDates
                            TerminalTheme.styleText(this,
                                if (past) palette.fgMuted else if (active) palette.onAccent else palette.fg,
                                11f, active)
                            TerminalTheme.applySharpBorder(this,
                                if (active) palette.accent else palette.surface,
                                if (active) palette.accent else palette.border)
                            if (!past) setOnClickListener {
                                if (ms in repeatSelectedDates) repeatSelectedDates.remove(ms)
                                else repeatSelectedDates.add(ms)
                                refreshSelGrid(); refreshRepSummary()
                            }
                        }
                        row.addView(cell); day++
                    }
                }
                selGrid.addView(row)
            }
            selCountTv.text = "${repeatSelectedDates.size} telah dipilih"
        }
        selPrev.setOnClickListener {
            selCalMonth--; if (selCalMonth < 0) { selCalMonth = 11; selCalYear-- }
            refreshSelGrid()
        }
        selNext.setOnClickListener {
            selCalMonth++; if (selCalMonth > 11) { selCalMonth = 0; selCalYear++ }
            refreshSelGrid()
        }

        fun refreshUnit() = unitChips.forEach { (u, c) ->
            styleChip(c, u == repeatUnit, 10f)
            c.visibility = if (repeatBasis == RepeatBasis.COMPLETION_DATE && u == RepeatUnit.YEAR)
                View.GONE else View.VISIBLE
        }
        fun refreshBasis() = basisChips.forEach { (v, c) -> styleChip(c, v == repeatBasis, 10f) }
        fun refreshDays() = dayChips.forEach { (v, c) -> styleChip(c, v in repeatDays) }
        fun refreshCustomVisibility() {
            val due = repeatBasis == RepeatBasis.DUE_DATE
            val completion = repeatBasis == RepeatBasis.COMPLETION_DATE
            val selected = repeatBasis == RepeatBasis.SELECTED_DATE
            freqLabel.visibility = if (selected) View.GONE else View.VISIBLE
            intervalRow.visibility = if (selected) View.GONE else View.VISIBLE
            dayLabel.visibility = if (due && repeatUnit == RepeatUnit.WEEK) View.VISIBLE else View.GONE
            dayFlow.visibility = dayLabel.visibility
            monthPanel.visibility = if (due && repeatUnit == RepeatUnit.MONTH) View.VISIBLE else View.GONE
            monthDateFlow.visibility = if (repeatMonthMode == "DATE") View.VISIBLE else View.GONE
            ordinalFlow.visibility = if (repeatMonthMode == "WEEK") View.VISIBLE else View.GONE
            weekDayFlow.visibility = ordinalFlow.visibility
            workdayFlow.visibility = if (repeatMonthMode == "WORKDAY") View.VISIBLE else View.GONE
            yearPanel.visibility = if (due && repeatUnit == RepeatUnit.YEAR) View.VISIBLE else View.GONE
            yearDateFlow.visibility = if (repeatYearMode == "DATE") View.VISIBLE else View.GONE
            yearOrdinalFlow.visibility = if (repeatYearMode == "WEEK") View.VISIBLE else View.GONE
            yearWeekDayFlow.visibility = yearOrdinalFlow.visibility
            selectedPanel.visibility = if (selected) View.VISIBLE else View.GONE
            skipBox.visibility = if ((due && (repeatUnit == RepeatUnit.DAY ||
                    (repeatUnit == RepeatUnit.MONTH && repeatMonthMode == "DATE"))) || completion)
                View.VISIBLE else View.GONE
            monthModeChips.forEach { (v, c) -> styleChip(c, v == repeatMonthMode, 10f) }
            monthDateChips.forEach { (v, c) -> styleChip(c, v == repeatMonthDay, 10f) }
            ordinalChips.forEach { (v, c) -> styleChip(c, v == repeatWeekOrdinal, 10f) }
            weekDayChips.forEach { (v, c) -> styleChip(c, v == repeatWeekDay, 10f) }
            workdayChips.forEach { (v, c) -> styleChip(c, v == repeatWorkdayLast, 10f) }
            yearModeChips.forEach { (v, c) -> styleChip(c, v == repeatYearMode, 10f) }
            yearMonthChips.forEach { (v, c) -> styleChip(c, v == repeatYearMonth, 10f) }
            yearDateChips.forEach { (v, c) -> styleChip(c, v == repeatMonthDay, 10f) }
            yearOrdinalChips.forEach { (v, c) -> styleChip(c, v == repeatWeekOrdinal, 10f) }
            yearWeekDayChips.forEach { (v, c) -> styleChip(c, v == repeatWeekDay, 10f) }
            if (selected) refreshSelGrid()
            refreshRepSummary()
        }
        fun refreshRep() {
            repChips.forEach { (mode, c) -> styleChip(c, mode == repeatMode) }
            customPanel.visibility = if (repeatMode == "kustom") View.VISIBLE else View.GONE
            refreshCustomVisibility()
        }
        basisChips.forEach { (v, c) -> c.setOnClickListener {
            repeatBasis = v
            if (v == RepeatBasis.COMPLETION_DATE && repeatUnit == RepeatUnit.YEAR) repeatUnit = RepeatUnit.MONTH
            if (v == RepeatBasis.SELECTED_DATE && repeatSelectedDates.isEmpty())
                repeatSelectedDates.add(dayStart(selectedDateMillis))
            refreshBasis(); refreshUnit(); refreshCustomVisibility()
        } }
        unitChips.forEach { (u, c) -> c.setOnClickListener {
            repeatUnit = u
            val cal = Calendar.getInstance().apply { timeInMillis = selectedDateMillis }
            if (u == RepeatUnit.WEEK && repeatDays.isEmpty()) repeatDays.add(cal.get(Calendar.DAY_OF_WEEK))
            if (u == RepeatUnit.MONTH && repeatMonthDay == 0) repeatMonthDay = cal.get(Calendar.DAY_OF_MONTH)
            if (u == RepeatUnit.YEAR) {
                if (repeatYearMonth < 0) repeatYearMonth = cal.get(Calendar.MONTH)
                if (repeatMonthDay == 0) repeatMonthDay = cal.get(Calendar.DAY_OF_MONTH)
            }
            refreshUnit(); refreshDays(); refreshCustomVisibility()
        } }
        dayChips.forEach { (v, c) ->
            c.setOnClickListener {
                if (v in repeatDays) { if (repeatDays.size > 1) repeatDays.remove(v) } else repeatDays.add(v)
                refreshDays(); refreshRepSummary()
            }
        }
        monthModeChips.forEach { (v, c) -> c.setOnClickListener { repeatMonthMode = v; refreshCustomVisibility() } }
        monthDateChips.forEach { (v, c) -> c.setOnClickListener { repeatMonthDay = v; refreshCustomVisibility() } }
        ordinalChips.forEach { (v, c) -> c.setOnClickListener { repeatWeekOrdinal = v; refreshCustomVisibility() } }
        weekDayChips.forEach { (v, c) -> c.setOnClickListener { repeatWeekDay = v; refreshCustomVisibility() } }
        workdayChips.forEach { (v, c) -> c.setOnClickListener { repeatWorkdayLast = v; refreshCustomVisibility() } }
        yearModeChips.forEach { (v, c) -> c.setOnClickListener { repeatYearMode = v; refreshCustomVisibility() } }
        yearMonthChips.forEach { (v, c) -> c.setOnClickListener { repeatYearMonth = v; refreshCustomVisibility() } }
        yearDateChips.forEach { (v, c) -> c.setOnClickListener { repeatMonthDay = v; refreshCustomVisibility() } }
        yearOrdinalChips.forEach { (v, c) -> c.setOnClickListener { repeatWeekOrdinal = v; refreshCustomVisibility() } }
        yearWeekDayChips.forEach { (v, c) -> c.setOnClickListener { repeatWeekDay = v; refreshCustomVisibility() } }
        etInterval.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                repeatInterval = (s?.toString()?.toIntOrNull() ?: 1).coerceIn(1, 365)
                refreshRepSummary()
            }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        repChips.forEach { (mode, c) ->
            c.setOnClickListener {
                repeatMode = mode
                when (mode) {
                    "tidak" -> { repeatUnit = RepeatUnit.NONE; repeatBasis = RepeatBasis.DUE_DATE }
                    "harian" -> { repeatUnit = RepeatUnit.DAY; repeatInterval = 1; repeatDays.clear(); repeatBasis = RepeatBasis.DUE_DATE; repeatSkipWeekend = false }
                    "mingguan" -> { repeatUnit = RepeatUnit.WEEK; repeatInterval = 1; repeatDays.clear(); repeatBasis = RepeatBasis.DUE_DATE }
                    "bulanan" -> { repeatUnit = RepeatUnit.MONTH; repeatInterval = 1; repeatDays.clear(); repeatBasis = RepeatBasis.DUE_DATE; repeatMonthMode = "DATE"; repeatMonthDay = 0 }
                    "tahunan" -> { repeatUnit = RepeatUnit.YEAR; repeatInterval = 1; repeatDays.clear(); repeatBasis = RepeatBasis.DUE_DATE; repeatYearMode = "DATE"; repeatYearMonth = -1; repeatMonthDay = 0 }
                    "kerja" -> {
                        repeatUnit = RepeatUnit.DAY; repeatInterval = 1; repeatBasis = RepeatBasis.DUE_DATE
                        repeatDays.clear()
                        repeatDays.addAll(listOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY,
                            Calendar.THURSDAY, Calendar.FRIDAY))
                    }
                    "kustom" -> if (repeatUnit == RepeatUnit.NONE) repeatUnit = RepeatUnit.WEEK
                }
                etInterval.setText(repeatInterval.toString())
                refreshUnit(); refreshBasis(); refreshDays(); refreshRep()
            }
        }
        refreshUnit(); refreshBasis(); refreshDays(); refreshRep()

        // Catatan
        val notesLabel = label("--CATATAN")
        root.addView(notesLabel)
        jumpTargets["catatan"] = notesLabel
        val etNotes = input("cth. Bawa buku catatan + pulpen", editingTask?.notes ?: "", 11.5f).apply {
            minLines = 2
            gravity = Gravity.TOP
        }
        root.addView(etNotes)

        // Subtask: tombol dashed "+ tambah subtask" (mockup), input inline muncul saat ditekan
        val subLabel = label("--SUBTASK")
        root.addView(subLabel)
        jumpTargets["subtask"] = subLabel
        val subContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(subContainer)
        fun renderSubtasks() {
            subContainer.removeAllViews()
            subtasks.forEachIndexed { idx, st ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(3), 0, dp(3))
                }
                val tv = TextView(this).apply {
                    text = "└─ " + (if (st.isDone) "[x] " else "[ ] ") + st.title
                    includeFontPadding = false
                    isClickable = true
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    TerminalTheme.styleText(this, if (st.isDone) palette.fgMuted else palette.amber, 11f)
                    if (st.isDone) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                    setOnClickListener { subtasks[idx] = st.copy(isDone = !st.isDone); renderSubtasks() }
                }
                val del = chip("×")
                TerminalTheme.styleText(del, palette.danger, 12f, true)
                TerminalTheme.applySharpBorder(del, palette.surface, palette.border)
                del.setOnClickListener { subtasks.removeAt(idx); renderSubtasks() }
                row.addView(tv); row.addView(del)
                subContainer.addView(row)
            }
        }
        renderSubtasks()
        val btnAddSub = TextView(this).apply {
            text = "+ tambah subtask"
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(6), 0, 0) }
            TerminalTheme.styleText(this, palette.accent, 11.5f, true)
            background = dashedBg()
            isClickable = true
        }
        // Satu editor subtask saja yang boleh terbuka. Klik "+ tambah subtask"
        // saat editor masih terbuka = simpan yang sekarang, baru buka berikutnya.
        // Tanpa ini, klik kedua menumpuk editor dan editor lama kehilangan fokus
        // di tengah requestFocus editor baru -> commit-nya me-render ulang
        // subContainer dan membuang baris yang sedang mengambil fokus (force close).
        var subEditorOpen = false
        var commitOpenSub: (() -> Unit)? = null
        btnAddSub.setOnClickListener {
            if (subEditorOpen) commitOpenSub?.invoke()
            if (subEditorOpen) return@setOnClickListener
            subEditorOpen = true
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            var committed = false
            val et = input("tulis subtask, enter buat simpan", "", 11f).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { rightMargin = dp(6) }
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                isSingleLine = true
            }
            fun commit() {
                if (committed) return
                committed = true
                subEditorOpen = false
                commitOpenSub = null
                // Lepas listener + fokus dulu sebelum barisnya dibuang render,
                // supaya tidak ada callback fokus yang jalan di view yang sudah lepas.
                et.onFocusChangeListener = null
                et.clearFocus()
                val t = et.text.toString().trim()
                if (t.isNotEmpty()) subtasks.add(SubTask(title = t))
                renderSubtasks()
            }
            commitOpenSub = { commit() }
            et.setOnEditorActionListener { _, actionId, _ ->
                // post: jangan buang EditText di tengah aksi IME.
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) { et.post { commit() }; true } else false
            }
            et.setOnFocusChangeListener { _, has ->
                TerminalTheme.applySharpBorder(et, palette.surface, if (has) palette.accent else palette.border)
                // post: jangan render ulang di tengah perubahan fokus. Kalau fokus
                // hilang karena klik "+ tambah subtask", handler tombol sudah
                // commit duluan secara sinkron, jadi post ini tinggal no-op.
                if (!has) et.post { commit() }
            }
            val cancel = chip("×")
            TerminalTheme.styleText(cancel, palette.danger, 12f, true)
            TerminalTheme.applySharpBorder(cancel, palette.surface, palette.border)
            cancel.setOnClickListener {
                committed = true
                subEditorOpen = false
                commitOpenSub = null
                et.onFocusChangeListener = null
                et.clearFocus()
                renderSubtasks()
            }
            row.addView(et); row.addView(cancel)
            subContainer.addView(row)
            et.requestFocus()
        }
        root.addView(btnAddSub)

        // Simpan: tombol hijau penuh "$ Tambah Task" / "$ Update Task" (mockup)
        val btnSave = TextView(this).apply {
            text = if (editingTask == null) "$ Tambah Task" else "$ Update Task"
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(0, dp(12), 0, dp(12))
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
            TerminalTheme.styleText(this, palette.onAccent, 13f, true)
            TerminalTheme.applySharpBorder(this, palette.accent, palette.accent)
            setOnClickListener {
                val title = etTitle.text.toString().trim()
                if (title.isEmpty()) {
                    android.widget.Toast.makeText(this@TaskFormActivity,
                        "ERR: judul task belum diisi", android.widget.Toast.LENGTH_SHORT).show()
                    etTitle.requestFocus()
                    return@setOnClickListener
                }
                // Subtask yang masih diketik di editor inline belum masuk list;
                // simpan dulu, kalau tidak subtask terakhir hilang saat save.
                if (subEditorOpen) commitOpenSub?.invoke()
                if (repeatMode == "kustom") {
                    repeatInterval = (etInterval.text.toString().toIntOrNull() ?: 1).coerceIn(1, 365)
                    when (repeatBasis) {
                        RepeatBasis.SELECTED_DATE -> {
                            repeatUnit = RepeatUnit.DAY; repeatInterval = 1; repeatDays.clear()
                            if (repeatSelectedDates.isEmpty())
                                repeatSelectedDates.add(dayStart(selectedDateMillis))
                        }
                        RepeatBasis.COMPLETION_DATE -> {
                            if (repeatUnit == RepeatUnit.YEAR || repeatUnit == RepeatUnit.NONE)
                                repeatUnit = RepeatUnit.DAY
                            repeatDays.clear()
                        }
                        RepeatBasis.DUE_DATE -> {
                            if (repeatUnit == RepeatUnit.NONE) repeatUnit = RepeatUnit.WEEK
                            if (repeatUnit != RepeatUnit.WEEK) repeatDays.clear()
                            if (repeatUnit == RepeatUnit.WEEK && repeatDays.isEmpty())
                                repeatDays.add(Calendar.getInstance().apply {
                                    timeInMillis = selectedDateMillis
                                }.get(Calendar.DAY_OF_WEEK))
                        }
                    }
                }
                if (remCustom) computeCustomRem()
                val duration = when {
                    noDate -> 0
                    durTouched -> durDays * 1440
                    else -> editingTask?.durationMinutes ?: 0
                }
                val task = (editingTask ?: TaskItem(title = title)).copy(
                    title = title,
                    categoryCode = selectedCat,
                    tags = TaskItem.parseTags(etTags.text.toString()),
                    dateMillis = when {
                        noDate -> 0L
                        repeatMode == "kustom" && repeatBasis == RepeatBasis.SELECTED_DATE ->
                            repeatSelectedDates.minOrNull() ?: dayStart(selectedDateMillis)
                        else -> selectedDateMillis
                    },
                    durationMinutes = duration,
                    timeHour = selectedHour,
                    timeMinute = selectedMinute,
                    priority = priority,
                    pinned = pinnedOn,
                    reminderMinutes = reminderMinutes,
                    reminderEnabled = !noDate && reminderMinutes >= 0,
                    constantReminder = !noDate && constantOn,
                    repeatUnit = repeatUnit,
                    repeatInterval = repeatInterval,
                    repeatBasis = repeatBasis,
                    repeatDays = repeatDays.toList(),
                    repeatSkipWeekend = repeatSkipWeekend,
                    repeatMonthMode = repeatMonthMode,
                    repeatMonthDay = repeatMonthDay,
                    repeatWeekOrdinal = repeatWeekOrdinal,
                    repeatWeekDay = repeatWeekDay,
                    repeatWorkdayLast = repeatWorkdayLast,
                    repeatYearMonth = repeatYearMonth,
                    repeatYearMode = repeatYearMode,
                    repeatSelectedDates = repeatSelectedDates.sorted(),
                    notes = etNotes.text.toString().trim(),
                    subtasks = subtasks.toList()
                )
                repo.upsertTask(task)
                AlarmScheduler.schedule(this@TaskFormActivity, task)
                runCatching { repo.triggerBackup(if (editingTask == null) "save" else "edit", title) }
                finish()
            }
        }
        root.addView(btnSave)

        if (editingTask != null) {
            val btnDelete = TextView(this).apply {
                text = "hapus task ini"
                gravity = Gravity.CENTER
                includeFontPadding = false
                setPadding(0, dp(8), 0, dp(8))
                isClickable = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
                TerminalTheme.styleText(this, palette.danger, 11.5f, true)
                TerminalTheme.applySharpBorder(this, palette.surface, palette.danger)
                setOnClickListener {
                    android.app.AlertDialog.Builder(this@TaskFormActivity)
                        .setTitle("rm task ini?")
                        .setMessage("${editingTask!!.title} — tidak bisa dibatalkan.")
                        .setPositiveButton("ya, hapus") { _, _ ->
                            AlarmScheduler.cancel(this@TaskFormActivity, editingTask!!)
                            repo.deleteTask(editingTask!!.id)
                            runCatching { repo.triggerBackup("del", editingTask!!.title) }
                            finish()
                        }
                        .setNegativeButton("batal", null).show()
                }
            }
            root.addView(btnDelete)
        }

        // Tekan lama di popup tanggal TickTick: edit full langsung
        // melompat ke bagian terkait (tanggal/pengingat/ulangi/...).
        intent.getStringExtra("jump_section")?.let { section ->
            jumpTargets[section]?.let { target -> scroll.post { scrollTo(target) } }
        }
    }
}
