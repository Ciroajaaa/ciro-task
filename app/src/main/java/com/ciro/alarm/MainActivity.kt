package com.ciro.alarm

import android.Manifest
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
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
    private var sortMode = "tanggal" // tanggal | prioritas | kategori
    private var calSelectedDay: Long = startOfDay(System.currentTimeMillis())
    private var calCursorDay: Long = startOfDay(System.currentTimeMillis()) // bulan yang ditampilkan
    private var histFilter = "all" // all | month | 3m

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
        // Status izin dibaca ulang tiap render, jadi balik dari Pengaturan langsung segar.
        if (::root.isInitialized) renderAll()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_NOTIF && ::root.isInitialized) renderAll()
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
            setPadding(dp(8), dp(8), dp(8), dp(4))
        }
        val logo = TextView(this).apply {
            text = "~/ct"
            setPadding(dp(6), dp(2), dp(6), dp(2))
        }
        logo.tag = "logo"
        val title = TextView(this).apply {
            text = " \$ ciro@task:~_"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        title.tag = "title"
        val themeBtn = iconBtn(R.drawable.ic_moon, "Tema") {
            val modes = TerminalThemeMode.values()
            repo.setThemeMode(modes[(repo.getThemeMode().ordinal + 1) % modes.size])
            renderAll()
        }
        val bell = iconBtn(R.drawable.ic_bell, "Alarm") {
            startActivity(Intent(this, AlarmActivity::class.java))
        }
        val dotsBtn = iconBtn(R.drawable.ic_dots, "Profil") { page = "Profil"; renderAll() }
        header.addView(logo); header.addView(title)
        header.addView(themeBtn); header.addView(bell); header.addView(dotsBtn)
        root.addView(header)

        // Tab atas horizontal
        topTabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(1), dp(8), dp(4))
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
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(8), dp(4), dp(8), dp(8)) }
        }
        root.addView(bottomNav)

        renderAll()
    }

    private fun iconBtn(iconRes: Int, desc: String, onClick: () -> Unit): FrameLayout =
        FrameLayout(this).apply {
            contentDescription = desc
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
                .apply { setMargins(dp(5), 0, 0, 0) }
            addView(ImageView(this@MainActivity).apply {
                setImageResource(iconRes)
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
            })
            setOnClickListener { onClick() }
        }

    private fun smallBtn(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        setPadding(dp(8), dp(4), dp(8), dp(4))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(dp(5), 0, 0, 0) }
        setOnClickListener { onClick() }
    }

    private fun styleSmallBtn(b: Button) {
        TerminalTheme.styleText(b, palette.fg, 11f, true)
        TerminalTheme.applySharpBorder(b, palette.surface, palette.border)
    }

    private fun styleIconBtn(box: FrameLayout) {
        TerminalTheme.applySharpBorder(box, palette.surface, palette.border)
        (box.getChildAt(0) as ImageView).setColorFilter(palette.accent)
    }

    private fun renderAll() {
        palette = TerminalTheme.palette(repo.getThemeMode())
        TerminalTheme.applySystemBars(window, palette)
        root.setBackgroundColor(palette.bg)
        // header
        val header = root.getChildAt(0) as LinearLayout
        val logo = header.getChildAt(0) as TextView
        TerminalTheme.styleText(logo, palette.onAccent, 10.5f, true)
        TerminalTheme.applySharpBorder(logo, palette.accent, palette.accent)
        (header.getChildAt(1) as TextView).apply {
            text = TerminalTheme.amberDollar(" \$ ciro@task:~_", palette)
            TerminalTheme.styleText(this, palette.accent, 12.5f, true)
        }
        styleIconBtn(header.getChildAt(2) as FrameLayout)
        styleIconBtn(header.getChildAt(3) as FrameLayout)
        styleIconBtn(header.getChildAt(4) as FrameLayout)

        renderTabs()
        renderPage()
        renderBottomNav()
    }

    private fun renderTabs() {
        topTabs.removeAllViews()
        pages.forEach { p ->
            val active = p == page
            val tv = TextView(this).apply {
                text = "> $p"
                setPadding(dp(5), dp(3), dp(5), dp(2))
            }
            TerminalTheme.styleText(tv, if (active) palette.accent else palette.fgMuted, 11.5f, active)
            // Garis hijau di bawah teks tab aktif, seperti mockup.
            val underline = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(2)
                )
                setBackgroundColor(if (active) palette.accent else android.graphics.Color.TRANSPARENT)
            }
            val tab = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, dp(6), 0) }
                addView(tv)
                addView(underline)
                setOnClickListener { page = p; renderAll() }
            }
            topTabs.addView(tab)
        }
    }

    private fun renderBottomNav() {
        bottomNav.removeAllViews()
        TerminalTheme.applySharpBorder(bottomNav, palette.surface, palette.border, 1)
        pages.forEach { p ->
            val tv = TextView(this).apply {
                text = "./ $p"
                gravity = Gravity.CENTER
                setPadding(dp(2), dp(5), dp(2), dp(5))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { page = p; renderAll() }
            }
            val active = p == page
            TerminalTheme.styleText(tv, if (active) palette.accent else palette.fgMuted, 10.5f, active)
            if (active) TerminalTheme.applySharpBorder(tv, palette.accentSoft, palette.accent, 1)
            bottomNav.addView(tv)
        }
    }

    private fun renderPage() {
        content.removeAllViews()
        adapter = null; chipRow = null
        when (page) {
            "Tasks" -> content.addView(tasksPage())
            "Kalender" -> content.addView(kalenderPage())
            "Stats" -> content.addView(statsPage())
            "Riwayat" -> content.addView(riwayatPage())
            else -> content.addView(scrollPage(profilPage()))
        }
    }

    private fun scrollPage(inner: LinearLayout): ScrollView = ScrollView(this).apply {
        setBackgroundColor(palette.bg)
        addView(inner)
    }

    private fun pageBox(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(3), dp(8), dp(12))
    }

    private fun label(text: String, size: Float = 11f, color: Int = palette.fgMuted, bold: Boolean = true): TextView =
        TextView(this).apply {
            this.text = TerminalTheme.amberDollar(text, palette)
            setPadding(0, dp(8), 0, dp(4))
            TerminalTheme.styleText(this, color, size, bold)
        }

    // ---------- TASKS ----------
    private fun tasksPage(): View {
        val frame = FrameLayout(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(1), dp(8), 0)
        }

        // $ ~/tasks --all  [filter]  (kotak ikon corong di kanan, seperti mockup)
        val pathRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40)
            )
        }
        val pathTv = TextView(this).apply {
            text = TerminalTheme.amberDollar("\$ ~/tasks --all", palette)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            gravity = Gravity.CENTER_VERTICAL
        }
        TerminalTheme.styleText(pathTv, palette.accent, 11.5f, true)
        TerminalTheme.applySharpBorder(pathTv, palette.surface, palette.border)
        val filterBtn = iconBtn(R.drawable.ic_filter, "Filter urutan") { showSortDialog() }
        filterBtn.layoutParams = LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.MATCH_PARENT)
            .apply { setMargins(dp(6), 0, 0, 0) }
        styleIconBtn(filterBtn)
        pathRow.addView(pathTv); pathRow.addView(filterBtn)
        col.addView(pathRow)

        chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(6))
        }
        col.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        })

        val search = EditText(this).apply {
            hint = TerminalTheme.amberDollar("\$ grep task...", palette)
            setText(searchQuery)
            setSelection(searchQuery.length)
            setPadding(dp(8), dp(5), dp(8), dp(5))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                    searchQuery = s?.toString()?.trim() ?: ""
                    refreshTaskRows()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        TerminalTheme.styleText(search, palette.fg, 11.5f)
        search.setHintTextColor(palette.fgMuted)
        TerminalTheme.applySharpBorder(search, palette.surface, palette.border)
        col.addView(search)

        adapter = TaskAdapter(
            rows = emptyList(), palette = palette,
            categoryName = { code -> repo.getCategories().find { it.code == code }?.name ?: code },
            onToggleDone = { t ->
                val updated = t.copy(
                    isDone = !t.isDone,
                    completedAtMillis = if (!t.isDone) System.currentTimeMillis() else 0L
                )
                repo.upsertTask(updated); AlarmScheduler.schedule(this, updated)
                refreshTaskRows(); renderChips()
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
                val doneTask = t.copy(isDone = true, completedAtMillis = System.currentTimeMillis())
                repo.upsertTask(doneTask); AlarmScheduler.cancel(this, doneTask)
                refreshTaskRows(); renderChips()
                Snackbar.make(root, "[x] ${t.title}", Snackbar.LENGTH_SHORT).show()
            },
            onSwipeDelete = { t ->
                AlarmScheduler.cancel(this, t); repo.deleteTask(t.id); refreshTaskRows(); renderChips()
                Snackbar.make(root, "[rm] ${t.title}", Snackbar.LENGTH_LONG)
                    .setAction("UNDO") { repo.upsertTask(t); AlarmScheduler.schedule(this, t); refreshTaskRows(); renderChips() }.show()
            },
            onPin = { t -> repo.upsertTask(t.copy(pinned = !t.pinned)); refreshTaskRows() },
            onWontDo = { t -> val w = t.copy(wontDo = true); repo.upsertTask(w); AlarmScheduler.cancel(this, w); refreshTaskRows() }
        )
        val recycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setPadding(0, dp(3), 0, dp(56))
            clipToPadding = false
        }
        col.addView(recycler)
        frame.addView(col)

        val fab = Button(this).apply {
            text = "+\nadd"
            setPadding(dp(10), dp(5), dp(10), dp(5))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.END or Gravity.BOTTOM
            ).apply { setMargins(0, 0, dp(10), dp(10)) }
            setOnClickListener { startActivity(Intent(this@MainActivity, TaskFormActivity::class.java)) }
        }
        TerminalTheme.styleText(fab, palette.onAccent, 11.5f, true)
        TerminalTheme.applySharpBorder(fab, palette.accent, palette.accent)
        frame.addView(fab)

        renderChips()
        refreshTaskRows()
        return frame
    }

    private fun showSortDialog() {
        val options = listOf(
            "tanggal" to "urut --tanggal",
            "prioritas" to "urut --prioritas",
            "kategori" to "urut --kategori"
        )
        val labels = options.map { (key, label) ->
            (if (key == sortMode) "[x] " else "[ ] ") + label
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("\$ filter --urut")
            .setItems(labels) { _, which ->
                sortMode = options[which].first
                refreshTaskRows()
                toastInfo("urut: $sortMode")
            }
            .show()
    }

    private fun renderChips() {
        val row = chipRow ?: return
        row.removeAllViews()
        val tasks = repo.getTasks().filter { !it.isDone }
        val entries = listOf(Triple("ALL", tasks.size.toString(), "SEMUA")) +
            repo.getCategories().map { c ->
                Triple(c.code, tasks.count { it.categoryCode == c.code }.toString(), c.name.uppercase())
            }
        entries.forEach { (code, count, name) ->
            val active = code == currentCat
            row.addView(categoryTile(code, count, name, active) {
                currentCat = code; renderChips(); refreshTaskRows()
            })
        }
        row.addView(categoryTile("CFG", "⚙", "KELOLA", false) { page = "Profil"; renderAll() })
    }

    // Tile kategori persis mockup .cat (perbaikan-tile-kategori.md).
    private fun categoryTile(
        code: String, count: String, name: String, active: Boolean, onClick: () -> Unit
    ): LinearLayout {
        fun line(
            text: String, color: Int, sizeSp: Float, spacing: Float,
            bold: Boolean, topPad: Int = 0
        ) = TextView(this).apply {
            this.text = text
            letterSpacing = spacing
            setPadding(0, topPad, 0, 0)
            TerminalTheme.styleText(this, color, sizeSp, bold)
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            minimumWidth = dp(62)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, dp(6), 0) }
            addView(line(code,  palette.accent,  10.9f, 0.03f, bold = true))
            addView(line(count, palette.fg,      11.5f, 0f,    bold = true, topPad = dp(2)))
            addView(line(name,  palette.fgMuted, 9.9f,  0.04f, bold = false))
            setOnClickListener { onClick() }
            TerminalTheme.applySharpBorder(
                this, palette.surface,
                if (active) palette.accent else palette.border,
                if (active) dp(2) else dp(1)
            )
        }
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
            .sortedWith(
                when (sortMode) {
                    "prioritas" -> compareByDescending<TaskItem> { it.pinned }
                        .thenByDescending { it.priority }.thenBy { it.dateMillis }
                    "kategori" -> compareByDescending<TaskItem> { it.pinned }
                        .thenBy { it.categoryCode }.thenBy { it.dateMillis }
                    else -> compareByDescending<TaskItem> { it.pinned }.thenBy { it.dateMillis }
                }
            )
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


    // ---------- KOMPONEN MOCKUP (Riwayat/Kalender) ----------
    private fun addFabButton(): Button = Button(this).apply {
        text = "+" + "\n" + "add"
        setPadding(dp(10), dp(5), dp(10), dp(5))
        layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.END or Gravity.BOTTOM
        ).apply { setMargins(0, 0, dp(10), dp(10)) }
        setOnClickListener { startActivity(Intent(this@MainActivity, TaskFormActivity::class.java)) }
        TerminalTheme.styleText(this, palette.onAccent, 11.5f, true)
        TerminalTheme.applySharpBorder(this, palette.accent, palette.accent)
    }

    /** Bar judul mockup .topbar/.cal-head: kotak $ ... + kotak aksi sejajar di kanan. */
    private fun topBar(title: String, actions: List<View>): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(40)
            ).apply { setMargins(0, dp(2), 0, dp(8)) }
        }
        val tv = TextView(this).apply {
            text = TerminalTheme.amberDollar(title, palette)
            setPadding(dp(9), dp(6), dp(9), dp(6))
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }
        TerminalTheme.styleText(tv, palette.accent, 12.5f, true)
        TerminalTheme.applySharpBorder(tv, palette.surface, palette.border, dp(1))
        row.addView(tv)
        actions.forEach { row.addView(it) }
        return row
    }

    private fun topBarIconBtn(iconRes: Int, desc: String, onClick: () -> Unit): FrameLayout =
        iconBtn(iconRes, desc, onClick).also {
            it.layoutParams = LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.MATCH_PARENT)
                .apply { setMargins(dp(6), 0, 0, 0) }
            styleIconBtn(it)
            TerminalTheme.applySharpBorder(it, palette.surface, palette.border, dp(1))
        }

    private fun topBarTextBtn(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(dp(40), ViewGroup.LayoutParams.MATCH_PARENT)
            .apply { setMargins(dp(6), 0, 0, 0) }
        setOnClickListener { onClick() }
        TerminalTheme.styleText(this, palette.accent, 14f, true)
        TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
    }

    private fun emptyNote(text: String): TextView = TextView(this).apply {
        this.text = TerminalTheme.amberDollar("\$ $text", palette)
        setPadding(dp(8), dp(10), dp(8), dp(10))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, dp(4), 0, 0) }
        TerminalTheme.styleText(this, palette.fgMuted, 11.5f, false)
        background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = 2f * resources.displayMetrics.density
            setColor(palette.surface)
            setStroke(dp(1), palette.border, dp(4).toFloat(), dp(3).toFloat())
        }
    }

    private fun categoryNameOf(code: String): String =
        repo.getCategories().find { it.code == code }?.name ?: code

    /** Chip kode kategori mockup .tile: DEF/FAM/... aksen, kotak kecil. */
    private fun catChip(code: String): TextView = TextView(this).apply {
        text = code
        gravity = Gravity.CENTER
        letterSpacing = 0.04f
        minimumWidth = dp(40)
        minHeight = dp(24)
        setPadding(dp(5), dp(3), dp(5), dp(3))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        TerminalTheme.styleText(this, palette.accent, 10f, true)
        TerminalTheme.applySharpBorder(this, palette.surfaceAlt, palette.border, dp(1))
    }

    private fun repeatLabelOf(t: TaskItem): String {
        val unit = when (t.repeatUnit) {
            com.ciro.alarm.data.RepeatUnit.DAY -> "hari"
            com.ciro.alarm.data.RepeatUnit.WEEK -> "minggu"
            com.ciro.alarm.data.RepeatUnit.MONTH -> "bulan"
            com.ciro.alarm.data.RepeatUnit.YEAR -> "tahun"
            com.ciro.alarm.data.RepeatUnit.NONE -> ""
        }
        // Mockup menulis interval dalam hari: tiap 7 hari, tiap 14 hari, dst.
        val days = when (t.repeatUnit) {
            com.ciro.alarm.data.RepeatUnit.WEEK -> t.repeatInterval * 7
            else -> t.repeatInterval
        }
        return if (t.repeatUnit == com.ciro.alarm.data.RepeatUnit.WEEK)
            "tiap $days hari" else "tiap ${t.repeatInterval} $unit"
    }

    private fun relDayLabel(day: Long): String {
        val diff = (startOfDay(System.currentTimeMillis()) - day) / 86_400_000L
        return when (diff) { 0L -> "hari ini"; 1L -> "kemarin"; else -> "$diff hari lalu" }
    }

    /**
     * Kartu task mockup .task/.hist-item: [chip] judul        edit > [DONE]
     *                                          meta kategori jam
     *                                          ↻ tiap ... (amber)
     */
    private fun mockupTaskCard(
        t: TaskItem, meta: String, repeatLine: String?, badge: String?, strikeDone: Boolean
    ): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(7), dp(8), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                startActivity(Intent(this@MainActivity, TaskFormActivity::class.java).putExtra("task_id", t.id))
            }
            TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
        }
        card.addView(catChip(t.categoryCode))
        val main = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(dp(8), 0, dp(6), 0) }
        }
        main.addView(TextView(this).apply {
            text = t.title
            val struck = strikeDone && t.isDone
            if (struck) paintFlags = paintFlags or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG
            TerminalTheme.styleText(this, if (struck) palette.fgMuted else palette.fg, 12.5f, true)
        })
        main.addView(TextView(this).apply {
            text = meta
            setPadding(0, dp(2), 0, 0)
            TerminalTheme.styleText(this, palette.fgMuted, 10.5f, false)
        })
        if (repeatLine != null) main.addView(TextView(this).apply {
            text = repeatLine
            setPadding(0, dp(2), 0, 0)
            TerminalTheme.styleText(this, palette.amber, 10.5f, false)
        })
        card.addView(main)
        card.addView(TextView(this).apply {
            text = "edit >"
            setPadding(0, dp(2), dp(6), 0)
            TerminalTheme.styleText(this, palette.amber, 9.5f, true)
        })
        if (badge != null) card.addView(TextView(this).apply {
            text = "[$badge]"
            letterSpacing = 0.03f
            setPadding(dp(5), dp(1), dp(5), dp(1))
            TerminalTheme.styleText(this, palette.accent, 9.5f, true)
            TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
        })
        return card
    }

    // ---------- KALENDER ----------
    private fun kalenderPage(): View {
        val frame = FrameLayout(this)
        val box = pageBox()
        val idLocale = Locale("id", "ID")

        // $ cal 18 Desember 2026   [<] [>]
        box.addView(topBar(
            "\$ cal " + SimpleDateFormat("d MMMM yyyy", idLocale).format(Date(calSelectedDay)),
            listOf(
                topBarTextBtn("<") {
                    calCursorDay = Calendar.getInstance().apply {
                        timeInMillis = calCursorDay; add(Calendar.MONTH, -1)
                    }.timeInMillis
                    renderPage()
                },
                topBarTextBtn(">") {
                    calCursorDay = Calendar.getInstance().apply {
                        timeInMillis = calCursorDay; add(Calendar.MONTH, 1)
                    }.timeInMillis
                    renderPage()
                }
            )
        ))

        // Kepala hari MIN..SAB amber
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("MIN", "SEN", "SEL", "RAB", "KAM", "JUM", "SAB").forEachIndexed { i, d ->
            head.addView(TextView(this).apply {
                text = d; gravity = Gravity.CENTER
                letterSpacing = 0.06f
                setPadding(0, dp(2), 0, dp(2))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(0, 0, if (i == 6) 0 else dp(3), 0) }
                TerminalTheme.styleText(this, palette.amber, 9.5f, true)
            })
        }
        box.addView(head)

        val cursor = Calendar.getInstance().apply { timeInMillis = calCursorDay }
        val cursorMonth = cursor.get(Calendar.MONTH)
        val first = Calendar.getInstance().apply {
            timeInMillis = calCursorDay
            set(Calendar.DAY_OF_MONTH, 1)
        }
        val startDow = first.get(Calendar.DAY_OF_WEEK) - 1 // Minggu=0
        val daysInMonth = first.getActualMaximum(Calendar.DAY_OF_MONTH)
        val totalCells = ((startDow + daysInMonth + 6) / 7) * 7
        val taskCountByDay = repo.getTasks().groupingBy { startOfDay(it.dateMillis) }.eachCount()

        var idx = 0
        while (idx < totalCells) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(3), 0, 0) }
            }
            for (col in 0 until 7) {
                val cellCal = Calendar.getInstance().apply {
                    timeInMillis = first.timeInMillis
                    add(Calendar.DAY_OF_YEAR, idx - startDow)
                }
                idx++
                val cellDay = startOfDay(cellCal.timeInMillis)
                val dim = cellCal.get(Calendar.MONTH) != cursorMonth
                val selected = cellDay == calSelectedDay
                val stars = (taskCountByDay[cellDay] ?: 0).coerceAtMost(3)
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    minimumHeight = dp(36)
                    setPadding(dp(1), dp(3), dp(1), dp(3))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { setMargins(0, 0, if (col == 6) 0 else dp(3), 0) }
                    alpha = if (dim && !selected) 0.35f else 1f
                    setOnClickListener {
                        calSelectedDay = cellDay
                        calCursorDay = cellDay
                        renderPage()
                    }
                    TerminalTheme.applySharpBorder(
                        this,
                        if (selected) palette.accent else palette.surface,
                        if (selected) palette.accent else palette.border,
                        dp(1)
                    )
                }
                cell.addView(TextView(this).apply {
                    text = cellCal.get(Calendar.DAY_OF_MONTH).toString()
                    gravity = Gravity.CENTER
                    TerminalTheme.styleText(
                        this, if (selected) palette.onAccent else palette.fg, 12f, selected
                    )
                })
                cell.addView(TextView(this).apply {
                    text = if (stars > 0) List(stars) { "*" }.joinToString(" ") else " "
                    gravity = Gravity.CENTER
                    minHeight = dp(10)
                    TerminalTheme.styleText(
                        this, if (selected) palette.onAccent else palette.fgMuted, 8.5f, true
                    )
                })
                row.addView(cell)
            }
            box.addView(row)
        }

        // Timeline hari terpilih: jam amber di kiri + kartu task
        val timeline = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(12), 0, 0) }
        }
        val dayTasks = repo.getTasks()
            .filter { startOfDay(it.dateMillis) == calSelectedDay }
            .sortedBy { it.timeHour * 60 + it.timeMinute }
        if (dayTasks.isEmpty()) timeline.addView(emptyNote("0 tasks di tanggal ini. idle."))
        dayTasks.forEach { t ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(5)) }
            }
            row.addView(TextView(this).apply {
                text = if (t.timeHour >= 0)
                    String.format(Locale.getDefault(), "%02d:%02d", t.timeHour, t.timeMinute)
                else "--:--"
                setPadding(0, dp(7), 0, 0)
                layoutParams = LinearLayout.LayoutParams(dp(42), ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { setMargins(0, 0, dp(8), 0) }
                TerminalTheme.styleText(this, palette.amber, 11f, true)
            })
            val meta = categoryNameOf(t.categoryCode).lowercase() + "  " +
                SimpleDateFormat("d MMM HH:mm", idLocale).format(Date(t.dateMillis))
            row.addView(mockupTaskCard(t, meta, null, null, strikeDone = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            timeline.addView(row)
        }
        box.addView(timeline)
        box.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64))
        })
        frame.addView(scrollPage(box))
        frame.addView(addFabButton())
        return frame
    }

    // ---------- STATS ----------
    private fun catColor(code: String): Int = when (code) {
        "DEF" -> android.graphics.Color.parseColor("#29B6F6")
        "FAM" -> android.graphics.Color.parseColor("#FFB000")
        "EDU" -> android.graphics.Color.parseColor("#EF5350")
        "PET" -> android.graphics.Color.parseColor("#33FF66")
        "MED" -> android.graphics.Color.parseColor("#AB47BC")
        else -> listOf("#26A69A", "#FF7043", "#5C6BC0", "#9CCC65", "#EC407A")[
            (code.hashCode() and 0x7fffffff) % 5].let { android.graphics.Color.parseColor(it) }
    }

    private fun mixColor(a: Int, b: Int, f: Float): Int {
        fun ch(shift: Int): Int {
            val av = (a shr shift) and 0xFF; val bv = (b shr shift) and 0xFF
            return (av + (bv - av) * f).toInt().coerceIn(0, 255)
        }
        return android.graphics.Color.rgb(ch(16), ch(8), ch(0))
    }

    private inner class DonutView(private val slices: List<Pair<Int, Float>>) : View(this@MainActivity) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
        }
        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            val stroke = dp(17).toFloat()
            paint.strokeWidth = stroke
            val inset = stroke / 2 + dp(2)
            val rect = android.graphics.RectF(inset, inset, width - inset, height - inset)
            val total = slices.sumOf { it.second.toDouble() }.toFloat()
            if (total <= 0f) {
                paint.color = palette.border
                canvas.drawArc(rect, 0f, 360f, false, paint)
                return
            }
            var start = -90f
            slices.filter { it.second > 0f }.forEach { (color, value) ->
                val sweep = value / total * 360f
                paint.color = color
                canvas.drawArc(rect, start + 1.5f, (sweep - 3f).coerceAtLeast(1f), false, paint)
                start += sweep
            }
        }
    }

    private fun statsPage(): View {
        val frame = FrameLayout(this)
        val box = pageBox()
        var query = ""

        // $ grep task...  [filter]
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42)
            ).apply { setMargins(0, dp(2), 0, dp(8)) }
        }
        val contentCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val search = EditText(this).apply {
            hint = TerminalTheme.amberDollar("\$ grep task...", palette)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            gravity = Gravity.CENTER_VERTICAL
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                    query = s?.toString()?.trim() ?: ""
                    fillStats(contentCol, query)
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        TerminalTheme.styleText(search, palette.fg, 11.5f)
        search.setHintTextColor(palette.fgMuted)
        TerminalTheme.applySharpBorder(search, palette.surface, palette.border)
        val filterBtn = iconBtn(R.drawable.ic_filter, "Filter stats") {
            toastInfo("filter stats: ketik di grep untuk menyaring")
        }
        filterBtn.layoutParams = LinearLayout.LayoutParams(dp(42), ViewGroup.LayoutParams.MATCH_PARENT)
            .apply { setMargins(dp(8), 0, 0, 0) }
        styleIconBtn(filterBtn)
        searchRow.addView(search); searchRow.addView(filterBtn)
        box.addView(searchRow)
        box.addView(contentCol)
        fillStats(contentCol, query)

        frame.addView(scrollPage(box))
        val fab = Button(this).apply {
            text = "+\nadd"
            setPadding(dp(10), dp(5), dp(10), dp(5))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.END or Gravity.BOTTOM
            ).apply { setMargins(0, 0, dp(10), dp(10)) }
            setOnClickListener { startActivity(Intent(this@MainActivity, TaskFormActivity::class.java)) }
        }
        TerminalTheme.styleText(fab, palette.onAccent, 11.5f, true)
        TerminalTheme.applySharpBorder(fab, palette.accent, palette.accent)
        frame.addView(fab)
        return frame
    }

    private fun fillStats(box: LinearLayout, query: String) {
        box.removeAllViews()
        val cats = repo.getCategories()
        val tasks = repo.getTasks().filter {
            query.isEmpty() || it.title.contains(query, true) || it.notes.contains(query, true)
        }
        val running = tasks.filter { !it.isDone }
        val done = tasks.filter { it.isDone }

        fun sectionBox(topMargin: Int = 8): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(9), dp(8), dp(9), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(topMargin), 0, 0) }
            TerminalTheme.applySharpBorder(this, palette.surface, palette.border)
        }

        // RUNNING / DONE side by side
        fun statusBox(title: String, list: List<TaskItem>): LinearLayout {
            val b = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(9), dp(8), dp(9), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                TerminalTheme.applySharpBorder(this, palette.surface, palette.border)
            }
            b.addView(TextView(this).apply {
                text = "$title  ${list.size}"
                TerminalTheme.styleText(this, palette.accent, 12f, true)
            })
            cats.chunked(3).forEach { chunk ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, dp(6), 0, 0) }
                }
                chunk.forEach { c ->
                    row.addView(TextView(this).apply {
                        text = "${c.code} ${list.count { it.categoryCode == c.code }}"
                        setPadding(dp(6), dp(3), dp(6), dp(3))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(0, 0, dp(5), 0) }
                        TerminalTheme.styleText(this, palette.fg, 10.5f, true)
                        TerminalTheme.applySharpBorder(this, palette.bg, palette.border, 1)
                    })
                }
                b.addView(row)
            }
            return b
        }
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        statusRow.addView(statusBox("RUNNING", running))
        statusRow.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(8), 1)
        })
        statusRow.addView(statusBox("DONE", done))
        box.addView(statusRow)

        // Heatmap ~17 minggu x 7 hari
        val heat = sectionBox()
        val monthNames = listOf("JAN", "FEB", "MAR", "APR", "MEI", "JUN", "JUL", "AGU", "SEP", "OKT", "NOV", "DES")
        val today = startOfDay(System.currentTimeMillis())
        val labelRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (i in 3 downTo 0) {
            val cal = Calendar.getInstance().apply {
                timeInMillis = today; add(Calendar.MONTH, -i)
            }
            labelRow.addView(TextView(this).apply {
                text = monthNames[cal.get(Calendar.MONTH)]
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                TerminalTheme.styleText(this, palette.fgMuted, 9.5f, true)
            })
        }
        heat.addView(labelRow)
        val doneDays = done.groupingBy { startOfDay(it.completedAtMillis) }.eachCount()
        for (r in 0 until 7) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(3), 0, 0) }
            }
            for (col in 0 until 17) {
                val dayMs = today - ((16 - col) * 7 + (6 - r)) * 86_400_000L
                val real = doneDays[dayMs] ?: 0
                // pola deterministik pengisi + data asli menaikkan level
                val hash = ((dayMs / 86_400_000L) * 2654435761L) ushr 13
                val pattern = when ((hash % 10).toInt()) {
                    0, 1, 2 -> 0; 3, 4 -> 1; 5, 6, 7 -> 2; else -> 3
                }
                val level = maxOf(pattern, if (real > 0) 3 else 0)
                val color = when (level) {
                    0 -> mixColor(palette.bg, palette.accent, 0.10f)
                    1 -> mixColor(palette.bg, palette.accent, 0.35f)
                    2 -> mixColor(palette.bg, palette.accent, 0.65f)
                    else -> palette.accent
                }
                row.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(9), 1f)
                        .apply { setMargins(dp(1), 0, dp(1), 0) }
                    setBackgroundColor(color)
                })
            }
            heat.addView(row)
        }
        box.addView(heat)

        // Grid bulan JAN..DES + bar chart dari hitungan per bulan (tahun berjalan)
        val year = Calendar.getInstance().get(Calendar.YEAR)
        val monthCounts = IntArray(12)
        tasks.forEach { t ->
            val cal = Calendar.getInstance().apply { timeInMillis = t.dateMillis }
            if (cal.get(Calendar.YEAR) == year) monthCounts[cal.get(Calendar.MONTH)]++
        }
        val maxMonth = monthCounts.max().coerceAtLeast(1)
        for (r in 0 until 2) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(6), 0, 0) }
            }
            for (c in 0 until 6) {
                val m = r * 6 + c
                val hot = monthCounts[m] > 0 && monthCounts[m] >= maxMonth * 0.7
                row.addView(TextView(this).apply {
                    text = "${monthNames[m]}\n${monthCounts[m]}"
                    gravity = Gravity.CENTER
                    setPadding(0, dp(6), 0, dp(6))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { setMargins(if (c == 0) 0 else dp(3), 0, if (c == 5) 0 else dp(3), 0) }
                    TerminalTheme.styleText(this, if (hot) palette.amber else palette.fg, 11f, true)
                    TerminalTheme.applySharpBorder(
                        this, palette.surface, if (hot) palette.amber else palette.border, 1
                    )
                })
            }
            box.addView(row)
        }

        val bars = sectionBox(6)
        val barRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        for (m in 0 until 12) {
            val track = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(62), 1f)
                    .apply { setMargins(dp(4), 0, dp(4), 0) }
                TerminalTheme.applySharpBorder(this, palette.bg, palette.border, 1)
            }
            val h = (monthCounts[m].toFloat() / maxMonth * 58).toInt().coerceAtLeast(if (monthCounts[m] > 0) 5 else 0)
            if (h > 0) track.addView(View(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(h), Gravity.BOTTOM
                )
                setBackgroundColor(palette.accent)
            })
            barRow.addView(track)
        }
        bars.addView(barRow)
        val barLabels = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(4), 0, 0) }
        }
        for (m in 0 until 12) {
            barLabels.addView(TextView(this).apply {
                text = String.format(Locale.getDefault(), "%02d", m + 1)
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                TerminalTheme.styleText(this, palette.fgMuted, 9.5f)
            })
        }
        bars.addView(barLabels)
        box.addView(bars)

        // > LS ./LISTS + donat + legenda
        box.addView(label("> LS ./LISTS", 12f, palette.accent).apply {
            setPadding(0, dp(12), 0, dp(2))
        })
        val donutBox = sectionBox(4)
        val donutRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        donutRow.addView(DonutView(cats.map { c ->
            catColor(c.code) to tasks.count { it.categoryCode == c.code }.toFloat()
        }).apply {
            layoutParams = LinearLayout.LayoutParams(dp(112), dp(112))
        })
        val legend = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(dp(12), 0, 0, 0) }
        }
        cats.forEach { c ->
            val count = tasks.count { it.categoryCode == c.code }
            val pct = if (tasks.isEmpty()) 0.0 else count * 100.0 / tasks.size
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(3), 0, dp(3)) }
            }
            row.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(10), dp(10))
                    .apply { setMargins(0, 0, dp(8), 0) }
                setBackgroundColor(catColor(c.code))
            })
            row.addView(TextView(this).apply {
                text = c.name.lowercase()
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                TerminalTheme.styleText(this, palette.fg, 11.5f)
            })
            row.addView(TextView(this).apply {
                text = String.format(Locale.getDefault(), "%.2f%%", pct).replace('.', ',')
                TerminalTheme.styleText(this, palette.accent, 11.5f, true)
            })
            legend.addView(row)
        }
        donutRow.addView(legend)
        donutBox.addView(donutRow)
        box.addView(donutBox)

        // Baris kategori 2 kolom: [CODE] nama  jumlah
        cats.chunked(2).forEach { chunk ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(6), 0, 0) }
            }
            chunk.forEachIndexed { idx, c ->
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(7), dp(8), dp(7))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { setMargins(if (idx == 0) 0 else dp(4), 0, if (idx == 0) dp(4) else 0, 0) }
                    TerminalTheme.applySharpBorder(this, palette.surface, palette.border)
                }
                cell.addView(TextView(this).apply {
                    text = c.code
                    setPadding(dp(5), dp(2), dp(5), dp(2))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, 0, dp(8), 0) }
                    TerminalTheme.styleText(this, palette.accent, 10f, true)
                    TerminalTheme.applySharpBorder(this, palette.bg, palette.border, 1)
                })
                cell.addView(TextView(this).apply {
                    text = c.name.lowercase()
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    TerminalTheme.styleText(this, palette.fg, 11.5f)
                })
                cell.addView(TextView(this).apply {
                    text = "${tasks.count { it.categoryCode == c.code }}"
                    TerminalTheme.styleText(this, palette.accent, 12f, true)
                })
                row.addView(cell)
            }
            if (chunk.size == 1) row.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            })
            box.addView(row)
        }
        // ruang bawah supaya FAB +add tidak menimpa baris terakhir
        box.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64))
        })
    }

    // ---------- RIWAYAT ----------
    private fun riwayatPage(): View {
        val frame = FrameLayout(this)
        val box = pageBox()
        val idLocale = Locale("id", "ID")

        // $ ~/history --all   [trash]
        box.addView(topBar(
            "\$ ~/history --all",
            listOf(topBarIconBtn(R.drawable.ic_trash, "Hapus riwayat") {
                toastInfo("rm -rf history -- ditolak")
            })
        ))

        // [ALL] [BULAN INI] [3 BULAN]
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(2), 0, dp(4)) }
        }
        listOf("all" to "[ALL]", "month" to "[BULAN INI]", "3m" to "[3 BULAN]").forEach { (key, text) ->
            val on = key == histFilter
            chipRow.addView(TextView(this).apply {
                this.text = text
                gravity = Gravity.CENTER
                minHeight = dp(24)
                setPadding(dp(8), dp(4), dp(8), dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, dp(5), 0) }
                setOnClickListener { histFilter = key; renderPage() }
                TerminalTheme.styleText(this, if (on) palette.accent else palette.fg, 11f, true)
                TerminalTheme.applySharpBorder(
                    this, if (on) palette.accentSoft else palette.surface,
                    if (on) palette.accent else palette.border, dp(1)
                )
            })
        }
        box.addView(chipRow)

        val monthStart = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val threeMonthStart = Calendar.getInstance().apply {
            timeInMillis = monthStart; add(Calendar.MONTH, -2)
        }.timeInMillis
        val done = repo.getTasks().filter { it.isDone }
            .filter {
                when (histFilter) {
                    "month" -> it.completedAtMillis >= monthStart
                    "3m" -> it.completedAtMillis >= threeMonthStart
                    else -> true
                }
            }
            .sortedByDescending { it.completedAtMillis }
        if (done.isEmpty()) box.addView(emptyNote("history: 0 entri di rentang ini"))

        val groups = done.groupBy { startOfDay(it.completedAtMillis) }
        groups.forEach { (day, items) ->
            // $ hari ini · Jum, 18 Des 2026            [1]
            val head = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.BOTTOM
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(dp(1), dp(12), dp(1), dp(7)) }
            }
            head.addView(TextView(this).apply {
                text = "\$"
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, dp(6), 0) }
                TerminalTheme.styleText(this, palette.amber, 11.5f, true)
            })
            head.addView(TextView(this).apply {
                text = relDayLabel(day)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, dp(6), 0) }
                TerminalTheme.styleText(this, palette.accent, 11.5f, true)
            })
            head.addView(TextView(this).apply {
                text = "· " + SimpleDateFormat("EEE, dd MMM yyyy", idLocale).format(Date(day))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                TerminalTheme.styleText(this, palette.fgMuted, 11.5f, false)
            })
            head.addView(TextView(this).apply {
                text = "[${items.size}]"
                TerminalTheme.styleText(this, palette.fgMuted, 11.5f, true)
            })
            box.addView(head)

            // Garis timeline kiri + node kotak + kartu
            val list = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(dp(6), 0, 0, 0) }
            }
            items.forEachIndexed { i, t ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    if (i < items.lastIndex) setPadding(0, 0, 0, dp(5))
                }
                val nodeCol = FrameLayout(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(15), ViewGroup.LayoutParams.MATCH_PARENT)
                }
                nodeCol.addView(View(this).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(1), ViewGroup.LayoutParams.MATCH_PARENT)
                    setBackgroundColor(palette.border)
                })
                nodeCol.addView(View(this).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(11), dp(11)).apply {
                        setMargins(0, dp(11), 0, 0)
                    }
                    background = android.graphics.drawable.GradientDrawable().apply {
                        shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                        setColor(palette.bg)
                        setStroke(dp(2), palette.accent)
                    }
                })
                // node menjorok ke kiri garis seperti mockup (left:-21px dari kartu)
                nodeCol.getChildAt(1).translationX = -dp(5).toFloat()
                row.addView(nodeCol)
                val jam = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t.completedAtMillis))
                val meta = categoryNameOf(t.categoryCode).lowercase() + "  " + jam
                val repeatLine = if (t.repeatUnit != com.ciro.alarm.data.RepeatUnit.NONE)
                    "↻ ${repeatLabelOf(t)} · terakhir ${relDayLabel(day)}" else null
                row.addView(mockupTaskCard(t, meta, repeatLine, "DONE", strikeDone = false).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                list.addView(row)
            }
            box.addView(list)
        }
        box.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64))
        })
        frame.addView(scrollPage(box))
        frame.addView(addFabButton())
        return frame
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

        // ---------- IZIN ALARM: tinggal klik-klik ----------
        box.addView(label("\$ izin --alarm"))
        // Status anti-kill persis layar asli sebelum mockup.
        val nextAlarm = getSharedPreferences("ciro_alarm", Context.MODE_PRIVATE)
            .getLong("next_alarm", 0L)
        val nextAlarmText = if (nextAlarm > System.currentTimeMillis())
            SimpleDateFormat("EEE, d MMM yyyy HH:mm", Locale("id", "ID")).format(Date(nextAlarm))
        else "Belum ada"
        box.addView(label(
            "Battery Unrestricted: ${batteryUnrestricted()}\n" +
                "Exact Alarm: ${exactAlarmGranted()}\n" +
                "FullScreen Intent: ${fullScreenGranted()}\n" +
                "Alarm Berikutnya: $nextAlarmText",
            11f, palette.fg, false
        ))
        box.addView(antiKillButton("[ Minta Izin Anti-Kill ]") { requestAntiKill() })
        box.addView(antiKillButton("[ Test Alarm 5 Detik ]") { testAlarm5Detik() })
        box.addView(label("// klik baris yang [ ] buat mengaktifkan", 10f, palette.fgMuted, false))
        box.addView(permissionRow("alarm tepat waktu", exactAlarmGranted()) { requestExactAlarm() })
        box.addView(permissionRow("notifikasi", notificationsGranted()) { requestNotifications() })
        box.addView(permissionRow("layar penuh", fullScreenGranted()) { requestFullScreen() })
        box.addView(permissionRow("baterai tanpa batas", batteryUnrestricted()) { requestBattery() })
        box.addView(permissionRow("tampil di atas aplikasi lain", overlayGranted()) { requestOverlay() })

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


    // ---------- IZIN ----------
    private fun permissionRow(name: String, granted: Boolean, onActivate: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(5)) }
            setOnClickListener { if (granted) toastInfo("$name: sudah aktif") else onActivate() }
        }
        TerminalTheme.applySharpBorder(
            row,
            if (granted) palette.accentSoft else palette.surface,
            if (granted) palette.accent else palette.border
        )
        row.addView(TextView(this).apply {
            text = if (granted) "[x]" else "[ ]"
            setPadding(0, 0, dp(7), 0)
            TerminalTheme.styleText(this, if (granted) palette.accent else palette.amber, 11f, true)
        })
        row.addView(TextView(this).apply {
            text = name
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            TerminalTheme.styleText(this, palette.fg, 11.5f)
        })
        row.addView(TextView(this).apply {
            text = if (granted) "AKTIF" else "AKTIFKAN >"
            setPadding(dp(6), dp(2), dp(6), dp(2))
            TerminalTheme.styleText(
                this, if (granted) palette.accent else palette.amber, 9.5f, true
            )
            TerminalTheme.applySharpBorder(
                this, palette.surface, if (granted) palette.accent else palette.amber, 1
            )
        })
        return row
    }

    private fun packageUri(): Uri = Uri.parse("package:$packageName")

    private fun openSettings(intent: Intent) {
        runCatching { startActivity(intent) }
            .onFailure { toastInfo("pengaturan izin tidak bisa dibuka di HP ini") }
    }

    private fun exactAlarmGranted(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            (getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()

    private fun requestExactAlarm() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            openSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri()))
        }
    }

    private fun notificationsGranted(): Boolean =
        NotificationManagerCompat.from(this).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED)

    private fun requestNotifications() {
        val prefs = getSharedPreferences("ciro_alarm", Context.MODE_PRIVATE)
        if (Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("notif_asked", false)) {
            prefs.edit().putBoolean("notif_asked", true).apply()
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF
            )
        } else {
            // Sudah pernah ditolak permanen / notif mati dari pengaturan: buka halaman notif app.
            openSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    private fun fullScreenGranted(): Boolean =
        Build.VERSION.SDK_INT < 34 ||
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .canUseFullScreenIntent()

    private fun requestFullScreen() {
        if (Build.VERSION.SDK_INT >= 34) {
            openSettings(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, packageUri()))
        }
    }

    private fun batteryUnrestricted(): Boolean =
        (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .isIgnoringBatteryOptimizations(packageName)

    private fun requestBattery() {
        openSettings(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri()))
    }

    private fun overlayGranted(): Boolean = Settings.canDrawOverlays(this)

    private fun requestOverlay() {
        openSettings(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, packageUri()))
    }

    private fun antiKillButton(text: String, onClick: () -> Unit): View =
        TextView(this).apply {
            this.text = text
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(9), dp(10), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(6)) }
            TerminalTheme.styleText(this, palette.accent, 12f, true)
            TerminalTheme.applySharpBorder(this, palette.accentSoft, palette.accent)
            setOnClickListener { onClick() }
        }

    // Minta izin anti-kill berurutan seperti layar asli: satu klik membuka
    // pengaturan izin pertama yang masih kurang (baterai -> exact -> full screen).
    private fun requestAntiKill() {
        when {
            !batteryUnrestricted() -> requestBattery()
            !exactAlarmGranted() -> requestExactAlarm()
            !fullScreenGranted() -> requestFullScreen()
            else -> toastInfo("izin anti-kill sudah aktif semua")
        }
    }

    // Test alarm pola asli: setAlarmClock 5 detik lagi, requestCode 1001/1002,
    // tulis next_alarm (sama seperti BootReceiver asli).
    private fun testAlarm5Detik() {
        val nextAlarm = System.currentTimeMillis() + 5_000L
        getSharedPreferences("ciro_alarm", Context.MODE_PRIVATE)
            .edit().putLong("next_alarm", nextAlarm).apply()
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            this, 1001, Intent(this, AlarmReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val showPi = PendingIntent.getActivity(
            this, 1002, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.setAlarmClock(AlarmManager.AlarmClockInfo(nextAlarm, showPi), pi)
        toastInfo("test alarm bunyi 5 detik lagi")
        renderAll()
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
        private const val REQ_NOTIF = 7001
        fun startOfDay(ms: Long): Long = Calendar.getInstance().apply {
            timeInMillis = ms
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
}
