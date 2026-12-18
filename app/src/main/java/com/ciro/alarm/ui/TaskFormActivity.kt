package com.ciro.alarm.ui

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
        var x = 0
        var y = 0
        var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            measureChild(c, MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), heightMeasureSpec)
            val w = c.measuredWidth
            val h = c.measuredHeight
            if (x > 0 && x + w > maxW) {
                x = 0
                y += rowH + rowGap
                rowH = 0
            }
            x += w + gap
            rowH = maxOf(rowH, h)
        }
        setMeasuredDimension(
            MeasureSpec.getSize(widthMeasureSpec),
            y + rowH + paddingTop + paddingBottom
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxW = r - l - paddingLeft - paddingRight
        var x = paddingLeft
        var y = paddingTop
        var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            if (c.visibility == GONE) continue
            val w = c.measuredWidth
            val h = c.measuredHeight
            if (x > paddingLeft && x - paddingLeft + w > maxW) {
                x = paddingLeft
                y += rowH + rowGap
                rowH = 0
            }
            c.layout(x, y, x + w, y + h)
            x += w + gap
            rowH = maxOf(rowH, h)
        }
    }
}

class TerminalBorderDrawable(
    private val bg: Int,
    private val borderColor: Int,
    private val borderPx: Float,
    private val dash: FloatArray? = null,        // null = solid, isi = putus-putus
    private val underlineColor: Int? = null,     // null = tanpa garis bawah
    private val underlinePx: Float = 0f
) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(canvas: Canvas) {
        val r = RectF(bounds)
        p.style = Paint.Style.FILL; p.color = bg
        canvas.drawRect(r, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = borderPx; p.color = borderColor
        p.pathEffect = dash?.let { DashPathEffect(it, 0f) }
        val h = borderPx / 2f
        canvas.drawRect(h, h, r.right - h, r.bottom - h, p)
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
    private val subtasks = mutableListOf<SubTask>()
    private var priority = 0
    private var quadrant = 0 // 0 otomatis, 1..4 kuadran Eisenhower
    private var pinnedOn = false
    // Tanpa tanggal: tersimpan sebagai dateMillis = 0 (sentinel).
    // selectedDateMillis tetap menyimpan tanggal terakhir yang dipilih,
    // biar mematikan toggle ini mengembalikan tanggal semula.
    private var noDate = false
    // Task baru: default pengingat Tepat waktu (0) dan alarm aktif,
    // biar tidak lupa bunyi. Edit task lama tetap pakai nilai tersimpan.
    private var reminderMinutes = 0
    private var reminderOn = true
    private var constantOn = false
    // mode ulangi tampilan: tidak/harian/mingguan/bulanan/tahunan/kerja/kustom
    private var repeatMode = "tidak"
    private var calYear = 2026
    private var calMonth = 11 // 0-based, Desember

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(text: String): TextView = TextView(this).apply {
        this.text = text
        setPadding(0, dp(9), 0, dp(4))
        TerminalTheme.styleText(this, palette.fgMuted, 10f, true)
    }

    private fun chip(text: String): TextView = TextView(this).apply {
        this.text = text
        gravity = Gravity.CENTER
        includeFontPadding = false
        setPadding(dp(8), dp(4), dp(8), dp(4))
        isClickable = true
        isFocusable = true
    }

    private fun styleChip(tv: TextView, active: Boolean, sizeSp: Float = 10.5f) {
        TerminalTheme.styleText(tv, if (active) palette.accent else palette.fg, sizeSp, active)
        TerminalTheme.applySharpBorder(
            tv,
            palette.surface, // dulu accentSoft kalau aktif, mockup tetap gelap
            if (active) palette.accent else palette.border
        )
    }

    private fun input(hintText: String, value: String = "", sizeSp: Float = 11.5f): EditText =
        EditText(this).apply {
            hint = hintText
            setText(value)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            TerminalTheme.styleText(this, palette.fg, sizeSp)
            setHintTextColor(palette.fgMuted)
            TerminalTheme.applySharpBorder(this, palette.surface, palette.border)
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
            selectedDateMillis = if (it.dateMillis > 0) it.dateMillis
                else System.currentTimeMillis()
            selectedHour = it.timeHour
            selectedMinute = it.timeMinute
            repeatUnit = it.repeatUnit
            repeatBasis = it.repeatBasis
            repeatInterval = it.repeatInterval
            repeatDays.addAll(it.repeatDays)
            subtasks.addAll(it.subtasks)
            priority = it.priority
            quadrant = it.quadrant
            pinnedOn = it.pinned
            reminderMinutes = it.reminderMinutes
            reminderOn = it.reminderEnabled
            constantOn = it.constantReminder
        }
        repeatMode = when {
            repeatUnit == RepeatUnit.NONE -> "tidak"
            repeatUnit == RepeatUnit.DAY && repeatDays.containsAll(
                listOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY)
            ) && repeatInterval == 1 -> "kerja"
            repeatInterval != 1 || repeatDays.isNotEmpty() -> "kustom"
            repeatUnit == RepeatUnit.DAY -> "harian"
            repeatUnit == RepeatUnit.WEEK -> "mingguan"
            repeatUnit == RepeatUnit.MONTH -> "bulanan"
            else -> "tahunan"
        }
        Calendar.getInstance().apply {
            timeInMillis = selectedDateMillis
            calYear = get(Calendar.YEAR)
            calMonth = get(Calendar.MONTH)
        }

        val scroll = ScrollView(this).apply { setBackgroundColor(palette.bg) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(16))
        }
        scroll.addView(root)
        setContentView(scroll)

        fun scrollTo(v: View) = scroll.post { scroll.smoothScrollTo(0, v.top) }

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

        // Kategori: kode singkat, wrap, semua terlihat
        root.addView(label("--KATEGORI"))
        val catFlow = FlowLayout(this)
        val catChips = mutableListOf<Pair<String, TextView>>()
        repo.getCategories().forEach { cat ->
            val c = chip(cat.code)
            catChips.add(cat.code to c)
            catFlow.addView(c)
        }
        fun refreshCat() = catChips.forEach { (code, c) -> styleChip(c, code == selectedCat) }
        catChips.forEach { (code, c) -> c.setOnClickListener { selectedCat = code; refreshCat() } }
        refreshCat()
        root.addView(catFlow)

        // Prioritas
        root.addView(label("--PRIORITAS"))
        val prioFlow = FlowLayout(this)
        val prioChips = mutableListOf<Pair<Int, TextView>>()
        listOf(0 to "— Tanpa", 1 to "« Rendah", 2 to "» Sedang", 3 to "» Tinggi").forEach { (v, lbl) ->
            val c = chip(lbl)
            prioChips.add(v to c)
            prioFlow.addView(c)
        }
        fun refreshPrio() = prioChips.forEach { (v, c) -> styleChip(c, v == priority, 10.5f) }
        prioChips.forEach { (v, c) -> c.setOnClickListener { priority = v; refreshPrio() } }
        refreshPrio()
        root.addView(prioFlow)

        // Ditandai (pin): chip toggle, tampil di seksi Ditandai halaman depan
        root.addView(label("--DITANDAI"))
        val pinFlow = FlowLayout(this)
        val chipPin = chip("📌 Ditandai")
        fun refreshPin() = styleChip(chipPin, pinnedOn, 10.5f)
        chipPin.setOnClickListener { pinnedOn = !pinnedOn; refreshPin() }
        refreshPin()
        pinFlow.addView(chipPin)
        root.addView(pinFlow)

        // Matriks Eisenhower: kuadran manual, atau Otomatis dari
        // prioritas/pin (penting) + kedekatan tanggal (mendesak).
        root.addView(label("--MATRIKS EISENHOWER"))
        val quadFlow = FlowLayout(this)
        val quadChips = mutableListOf<Pair<Int, TextView>>()
        listOf(
            0 to "Otomatis", 1 to "I Urgent+Penting", 2 to "II Penting",
            3 to "III Urgent", 4 to "IV Nanti"
        ).forEach { (v, lbl) ->
            val c = chip(lbl)
            quadChips.add(v to c)
            quadFlow.addView(c)
        }
        fun refreshQuad() = quadChips.forEach { (v, c) -> styleChip(c, v == quadrant, 10.5f) }
        quadChips.forEach { (v, c) -> c.setOnClickListener { quadrant = v; refreshQuad() } }
        refreshQuad()
        root.addView(quadFlow)

        // Chip lompat amber berbingkai, wrap
        val jumpFlow = FlowLayout(this).apply { setPadding(0, dp(12), 0, 0) }
        val jumpTargets = mutableMapOf<String, View>()
        listOf("tanggal", "pengingat", "ulangi", "catatan", "subtask").forEach { name ->
            val c = chip("")
            TerminalTheme.styleText(c, palette.accent, 10.5f, true) // kata = hijau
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

        // Tanggal / Durasi
        val tanggalLabel = label("--TANGGAL")
        jadwalBox.addView(tanggalLabel)
        jumpTargets["tanggal"] = jadwalBox

        val noDateFlow = FlowLayout(this)
        val chipNoDate = chip("tanpa tanggal")
        noDateFlow.addView(chipNoDate)
        jadwalBox.addView(noDateFlow)

        val tabRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val tabTanggal = TextView(this).apply {
            text = "Tanggal"; gravity = Gravity.CENTER; includeFontPadding = false
            setPadding(0, dp(3), 0, dp(3))
                        setLineSpacing(0f, 0.8f); isClickable = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tabDurasi = TextView(this).apply {
            text = "Durasi"; gravity = Gravity.CENTER; includeFontPadding = false
            setPadding(0, dp(3), 0, dp(3))
                        setLineSpacing(0f, 0.8f); isClickable = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        tabRow.addView(tabTanggal)
        tabRow.addView(tabDurasi)
        jadwalBox.addView(tabRow)

        val calContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        jadwalBox.addView(calContainer)

        val durContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }
        val etDuration = input(
            "Durasi (menit, opsional)",
            if ((editingTask?.durationMinutes ?: 0) > 0) editingTask!!.durationMinutes.toString() else "",
            11.5f
        ).apply { inputType = android.text.InputType.TYPE_CLASS_NUMBER }
        durContainer.addView(etDuration)
        val durFlow = FlowLayout(this).apply { setPadding(0, dp(8), 0, 0) }
        listOf(1440 to "1 hari", 2880 to "2 hari", 4320 to "3 hari", 10080 to "1 minggu").forEach { (mins, lbl) ->
            val c = chip(lbl)
            styleChip(c, false, 10.5f)
            c.setOnClickListener { etDuration.setText(mins.toString()) }
            durFlow.addView(c)
        }
        durContainer.addView(durFlow)
        jadwalBox.addView(durContainer)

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
        }
        fun refreshNoDate() {
            styleChip(chipNoDate, noDate, 10.5f)
            refreshTabs(durasiTab)
        }
        chipNoDate.setOnClickListener { noDate = !noDate; refreshNoDate() }
        tabTanggal.setOnClickListener { refreshTabs(false) }
        tabDurasi.setOnClickListener { refreshTabs(true) }
        refreshNoDate()

        val monthNames = listOf(
            "Januari", "Februari", "Maret", "April", "Mei", "Juni",
            "Juli", "Agustus", "September", "Oktober", "November", "Desember"
        )
        val dayNames = listOf("Min", "Sen", "Sel", "Rab", "Kam", "Jum", "Sab") // index Calendar-1

        fun renderCalendar() {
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
                val c = chip(sym)
                styleChip(c, false, 10.5f)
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
            val first = Calendar.getInstance().apply {
                set(calYear, calMonth, 1, 0, 0, 0)
                set(Calendar.MILLISECOND, 0)
            }
            // Senin = kolom 0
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
                    val hasTask = Triple(
                        day.get(Calendar.YEAR), day.get(Calendar.MONTH), day.get(Calendar.DAY_OF_MONTH)
                    ) in taskDays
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
                        setPadding(0, dp(3), 0, dp(3))
                        setLineSpacing(0f, 0.8f)
                        isClickable = true
                        layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f)
                            .apply { setMargins(dp(1), dp(1), dp(1), dp(1)) }
                        TerminalTheme.styleText(
                            this,
                            when {
                                isSel -> palette.onAccent
                                inMonth -> palette.fg
                                else -> palette.fgMuted
                            },
                            10.5f, isSel
                        )
                        TerminalTheme.applySharpBorder(
                            this,
                            if (isSel) palette.accent else palette.surface,
                            if (isSel) palette.accent else palette.border
                        )
                        setOnClickListener {
                            val keep = Calendar.getInstance().apply { timeInMillis = selectedDateMillis }
                            day.set(Calendar.HOUR_OF_DAY, keep.get(Calendar.HOUR_OF_DAY))
                            day.set(Calendar.MINUTE, keep.get(Calendar.MINUTE))
                            selectedDateMillis = day.timeInMillis
                            calYear = day.get(Calendar.YEAR)
                            calMonth = day.get(Calendar.MONTH)
                            renderCalendar()
                        }
                    }
                    row.addView(cell)
                }
                calContainer.addView(row)
                // berhenti kalau minggu berikutnya sudah bulan depan semua
                val nextWeekFirst = (start.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, (week + 1) * 7) }
                if (nextWeekFirst.get(Calendar.MONTH) != calMonth &&
                    nextWeekFirst.timeInMillis > first.timeInMillis
                ) break
            }

            calContainer.addView(TextView(this).apply {
                val s = "> Dipilih: ${dayNames[sel.get(Calendar.DAY_OF_WEEK) - 1]}, " +
                    "${sel.get(Calendar.DAY_OF_MONTH)} ${monthNames[sel.get(Calendar.MONTH)].take(3)} ${sel.get(Calendar.YEAR)}"
                text = SpannableStringBuilder(s).apply {
                    setSpan(ForegroundColorSpan(palette.amber), 0, 1, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                setPadding(0, dp(6), 0, 0)
                TerminalTheme.styleText(this, palette.accent, 10.5f, true)
            })
        }
        renderCalendar()

        // Waktu
        jadwalBox.addView(label("--WAKTU"))
        val timeFlow = FlowLayout(this)
        val chipTime = chip("")
        val chipNoTime = chip("tanpa jam")
        fun refreshTime() {
            chipTime.text = if (selectedHour >= 0)
                String.format(Locale.getDefault(), "jam: %02d:%02d", selectedHour, selectedMinute)
            else "jam: --:--"
            styleChip(chipTime, selectedHour >= 0, 10.5f)
            styleChip(chipNoTime, selectedHour < 0, 10.5f)
        }
        chipTime.setOnClickListener {
            TimePickerDialog(this, { _, hh, mm ->
                selectedHour = hh; selectedMinute = mm; refreshTime()
            }, if (selectedHour >= 0) selectedHour else 9, if (selectedMinute >= 0) selectedMinute else 0, true).show()
        }
        chipNoTime.setOnClickListener { selectedHour = -1; selectedMinute = -1; refreshTime() }
        refreshTime()
        timeFlow.addView(chipTime)
        timeFlow.addView(chipNoTime)
        jadwalBox.addView(timeFlow)

        // Pengingat
        val remLabel = label("--PENGINGAT")
        jadwalBox.addView(remLabel)
        jumpTargets["pengingat"] = remLabel
        val remFlow = FlowLayout(this)
        val remChips = mutableListOf<Pair<Int, TextView>>()
        listOf(
            -1 to "Tidak ada", 0 to "Tepat waktu", 5 to "5m",
            30 to "30m", 60 to "1 jam", 1440 to "1 hari"
        ).forEach { (v, lbl) ->
            val c = chip(lbl)
            remChips.add(v to c)
            remFlow.addView(c)
        }
        fun toggleRow(
            text: String, get: () -> Boolean, set: (Boolean) -> Unit
        ): Pair<TextView, () -> Unit> {
            val tv = TextView(this).apply {
                includeFontPadding = false
                setPadding(0, dp(7), 0, dp(2))
                isClickable = true
            }
            fun refresh() {
                tv.text = (if (get()) "[x] " else "[ ] ") + text
                TerminalTheme.styleText(tv, if (get()) palette.accent else palette.fg, 11f, get())
            }
            tv.setOnClickListener { set(!get()); refresh() }
            refresh()
            return tv to ::refresh
        }
        val reminderToggle = toggleRow(
            "Aktifkan pengingat / alarm", { reminderOn }, { reminderOn = it }
        )
        fun refreshRem() = remChips.forEach { (v, c) -> styleChip(c, v == reminderMinutes, 10.5f) }
        remChips.forEach { (v, c) ->
            c.setOnClickListener {
                reminderMinutes = v
                // Chip dan toggle selalu sinkron: Tidak ada = alarm mati,
                // pilihan lain (termasuk Tepat waktu) = alarm aktif.
                reminderOn = v >= 0
                refreshRem()
                reminderToggle.second()
            }
        }
        refreshRem()
        jadwalBox.addView(remFlow)
        jadwalBox.addView(reminderToggle.first)
        jadwalBox.addView(
            toggleRow("Pengingat konstan (gratis, bunyi terus)", { constantOn }, { constantOn = it }).first
        )

        // Ulangi
        val repLabel = label("--ULANGI")
        jadwalBox.addView(repLabel)
        jumpTargets["ulangi"] = repLabel
        val repFlow = FlowLayout(this)
        val repModes = listOf(
            "tidak" to "Tidak ada", "harian" to "Harian", "mingguan" to "Mingguan",
            "bulanan" to "Bulanan", "tahunan" to "Tahunan", "kerja" to "Hari Kerja",
            "kustom" to "Kustom"
        )
        val repChips = mutableListOf<Pair<String, TextView>>()
        repModes.forEach { (mode, lbl) ->
            val c = chip(lbl)
            repChips.add(mode to c)
            repFlow.addView(c)
        }
        jadwalBox.addView(repFlow)

        // Panel kustom
        val customPanel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val intervalRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        intervalRow.addView(TextView(this).apply {
            text = "setiap "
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
            RepeatUnit.DAY to "hari", RepeatUnit.WEEK to "minggu",
            RepeatUnit.MONTH to "bulan", RepeatUnit.YEAR to "tahun"
        ).forEach { (u, lbl) ->
            val c = chip(lbl)
            unitChips.add(u to c)
            unitFlow.addView(c)
        }
        fun refreshUnit() = unitChips.forEach { (u, c) -> styleChip(c, u == repeatUnit, 10f) }
        unitChips.forEach { (u, c) -> c.setOnClickListener { repeatUnit = u; refreshUnit() } }
        refreshUnit()
        intervalRow.addView(unitFlow)
        customPanel.addView(intervalRow)

        val basisFlow = FlowLayout(this).apply { setPadding(0, dp(8), 0, 0) }
        val basisChips = mutableListOf<Pair<RepeatBasis, TextView>>()
        listOf(
            RepeatBasis.DUE_DATE to "dari jatuh tempo",
            RepeatBasis.COMPLETION_DATE to "dari selesai",
            RepeatBasis.SELECTED_DATE to "dari dipilih"
        ).forEach { (v, lbl) ->
            val c = chip(lbl)
            basisChips.add(v to c)
            basisFlow.addView(c)
        }
        fun refreshBasis() = basisChips.forEach { (v, c) -> styleChip(c, v == repeatBasis, 10f) }
        basisChips.forEach { (v, c) -> c.setOnClickListener { repeatBasis = v; refreshBasis() } }
        refreshBasis()
        customPanel.addView(basisFlow)

        val dayFlow = FlowLayout(this).apply { setPadding(0, dp(8), 0, 0) }
        val dayChips = mutableListOf<Pair<Int, TextView>>()
        listOf(
            Calendar.MONDAY to "Sen", Calendar.TUESDAY to "Sel", Calendar.WEDNESDAY to "Rab",
            Calendar.THURSDAY to "Kam", Calendar.FRIDAY to "Jum", Calendar.SATURDAY to "Sab",
            Calendar.SUNDAY to "Min"
        ).forEach { (v, lbl) ->
            val c = chip(lbl)
            dayChips.add(v to c)
            dayFlow.addView(c)
        }
        fun refreshDays() = dayChips.forEach { (v, c) -> styleChip(c, v in repeatDays, 10.5f) }
        dayChips.forEach { (v, c) ->
            c.setOnClickListener {
                if (v in repeatDays) repeatDays.remove(v) else repeatDays.add(v)
                refreshDays()
            }
        }
        refreshDays()
        customPanel.addView(dayFlow)
        jadwalBox.addView(customPanel)

        fun refreshRep() {
            repChips.forEach { (mode, c) -> styleChip(c, mode == repeatMode, 10.5f) }
            customPanel.visibility = if (repeatMode == "kustom") View.VISIBLE else View.GONE
        }
        repChips.forEach { (mode, c) ->
            c.setOnClickListener {
                repeatMode = mode
                when (mode) {
                    "tidak" -> repeatUnit = RepeatUnit.NONE
                    "harian" -> { repeatUnit = RepeatUnit.DAY; repeatInterval = 1; repeatDays.clear() }
                    "mingguan" -> { repeatUnit = RepeatUnit.WEEK; repeatInterval = 1 }
                    "bulanan" -> { repeatUnit = RepeatUnit.MONTH; repeatInterval = 1 }
                    "tahunan" -> { repeatUnit = RepeatUnit.YEAR; repeatInterval = 1 }
                    "kerja" -> {
                        repeatUnit = RepeatUnit.DAY; repeatInterval = 1
                        repeatDays.clear()
                        repeatDays.addAll(
                            listOf(
                                Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY,
                                Calendar.THURSDAY, Calendar.FRIDAY
                            )
                        )
                    }
                    "kustom" -> if (repeatUnit == RepeatUnit.NONE) repeatUnit = RepeatUnit.WEEK
                }
                etInterval.setText(repeatInterval.toString())
                refreshUnit(); refreshDays(); refreshRep()
            }
        }
        refreshRep()

        // Catatan
        val notesLabel = label("--CATATAN")
        root.addView(notesLabel)
        jumpTargets["catatan"] = notesLabel
        val etNotes = input("catatan...", editingTask?.notes ?: "", 11.5f).apply { minLines = 2 }
        root.addView(etNotes)

        // Subtask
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
                    // Subtask oranye/amber seperti mockup; selesai muted + coret.
                    TerminalTheme.styleText(
                        this, if (st.isDone) palette.fgMuted else palette.amber, 11f
                    )
                    if (st.isDone) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                    setOnClickListener {
                        subtasks[idx] = st.copy(isDone = !st.isDone)
                        renderSubtasks()
                    }
                }
                val del = chip("×")
                TerminalTheme.styleText(del, palette.danger, 12f, true)
                TerminalTheme.applySharpBorder(del, palette.surface, palette.border)
                del.setOnClickListener { subtasks.removeAt(idx); renderSubtasks() }
                row.addView(tv)
                row.addView(del)
                subContainer.addView(row)
            }
        }
        renderSubtasks()

        val addSubRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        val etSub = input("tambah subtask...", "", 11f).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { rightMargin = dp(6) }
        }
        val btnAddSub = chip("+ tambah subtask")
        styleChip(btnAddSub, true, 10.5f)
        btnAddSub.setOnClickListener {
            val t = etSub.text.toString().trim()
            if (t.isNotEmpty()) {
                subtasks.add(SubTask(title = t))
                etSub.setText("")
                renderSubtasks()
            }
        }
        addSubRow.addView(etSub)
        addSubRow.addView(btnAddSub)
        root.addView(addSubRow)

        // Simpan: aksen tapi ramping, huruf kecil
        val btnSave = TextView(this).apply {
            text = TerminalTheme.amberDollar(
                if (editingTask == null) "$ simpan task" else "$ update task", palette
            )
            gravity = Gravity.CENTER
            includeFontPadding = false
            setPadding(0, dp(7), 0, dp(7))
            isClickable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
            TerminalTheme.styleText(this, palette.onAccent, 11.5f, true)
            TerminalTheme.applySharpBorder(this, palette.accent, palette.accent)
            setOnClickListener {
                val title = etTitle.text.toString().trim()
                if (title.isEmpty()) return@setOnClickListener
                if (repeatMode == "kustom") {
                    repeatInterval = etInterval.text.toString().toIntOrNull()?.coerceAtLeast(1) ?: 1
                }
                val task = (editingTask ?: TaskItem(title = title)).copy(
                    title = title,
                    categoryCode = selectedCat,
                    dateMillis = if (noDate) 0L else selectedDateMillis,
                    durationMinutes = etDuration.text.toString().toIntOrNull() ?: 0,
                    timeHour = selectedHour,
                    timeMinute = selectedMinute,
                    priority = priority,
                    quadrant = quadrant,
                    pinned = pinnedOn,
                    reminderMinutes = reminderMinutes,
                    // Tanpa tanggal tidak punya jatuh tempo: alarm tidak
                    // boleh ikut tersimpan aktif (AlarmScheduler juga
                    // menolak dateMillis <= 0 sebagai pengaman kedua).
                    reminderEnabled = !noDate && (reminderOn || reminderMinutes >= 0),
                    constantReminder = !noDate && constantOn,
                    repeatUnit = repeatUnit,
                    repeatInterval = repeatInterval,
                    repeatBasis = repeatBasis,
                    repeatDays = repeatDays.toList(),
                    notes = etNotes.text.toString().trim(),
                    subtasks = subtasks.toList()
                )
                repo.upsertTask(task)
                AlarmScheduler.schedule(this@TaskFormActivity, task)
                finish()
            }
        }
        root.addView(btnSave)

        if (editingTask != null) {
            val btnDelete = TextView(this).apply {
                text = TerminalTheme.amberDollar("$ rm hapus task ini", palette)
                gravity = Gravity.CENTER
                includeFontPadding = false
                setPadding(0, dp(7), 0, dp(7))
                isClickable = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
                TerminalTheme.styleText(this, palette.danger, 11f, true)
                TerminalTheme.applySharpBorder(this, palette.surface, palette.danger)
                setOnClickListener {
                    android.app.AlertDialog.Builder(this@TaskFormActivity)
                        .setTitle("Hapus task?")
                        .setMessage(editingTask!!.title)
                        .setPositiveButton("ya, hapus") { _, _ ->
                            AlarmScheduler.cancel(this@TaskFormActivity, editingTask!!); repo.deleteTask(editingTask!!.id); finish()
                        }
                        .setNegativeButton("batal", null).show()
                }
            }
            root.addView(btnDelete)
        }
    }
}
