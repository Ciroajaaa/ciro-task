package com.ciro.alarm.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ciro.alarm.data.RepeatBasis
import com.ciro.alarm.data.RepeatUnit
import com.ciro.alarm.data.SubTask
import com.ciro.alarm.data.TaskItem
import com.ciro.alarm.data.TaskRepository
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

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
    private var reminderMinutes = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = TaskRepository(this)
        palette = TerminalTheme.palette(repo.getThemeMode())

        val taskId = intent.getStringExtra("task_id")
        editingTask = if (taskId != null) repo.getTasks().find { it.id == taskId } else null
        editingTask?.let {
            selectedCat = it.categoryCode
            selectedDateMillis = it.dateMillis
            selectedHour = it.timeHour
            selectedMinute = it.timeMinute
            repeatUnit = it.repeatUnit
            repeatBasis = it.repeatBasis
            repeatInterval = it.repeatInterval
            repeatDays.addAll(it.repeatDays)
            subtasks.addAll(it.subtasks)
            priority = it.priority
            reminderMinutes = it.reminderMinutes
        }

        val scroll = ScrollView(this).apply { setBackgroundColor(palette.bg) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 28, 28, 28)
        }
        scroll.addView(root)
        setContentView(scroll)

        val header = TextView(this).apply {
            text = if (editingTask == null) "$ nano task_baru.txt" else "$ nano task_edit.txt"
            setPadding(0, 0, 0, 16)
        }
        TerminalTheme.styleText(header, palette.accent, 14f, true)
        root.addView(header)

        val etTitle = EditText(this).apply {
            hint = "--JUDUL TASK"
            setText(editingTask?.title ?: "")
            setPadding(16, 12, 16, 12)
        }
        TerminalTheme.styleText(etTitle, palette.fg, 13f)
        etTitle.setHintTextColor(palette.fgMuted)
        TerminalTheme.applySharpBorder(etTitle, palette.surface, palette.border)
        root.addView(etTitle)

        // Category short codes
        val catLabel = TextView(this).apply { text = "\n--KATEGORI"; setPadding(0, 8, 0, 6) }
        TerminalTheme.styleText(catLabel, palette.fgMuted, 11f, true)
        root.addView(catLabel)

        val catRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val catButtons = mutableListOf<Pair<String, Button>>()
        repo.getCategories().forEach { cat ->
            val b = Button(this).apply {
                text = cat.code
                setPadding(16, 6, 16, 6)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 8, 0) }
            }
            catButtons.add(cat.code to b)
            catRow.addView(b)
        }
        fun refreshCatButtons() {
            catButtons.forEach { (code, b) ->
                val active = code == selectedCat
                TerminalTheme.styleText(b, if (active) palette.accent else palette.fg, 11f, active)
                TerminalTheme.applySharpBorder(b, if (active) palette.accentSoft else palette.surface, if (active) palette.accent else palette.border)
            }
        }
        catButtons.forEach { (code, b) ->
            b.setOnClickListener { selectedCat = code; refreshCatButtons() }
        }
        refreshCatButtons()
        root.addView(HorizontalScrollView(this).apply { addView(catRow) })

        // Prioritas
        val prioLabel = TextView(this).apply { text = "\n--PRIORITAS"; setPadding(0, 8, 0, 6) }
        TerminalTheme.styleText(prioLabel, palette.fgMuted, 11f, true)
        root.addView(prioLabel)
        val prioRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val prioBtns = mutableListOf<Pair<Int, Button>>()
        listOf(0 to "— Tanpa", 1 to "<< Rendah", 2 to ">> Sedang", 3 to "!>> Tinggi").forEach { (v, lbl) ->
            val b = Button(this).apply {
                text = lbl; setPadding(14, 4, 14, 4)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 6, 0) }
            }
            prioBtns.add(v to b); prioRow.addView(b)
        }
        fun refreshPrio() = prioBtns.forEach { (v, b) ->
            val active = v == priority
            TerminalTheme.styleText(b, if (active) palette.accent else palette.fg, 10f, active)
            TerminalTheme.applySharpBorder(b, if (active) palette.accentSoft else palette.surface,
                if (active) palette.accent else palette.border)
        }
        prioBtns.forEach { (v, b) -> b.setOnClickListener { priority = v; refreshPrio() } }
        refreshPrio()
        root.addView(HorizontalScrollView(this).apply { addView(prioRow) })

        val jump = TextView(this).apply {
            text = "\n>> tanggal   >> pengingat   >> ulangi   >> catatan   >> subtask"
        }
        TerminalTheme.styleText(jump, palette.amber, 10f, true)
        root.addView(jump)

        // Date, Time, Duration
        val dtRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 16, 0, 8)
        }
        val btnDate = Button(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, 8, 0) }
        }
        val btnTime = Button(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        fun refreshDateTimeButtons() {
            btnDate.text = "TGL: " + SimpleDateFormat("dd/MM/yy", Locale.getDefault()).format(Date(selectedDateMillis))
            btnTime.text = if (selectedHour >= 0) String.format(Locale.getDefault(), "JAM: %02d:%02d", selectedHour, selectedMinute) else "JAM: --:--"
            TerminalTheme.styleText(btnDate, palette.fg, 11f)
            TerminalTheme.applySharpBorder(btnDate, palette.surface, palette.border)
            TerminalTheme.styleText(btnTime, palette.fg, 11f)
            TerminalTheme.applySharpBorder(btnTime, palette.surface, palette.border)
        }
        refreshDateTimeButtons()
        btnDate.setOnClickListener {
            val c = Calendar.getInstance().apply { timeInMillis = selectedDateMillis }
            DatePickerDialog(this, { _, y, m, d ->
                c.set(y, m, d)
                selectedDateMillis = c.timeInMillis
                refreshDateTimeButtons()
            }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
        }
        btnTime.setOnClickListener {
            val h = if (selectedHour >= 0) selectedHour else 9
            val m = if (selectedMinute >= 0) selectedMinute else 0
            TimePickerDialog(this, { _, hh, mm ->
                selectedHour = hh
                selectedMinute = mm
                refreshDateTimeButtons()
            }, h, m, true).show()
        }
        dtRow.addView(btnDate)
        dtRow.addView(btnTime)
        root.addView(dtRow)

        val etDuration = EditText(this).apply {
            hint = "Durasi (menit, opsional)"
            setText(if ((editingTask?.durationMinutes ?: 0) > 0) editingTask!!.durationMinutes.toString() else "")
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setPadding(16, 10, 16, 10)
        }
        TerminalTheme.styleText(etDuration, palette.fg, 12f)
        etDuration.setHintTextColor(palette.fgMuted)
        TerminalTheme.applySharpBorder(etDuration, palette.surface, palette.border)
        root.addView(etDuration)

        // Pengingat
        val remLabel = TextView(this).apply { text = "\n--PENGINGAT"; setPadding(0, 8, 0, 6) }
        TerminalTheme.styleText(remLabel, palette.fgMuted, 11f, true)
        root.addView(remLabel)
        val remRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val remBtns = mutableListOf<Pair<Int, Button>>()
        listOf(-1 to "Tidak ada", 0 to "Tepat waktu", 5 to "5m", 30 to "30m", 60 to "1 jam", 1440 to "1 hari").forEach { (v, lbl) ->
            val b = Button(this).apply {
                text = lbl; setPadding(12, 4, 12, 4)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 6, 0) }
            }
            remBtns.add(v to b); remRow.addView(b)
        }
        fun refreshRem() = remBtns.forEach { (v, b) ->
            val active = v == reminderMinutes
            TerminalTheme.styleText(b, if (active) palette.accent else palette.fg, 10f, active)
            TerminalTheme.applySharpBorder(b, if (active) palette.accentSoft else palette.surface,
                if (active) palette.accent else palette.border)
        }
        remBtns.forEach { (v, b) -> b.setOnClickListener { reminderMinutes = v; refreshRem() } }
        refreshRem()
        root.addView(HorizontalScrollView(this).apply { addView(remRow) })

        // Reminder + Constant
        val cbReminder = CheckBox(this).apply {
            text = "Aktifkan Pengingat / Alarm"
            isChecked = editingTask?.reminderEnabled ?: false
        }
        TerminalTheme.styleText(cbReminder, palette.fg, 12f)
        val cbConstant = CheckBox(this).apply {
            text = "Pengingat Konstan (Gratis, bunyi terus)"
            isChecked = editingTask?.constantReminder ?: false
        }
        TerminalTheme.styleText(cbConstant, palette.fg, 12f)
        root.addView(cbReminder)
        root.addView(cbConstant)

        // Repeat Preset + Custom
        val repLabel = TextView(this).apply { text = "\n--ULANGI"; setPadding(0, 8, 0, 6) }
        TerminalTheme.styleText(repLabel, palette.fgMuted, 11f, true)
        root.addView(repLabel)

        val repRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val repBtns = mutableListOf<Pair<RepeatUnit, Button>>()
        RepeatUnit.values().forEach { u ->
            val b = Button(this).apply {
                text = u.name
                setPadding(12, 4, 12, 4)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 6, 0) }
            }
            repBtns.add(u to b)
            repRow.addView(b)
        }
        fun refreshRepBtns() {
            repBtns.forEach { (u, b) ->
                val active = u == repeatUnit
                TerminalTheme.styleText(b, if (active) palette.accent else palette.fg, 10f, active)
                TerminalTheme.applySharpBorder(b, if (active) palette.accentSoft else palette.surface, if (active) palette.accent else palette.border)
            }
        }
        repBtns.forEach { (u, b) -> b.setOnClickListener { repeatUnit = u; refreshRepBtns() } }
        refreshRepBtns()
        root.addView(HorizontalScrollView(this).apply { addView(repRow) })

        val etInterval = EditText(this).apply {
            hint = "Setiap N (default 1)"
            setText(repeatInterval.toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setPadding(16, 10, 16, 10)
        }
        TerminalTheme.styleText(etInterval, palette.fg, 11f)
        etInterval.setHintTextColor(palette.fgMuted)
        TerminalTheme.applySharpBorder(etInterval, palette.surface, palette.border)
        root.addView(etInterval)

        val basisRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 8, 0, 0) }
        val basisBtns = mutableListOf<Pair<RepeatBasis, Button>>()
        listOf(
            RepeatBasis.DUE_DATE to "dari jatuh tempo",
            RepeatBasis.COMPLETION_DATE to "dari selesai",
            RepeatBasis.SELECTED_DATE to "dari dipilih"
        ).forEach { (v, lbl) ->
            val b = Button(this).apply {
                text = lbl; setPadding(10, 4, 10, 4)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 6, 0) }
            }
            basisBtns.add(v to b); basisRow.addView(b)
        }
        fun refreshBasis() = basisBtns.forEach { (v, b) ->
            val active = v == repeatBasis
            TerminalTheme.styleText(b, if (active) palette.accent else palette.fg, 9f, active)
            TerminalTheme.applySharpBorder(b, if (active) palette.accentSoft else palette.surface,
                if (active) palette.accent else palette.border)
        }
        basisBtns.forEach { (v, b) -> b.setOnClickListener { repeatBasis = v; refreshBasis() } }
        refreshBasis()
        root.addView(HorizontalScrollView(this).apply { addView(basisRow) })

        val dayRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 8, 0, 0) }
        val dayBtns = mutableListOf<Pair<Int, Button>>()
        listOf(
            Calendar.MONDAY to "Sen", Calendar.TUESDAY to "Sel", Calendar.WEDNESDAY to "Rab",
            Calendar.THURSDAY to "Kam", Calendar.FRIDAY to "Jum", Calendar.SATURDAY to "Sab",
            Calendar.SUNDAY to "Min"
        ).forEach { (v, lbl) ->
            val b = Button(this).apply {
                text = lbl; setPadding(12, 4, 12, 4)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 6, 0) }
            }
            dayBtns.add(v to b); dayRow.addView(b)
        }
        fun refreshDays() = dayBtns.forEach { (v, b) ->
            val active = v in repeatDays
            TerminalTheme.styleText(b, if (active) palette.accent else palette.fg, 10f, active)
            TerminalTheme.applySharpBorder(b, if (active) palette.accentSoft else palette.surface,
                if (active) palette.accent else palette.border)
        }
        dayBtns.forEach { (v, b) -> b.setOnClickListener {
            if (v in repeatDays) repeatDays.remove(v) else repeatDays.add(v); refreshDays()
        } }
        refreshDays()
        root.addView(HorizontalScrollView(this).apply { addView(dayRow) })

        // Notes
        val etNotes = EditText(this).apply {
            hint = "--CATATAN"
            setText(editingTask?.notes ?: "")
            minLines = 2
            setPadding(16, 10, 16, 10)
        }
        TerminalTheme.styleText(etNotes, palette.fg, 12f)
        etNotes.setHintTextColor(palette.fgMuted)
        TerminalTheme.applySharpBorder(etNotes, palette.surface, palette.border)
        root.addView(etNotes)

        // Dynamic Subtasks
        val subLabel = TextView(this).apply { text = "\n--SUBTASK"; setPadding(0, 8, 0, 6) }
        TerminalTheme.styleText(subLabel, palette.fgMuted, 11f, true)
        root.addView(subLabel)

        val subContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(subContainer)

        fun renderSubtasks() {
            subContainer.removeAllViews()
            subtasks.forEachIndexed { idx, st ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, 4, 0, 4)
                }
                val cb = CheckBox(this).apply {
                    text = st.title
                    isChecked = st.isDone
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setOnCheckedChangeListener { _, checked -> subtasks[idx] = st.copy(isDone = checked) }
                }
                TerminalTheme.styleText(cb, palette.fg, 11f)
                val del = Button(this).apply {
                    text = "[X]"
                    setOnClickListener { subtasks.removeAt(idx); renderSubtasks() }
                }
                TerminalTheme.styleText(del, palette.danger, 10f, true)
                TerminalTheme.applySharpBorder(del, palette.surface, palette.border)
                row.addView(cb)
                row.addView(del)
                subContainer.addView(row)
            }
        }
        renderSubtasks()

        val addSubRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 6, 0, 16) }
        val etSub = EditText(this).apply {
            hint = "Tambah subtask..."
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(0, 0, 8, 0) }
            setPadding(12, 8, 12, 8)
        }
        TerminalTheme.styleText(etSub, palette.fg, 11f)
        etSub.setHintTextColor(palette.fgMuted)
        TerminalTheme.applySharpBorder(etSub, palette.surface, palette.border)
        val btnAddSub = Button(this).apply {
            text = "+ SUB"
            setOnClickListener {
                val t = etSub.text.toString().trim()
                if (t.isNotEmpty()) {
                    subtasks.add(SubTask(title = t))
                    etSub.setText("")
                    renderSubtasks()
                }
            }
        }
        TerminalTheme.styleText(btnAddSub, palette.accent, 11f, true)
        TerminalTheme.applySharpBorder(btnAddSub, palette.surface, palette.border)
        addSubRow.addView(etSub)
        addSubRow.addView(btnAddSub)
        root.addView(addSubRow)

        // Save
        val btnSave = Button(this).apply {
            text = if (editingTask == null) "$ simpan task" else "$ update task"
            setOnClickListener {
                val title = etTitle.text.toString().trim()
                if (title.isEmpty()) return@setOnClickListener
                val task = (editingTask ?: TaskItem(title = title)).copy(
                    title = title,
                    categoryCode = selectedCat,
                    dateMillis = selectedDateMillis,
                    durationMinutes = etDuration.text.toString().toIntOrNull() ?: 0,
                    timeHour = selectedHour,
                    timeMinute = selectedMinute,
                    priority = priority,
                    reminderMinutes = reminderMinutes,
                    reminderEnabled = cbReminder.isChecked || reminderMinutes >= 0,
                    constantReminder = cbConstant.isChecked,
                    repeatUnit = repeatUnit,
                    repeatInterval = etInterval.text.toString().toIntOrNull()?.coerceAtLeast(1) ?: 1,
                    repeatBasis = repeatBasis,
                    repeatDays = repeatDays.toList(),
                    notes = etNotes.text.toString().trim(),
                    subtasks = subtasks.toList()
                )
                repo.upsertTask(task)
                finish()
            }
        }
        TerminalTheme.styleText(btnSave, palette.onAccent, 13f, true)
        TerminalTheme.applySharpBorder(btnSave, palette.accent, palette.border)
        root.addView(btnSave)

        if (editingTask != null) {
            val btnDelete = Button(this).apply {
                text = "$ rm hapus task ini"
                setOnClickListener {
                    android.app.AlertDialog.Builder(this@TaskFormActivity)
                        .setTitle("Hapus task?")
                        .setMessage(editingTask!!.title)
                        .setPositiveButton("ya, hapus") { _, _ ->
                            repo.deleteTask(editingTask!!.id); finish()
                        }
                        .setNegativeButton("batal", null).show()
                }
            }
            TerminalTheme.styleText(btnDelete, palette.danger, 12f, true)
            TerminalTheme.applySharpBorder(btnDelete, palette.surface, palette.danger)
            root.addView(btnDelete)
        }
    }
}
