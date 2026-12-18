package com.ciro.alarm

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ciro.alarm.data.TaskItem
import com.ciro.alarm.data.TaskRepository
import com.ciro.alarm.data.TerminalThemeMode
import com.ciro.alarm.data.deleteCategory
import com.ciro.alarm.ui.TaskAdapter
import com.ciro.alarm.ui.TaskFormActivity
import com.ciro.alarm.ui.TaskRow
import com.ciro.alarm.ui.TerminalPalette
import com.ciro.alarm.ui.TerminalTheme
import com.google.android.material.snackbar.Snackbar
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private lateinit var repo: TaskRepository
    private lateinit var palette: TerminalPalette
    private lateinit var root: LinearLayout
    private lateinit var content: FrameLayout
    private lateinit var topTabs: LinearLayout
    private lateinit var bottomNav: LinearLayout

    private var page = "Tasks"
    private var currentCat = "ALL"
    private var searchQuery = ""
    private var calSelectedDay: Long = startOfDay(System.currentTimeMillis())

    // views halaman Tasks (dibuat ulang tiap renderPage)
    private var adapter: TaskAdapter? = null
    private var chipRow: LinearLayout? = null

    private val pages = listOf("Tasks", "Kalender", "Stats", "Riwayat", "Profil")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = TaskRepository(this)
        intent?.getStringExtra("theme")?.let { t ->
            runCatching { TerminalThemeMode.valueOf(t) }.getOrNull()?.let { repo.setThemeMode(it) }
        }
        buildShell()
        if (intent?.getBooleanExtra("open_form", false) == true) {
            startActivity(Intent(this, TaskFormActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        if (::root.isInitialized) renderAll()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildShell() {
        palette = TerminalTheme.palette(repo.getThemeMode())
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setContentView(root)

        // Header: [~/ct] $ ciro@task:~_        (bell) (theme)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(6))
        }
        val logo = TextView(this).apply {
            text = "~/ct"
            setPadding(dp(7), dp(3), dp(7), dp(3))
        }
        logo.tag = "logo"
        val title = TextView(this).apply {
            text = " \$ ciro@task:~_"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        title.tag = "title"
        val bell = smallBtn("🔔") {
            startActivity(Intent(this, AlarmActivity::class.java))
        }
        val themeBtn = smallBtn("◐") {
            val modes = TerminalThemeMode.values()
            repo.setThemeMode(modes[(repo.getThemeMode().ordinal + 1) % modes.size])
            renderAll()
        }
        header.addView(logo); header.addView(title); header.addView(bell); header.addView(themeBtn)
        root.addView(header)

        // Tab atas horizontal
        topTabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10), dp(2), dp(10), dp(6))
        }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(topTabs)
        })

        content = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(content)

        // Nav bawah ./ Tasks ./ Kalender ...
        bottomNav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(6), dp(6), dp(6), dp(8))
        }
        root.addView(bottomNav)

        renderAll()
    }

    private fun smallBtn(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        minWidth = 0; minimumWidth = 0
        setPadding(dp(10), dp(2), dp(10), dp(2))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(dp(6), 0, 0, 0) }
        setOnClickListener { onClick() }
    }

    private fun styleSmallBtn(b: Button) {
        TerminalTheme.styleText(b, palette.fg, 12f, true)
        TerminalTheme.applySharpBorder(b, palette.surface, palette.border)
    }

    private fun renderAll() {
        palette = TerminalTheme.palette(repo.getThemeMode())
        root.setBackgroundColor(palette.bg)
        // header
        val header = root.getChildAt(0) as LinearLayout
        val logo = header.getChildAt(0) as TextView
        TerminalTheme.styleText(logo, palette.onAccent, 11f, true)
        TerminalTheme.applySharpBorder(logo, palette.accent, palette.accent)
        TerminalTheme.styleText(header.getChildAt(1) as TextView, palette.accent, 13f, true)
        styleSmallBtn(header.getChildAt(2) as Button)
        styleSmallBtn(header.getChildAt(3) as Button)

        renderTabs()
        renderPage()
        renderBottomNav()
    }

    private fun renderTabs() {
        topTabs.removeAllViews()
        pages.forEach { p ->
            val tv = TextView(this).apply {
                text = "> $p"
                setPadding(dp(6), dp(4), dp(14), dp(4))
                setOnClickListener { page = p; renderAll() }
            }
            val active = p == page
            TerminalTheme.styleText(tv, if (active) palette.accent else palette.fgMuted, 12f, active)
            topTabs.addView(tv)
        }
    }

    private fun renderBottomNav() {
        bottomNav.removeAllViews()
        bottomNav.setBackgroundColor(palette.surface)
        pages.forEach { p ->
            val tv = TextView(this).apply {
                text = "./ $p"
                gravity = Gravity.CENTER
                setPadding(dp(2), dp(7), dp(2), dp(7))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { page = p; renderAll() }
            }
            val active = p == page
            TerminalTheme.styleText(tv, if (active) palette.accent else palette.fgMuted, 11f, active)
            if (active) TerminalTheme.applySharpBorder(tv, palette.accentSoft, palette.accent, 1)
            bottomNav.addView(tv)
        }
    }

    private fun renderPage() {
        content.removeAllViews()
        adapter = null; chipRow = null
        when (page) {
            "Tasks" -> content.addView(tasksPage())
            "Kalender" -> content.addView(scrollPage(kalenderPage()))
            "Stats" -> content.addView(scrollPage(statsPage()))
            "Riwayat" -> content.addView(scrollPage(riwayatPage()))
            else -> content.addView(scrollPage(profilPage()))
        }
    }

    private fun scrollPage(inner: LinearLayout): ScrollView = ScrollView(this).apply {
        setBackgroundColor(palette.bg)
        addView(inner)
    }

    private fun pageBox(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(10), dp(4), dp(10), dp(16))
    }

    private fun label(text: String, size: Float = 11f, color: Int = palette.fgMuted, bold: Boolean = true): TextView =
        TextView(this).apply {
            this.text = text
            setPadding(0, dp(10), 0, dp(6))
            TerminalTheme.styleText(this, color, size, bold)
        }

    // ---------- TASKS ----------
    private fun tasksPage(): View {
        val frame = FrameLayout(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(2), dp(10), 0)
        }

        val pathTv = TextView(this).apply {
            text = "\$ ~/tasks --all"
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        TerminalTheme.styleText(pathTv, palette.accent, 12f, true)
        TerminalTheme.applySharpBorder(pathTv, palette.surface, palette.border)
        col.addView(pathTv)

        chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, dp(8))
        }
        col.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        })

        val search = EditText(this).apply {
            hint = "\$ grep task..."
            setText(searchQuery)
            setSelection(searchQuery.length)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                    searchQuery = s?.toString()?.trim() ?: ""
                    refreshTaskRows()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        TerminalTheme.styleText(search, palette.fg, 12f)
        search.setHintTextColor(palette.fgMuted)
        TerminalTheme.applySharpBorder(search, palette.surface, palette.border)
        col.addView(search)

        adapter = TaskAdapter(
            rows = emptyList(), palette = palette,
            categoryName = { code -> repo.getCategories().find { it.code == code }?.name ?: code },
            onToggleDone = { t ->
                repo.upsertTask(t.copy(
                    isDone = !t.isDone,
                    completedAtMillis = if (!t.isDone) System.currentTimeMillis() else 0L
                )); refreshTaskRows(); renderChips()
            },
            onToggleSubtask = { t, subId ->
                repo.upsertTask(t.copy(subtasks = t.subtasks.map {
                    if (it.id == subId) it.copy(isDone = !it.isDone) else it
                })); refreshTaskRows()
            },
            onEditClick = { t ->
                startActivity(Intent(this, TaskFormActivity::class.java).putExtra("task_id", t.id))
            },
            onSwipeComplete = { t ->
                repo.upsertTask(t.copy(isDone = true, completedAtMillis = System.currentTimeMillis()))
                refreshTaskRows(); renderChips()
                Snackbar.make(root, "[x] ${t.title}", Snackbar.LENGTH_SHORT).show()
            },
            onSwipeDelete = { t ->
                repo.deleteTask(t.id); refreshTaskRows(); renderChips()
                Snackbar.make(root, "[rm] ${t.title}", Snackbar.LENGTH_LONG)
                    .setAction("UNDO") { repo.upsertTask(t); refreshTaskRows(); renderChips() }.show()
            },
            onPin = { t -> repo.upsertTask(t.copy(pinned = !t.pinned)); refreshTaskRows() },
            onWontDo = { t -> repo.upsertTask(t.copy(wontDo = true)); refreshTaskRows() }
        )
        val recycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setPadding(0, dp(4), 0, dp(70))
            clipToPadding = false
        }
        col.addView(recycler)
        frame.addView(col)

        val fab = Button(this).apply {
            text = "+\nadd"
            setPadding(dp(14), dp(8), dp(14), dp(8))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.END or Gravity.BOTTOM
            ).apply { setMargins(0, 0, dp(14), dp(14)) }
            setOnClickListener { startActivity(Intent(this@MainActivity, TaskFormActivity::class.java)) }
        }
        TerminalTheme.styleText(fab, palette.onAccent, 13f, true)
        TerminalTheme.applySharpBorder(fab, palette.accent, palette.accent)
        frame.addView(fab)

        renderChips()
        refreshTaskRows()
        return frame
    }

    private fun renderChips() {
        val row = chipRow ?: return
        row.removeAllViews()
        val tasks = repo.getTasks().filter { !it.isDone }
        val entries = listOf(Triple("ALL", tasks.size, "SEMUA")) +
            repo.getCategories().map { c ->
                Triple(c.code, tasks.count { it.categoryCode == c.code }, c.name.uppercase())
            }
        entries.forEach { (code, count, name) ->
            val active = code == currentCat
            val tv = TextView(this).apply {
                text = "$code\n$count\n$name"
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, dp(7), 0) }
                setOnClickListener { currentCat = code; renderChips(); refreshTaskRows() }
            }
            TerminalTheme.styleText(tv, if (active) palette.accent else palette.fgMuted, 11f, active)
            TerminalTheme.applySharpBorder(
                tv, if (active) palette.accentSoft else palette.surface,
                if (active) palette.accent else palette.border, if (active) 3 else 2
            )
            row.addView(tv)
        }
        val cfg = TextView(this).apply {
            text = "CFG\n⚙\nKELOLA"
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { page = "Profil"; renderAll() }
        }
        TerminalTheme.styleText(cfg, palette.fgMuted, 11f, false)
        TerminalTheme.applySharpBorder(cfg, palette.surface, palette.border)
        row.addView(cfg)
    }

    private fun refreshTaskRows() {
        val ad = adapter ?: return
        val todayStart = startOfDay(System.currentTimeMillis())
        val todayEnd = todayStart + 86_400_000L
        val next7End = todayStart + 7 * 86_400_000L
        val all = repo.getTasks()
            .filter { currentCat == "ALL" || it.categoryCode == currentCat }
            .filter {
                searchQuery.isEmpty() || it.title.contains(searchQuery, true) ||
                    it.notes.contains(searchQuery, true)
            }
            .sortedWith(compareByDescending<TaskItem> { it.pinned }.thenBy { it.dateMillis })
        val today = all.filter { !it.isDone && it.dateMillis < todayEnd }
        val next = all.filter { !it.isDone && it.dateMillis >= todayEnd && it.dateMillis < next7End }
        val later = all.filter { !it.isDone && it.dateMillis >= next7End }
        val done = all.filter { it.isDone }
        val rows = mutableListOf<TaskRow>()
        if (today.isNotEmpty()) { rows += TaskRow.Header("TODAY", today.size); today.forEach { rows += TaskRow.Task(it) } }
        if (next.isNotEmpty()) { rows += TaskRow.Header("NEXT_7D", next.size); next.forEach { rows += TaskRow.Task(it) } }
        if (later.isNotEmpty()) { rows += TaskRow.Header("NANTI", later.size); later.forEach { rows += TaskRow.Task(it) } }
        if (done.isNotEmpty()) { rows += TaskRow.Header("SELESAI", done.size); done.forEach { rows += TaskRow.Task(it) } }
        if (rows.isEmpty()) rows += TaskRow.Header("kosong — \$ +add buat task baru", 0)
        ad.update(rows, palette)
    }

    // ---------- KALENDER ----------
    private fun kalenderPage(): LinearLayout {
        val box = pageBox()
        val cal = Calendar.getInstance().apply { timeInMillis = calSelectedDay }
        box.addView(label(
            "\$ kalender --" + SimpleDateFormat("MMMM yyyy", Locale("id", "ID")).format(Date(calSelectedDay)),
            13f, palette.accent
        ))
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("SEN", "SEL", "RAB", "KAM", "JUM", "SAB", "MIN").forEach { d ->
            head.addView(TextView(this).apply {
                text = d; gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                TerminalTheme.styleText(this, palette.amber, 10f, true)
            })
        }
        box.addView(head)

        val first = Calendar.getInstance().apply {
            timeInMillis = calSelectedDay
            set(Calendar.DAY_OF_MONTH, 1)
        }
        val lead = (first.get(Calendar.DAY_OF_WEEK) + 5) % 7 // Senin=0
        val daysInMonth = first.getActualMaximum(Calendar.DAY_OF_MONTH)
        val taskDays = repo.getTasks().map { startOfDay(it.dateMillis) }.toSet()
        var day = 1 - lead
        while (day <= daysInMonth) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in 0 until 7) {
                val d = day++
                val cell = TextView(this).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(8), 0, dp(8))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { setMargins(dp(2), dp(2), dp(2), dp(2)) }
                }
                if (d in 1..daysInMonth) {
                    val cellCal = Calendar.getInstance().apply {
                        timeInMillis = calSelectedDay; set(Calendar.DAY_OF_MONTH, d)
                    }
                    val cellDay = startOfDay(cellCal.timeInMillis)
                    cell.text = "$d" + if (cellDay in taskDays) "\n*" else "\n "
                    val selected = cellDay == calSelectedDay
                    TerminalTheme.styleText(cell, if (selected) palette.onAccent else palette.fg, 11f, selected)
                    TerminalTheme.applySharpBorder(
                        cell, if (selected) palette.accent else palette.surface,
                        if (selected) palette.accent else palette.border, 1
                    )
                    cell.setOnClickListener { calSelectedDay = cellDay; renderPage() }
                } else {
                    cell.text = " \n "
                    TerminalTheme.styleText(cell, palette.fgMuted, 11f)
                }
                row.addView(cell)
            }
            box.addView(row)
        }

        box.addView(label(
            "> timeline " + SimpleDateFormat("EEE, dd MMM yyyy", Locale("id", "ID")).format(Date(calSelectedDay)),
            11f, palette.accent
        ))
        val dayTasks = repo.getTasks()
            .filter { startOfDay(it.dateMillis) == calSelectedDay }
            .sortedBy { it.timeHour * 60 + it.timeMinute }
        if (dayTasks.isEmpty()) box.addView(label("// tidak ada task hari ini", 11f))
        dayTasks.forEach { t ->
            val tv = TextView(this).apply {
                val jam = if (t.timeHour >= 0) String.format(Locale.getDefault(), "%02d:%02d", t.timeHour, t.timeMinute) else "--:--"
                text = "$jam  ${if (t.isDone) "[x]" else "[ ]"} [${t.categoryCode}] ${t.title}"
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(6)) }
                setOnClickListener {
                    startActivity(Intent(this@MainActivity, TaskFormActivity::class.java).putExtra("task_id", t.id))
                }
            }
            TerminalTheme.styleText(tv, if (t.isDone) palette.fgMuted else palette.fg, 12f, !t.isDone)
            TerminalTheme.applySharpBorder(tv, palette.surface, palette.border)
            box.addView(tv)
        }
        return box
    }

    // ---------- STATS ----------
    private fun statsPage(): LinearLayout {
        val box = pageBox()
        val tasks = repo.getTasks()
        val done = tasks.filter { it.isDone }
        box.addView(label("\$ stats --ringkas", 13f, palette.accent))
        box.addView(label(
            "total ${tasks.size} · selesai ${done.size} · aktif ${tasks.size - done.size}", 12f, palette.fg
        ))

        box.addView(label("> heatmap 28 hari"))
        val today = startOfDay(System.currentTimeMillis())
        for (week in 0 until 4) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (d in 0 until 7) {
                val dayMs = today - (27 - (week * 7 + d)) * 86_400_000L
                val count = done.count { startOfDay(it.completedAtMillis) == dayMs }
                val cell = TextView(this).apply {
                    text = if (count > 0) "█" else "░"
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    TerminalTheme.styleText(this, if (count > 0) palette.accent else palette.border, 14f, count > 0)
                }
                row.addView(cell)
            }
            box.addView(row)
        }

        box.addView(label("> per kategori"))
        repo.getCategories().forEach { c ->
            val total = tasks.count { it.categoryCode == c.code }
            val doneCat = done.count { it.categoryCode == c.code }
            val bar = "█".repeat(if (total == 0) 0 else (doneCat * 16 / total)) +
                "░".repeat(if (total == 0) 16 else 16 - (doneCat * 16 / total))
            box.addView(label("${c.code} $bar $doneCat/$total", 11f, palette.fg, false))
        }
        return box
    }

    // ---------- RIWAYAT ----------
    private fun riwayatPage(): LinearLayout {
        val box = pageBox()
        box.addView(label("\$ history --all", 13f, palette.accent))
        val done = repo.getTasks().filter { it.isDone }
            .sortedByDescending { it.completedAtMillis }
        if (done.isEmpty()) box.addView(label("// belum ada riwayat", 11f))
        var lastDay = -1L
        done.forEach { t ->
            val day = startOfDay(t.completedAtMillis)
            if (day != lastDay) {
                lastDay = day
                val diff = (startOfDay(System.currentTimeMillis()) - day) / 86_400_000L
                val rel = when (diff) { 0L -> "hari ini"; 1L -> "kemarin"; else -> "$diff hari lalu" }
                box.addView(label(
                    "\$ $rel · " + SimpleDateFormat("EEE, dd MMM yyyy", Locale("id", "ID"))
                        .format(Date(t.completedAtMillis)), 11f, palette.accent
                ))
            }
            val tv = TextView(this).apply {
                val jam = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t.completedAtMillis))
                text = "● [${t.categoryCode}] ${t.title}  [DONE] $jam" +
                    if (t.repeatUnit.name != "NONE") "  ↻" else ""
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(6)) }
                setOnClickListener {
                    startActivity(Intent(this@MainActivity, TaskFormActivity::class.java).putExtra("task_id", t.id))
                }
            }
            TerminalTheme.styleText(tv, palette.fg, 12f)
            TerminalTheme.applySharpBorder(tv, palette.surface, palette.border)
            box.addView(tv)
        }
        return box
    }

    // ---------- PROFIL ----------
    private fun profilPage(): LinearLayout {
        val box = pageBox()
        box.addView(label("\$ profil --ciro", 13f, palette.accent))
        val modeName = when (repo.getThemeMode()) {
            TerminalThemeMode.DARK_GREEN -> "HITAM-HIJAU"
            TerminalThemeMode.DARK_AMBER -> "HITAM-AMBER"
            TerminalThemeMode.LIGHT -> "PUTIH"
        }
        box.addView(settingRow("tema", modeName) {
            val modes = TerminalThemeMode.values()
            repo.setThemeMode(modes[(repo.getThemeMode().ordinal + 1) % modes.size])
            renderAll()
        })
        box.addView(settingRow("tes alarm", "--bunyi") {
            startActivity(Intent(this, AlarmActivity::class.java))
        })

        box.addView(label("\$ kategori --kelola"))
        val tasks = repo.getTasks()
        repo.getCategories().forEach { c ->
            val count = tasks.count { it.categoryCode == c.code }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(6)) }
            }
            TerminalTheme.applySharpBorder(row, palette.surface, palette.border)
            row.addView(TextView(this).apply {
                text = "[${c.code}] ${c.name}  ($count)"
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                TerminalTheme.styleText(this, palette.fg, 12f, true)
            })
            row.addView(smallBtn("edit") { editCategoryDialog(c.code, c.name) }.also { styleSmallBtn(it) })
            if (c.code != "DEF") row.addView(smallBtn("rm") {
                AlertDialog.Builder(this)
                    .setTitle("Hapus kategori ${c.code}?")
                    .setMessage("Task di kategori ini pindah ke DEF.")
                    .setPositiveButton("Hapus") { _, _ -> repo.deleteCategory(c.code); renderAll() }
                    .setNegativeButton("Batal", null).show()
            }.also { styleSmallBtn(it) })
            box.addView(row)
        }
        box.addView(settingRow("+ kategori baru", "") { editCategoryDialog(null, "") })

        box.addView(label("\$ notifikasi --atur"))
        box.addView(label("preview: CiroTask · Sekarang\nBelanja di supermarket\n[Selesai] [Tunda]", 11f, palette.fg, false))
        box.addView(settingRow("pengingat menempel", "ON") { toastInfo("sticky notif: tahap berikutnya") })
        box.addView(settingRow("tombol 1 / tombol 2", "Selesai / Tunda") { toastInfo("tombol notif: tahap berikutnya") })

        box.addView(label("\$ aksi-geser --atur"))
        box.addView(label(
            "kanan penuh = selesai · kiri penuh = hapus\nseparuh = pilihan (Selesai/Tanggal · Pin/Hapus, tahan Pin = tidak dilakukan)",
            11f, palette.fg, false
        ))

        box.addView(label("\$ suara --nada"))
        box.addView(settingRow("nada dering", "Terminal Pop") { toastInfo("pilih nada + impor musik: tahap berikutnya") })
        box.addView(settingRow("+ impor nada / musik", "") { toastInfo("impor nada: tahap berikutnya") })
        return box
    }

    private fun settingRow(name: String, value: String, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(9), dp(10), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(6)) }
            setOnClickListener { onClick() }
        }
        TerminalTheme.applySharpBorder(row, palette.surface, palette.border)
        row.addView(TextView(this).apply {
            text = name
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            TerminalTheme.styleText(this, palette.fg, 12f)
        })
        row.addView(TextView(this).apply {
            text = if (value.isEmpty()) ">" else "$value >"
            TerminalTheme.styleText(this, palette.accent, 11f, true)
        })
        return row
    }

    private fun editCategoryDialog(code: String?, name: String) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), 0)
        }
        val etCode = EditText(this).apply {
            hint = "Kode singkat (mis. FAM)"; setText(code ?: ""); isEnabled = code == null
        }
        val etName = EditText(this).apply { hint = "Nama kategori"; setText(name) }
        box.addView(etCode); box.addView(etName)
        AlertDialog.Builder(this)
            .setTitle(if (code == null) "Kategori baru" else "Edit $code")
            .setView(box)
            .setPositiveButton("Simpan") { _, _ ->
                val newCode = etCode.text.toString().trim().uppercase().take(4)
                val newName = etName.text.toString().trim()
                if (newCode.isEmpty() || newName.isEmpty()) return@setPositiveButton
                val cats = repo.getCategories().toMutableList()
                val idx = cats.indexOfFirst { it.code == (code ?: newCode) }
                if (idx >= 0) cats[idx] = cats[idx].copy(name = newName)
                else cats.add(com.ciro.alarm.data.Category(newCode, newName))
                repo.saveCategories(cats)
                renderAll()
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun toastInfo(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        fun startOfDay(ms: Long): Long = Calendar.getInstance().apply {
            timeInMillis = ms
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
}
