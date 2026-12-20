package com.ciro.alarm

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Typeface
import android.text.SpannableString
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.ciro.alarm.data.Category
import com.ciro.alarm.data.RepeatBasis
import com.ciro.alarm.data.RepeatUnit
import com.ciro.alarm.data.TaskItem
import com.ciro.alarm.data.TaskRepository
import com.ciro.alarm.data.TerminalThemeMode
import com.ciro.alarm.data.deleteCategory
import com.ciro.alarm.sync.BackupManager
import com.ciro.alarm.ui.DashedTagSpan
import com.ciro.alarm.ui.FlowLayout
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
import kotlin.math.abs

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
    private var calMode = "bulan" // bulan | harian | daftar

    // Kursor "_" header berkedip seperti mockup.
    private var headerTitle: TextView? = null
    // Label jam sekarang di Kalender Harian ikut berkedip.
    private var calNowHourLabel: TextView? = null
    // Header "$ now <tanggal>, HH:mm" Kalender: jamnya jalan terus.
    private var calNowLabel: TextView? = null
    private var cursorOn = true
    private val cursorHandler = Handler(Looper.getMainLooper())
    private val cursorBlink = object : Runnable {
        override fun run() {
            cursorOn = !cursorOn
            headerTitle?.text = TerminalTheme.amberDollar(
                if (cursorOn) " \$ ciro@task:~_" else " \$ ciro@task:~ ", palette
            )
            calNowHourLabel?.alpha = if (cursorOn) 1f else 0.15f
            if (::palette.isInitialized) calNowLabel?.text = calNowText()
            cursorHandler.postDelayed(this, 530)
        }
    }

    // views halaman Tasks (dibuat ulang tiap renderPage)
    private var adapter: TaskAdapter? = null
    private var chipRow: LinearLayout? = null

    private val pages = listOf("Tasks", "Kalender", "Matriks", "Stats", "Profil")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = TaskRepository(this)
        calMode = settingsPrefs().getString("cal_mode", "bulan") ?: "bulan"
        intent?.getStringExtra("theme")?.let { t ->
            runCatching { TerminalThemeMode.valueOf(t) }.getOrNull()?.let { repo.setThemeMode(it) }
        }
        buildShell()
        if (intent?.getBooleanExtra("open_form", false) == true) {
            startActivity(Intent(this, TaskFormActivity::class.java))
        }
    }

    override fun onDestroy() {
        cursorHandler.removeCallbacks(cursorBlink)
        super.onDestroy()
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

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == REQ_RESTORE_BACKUP) {
            handleRestoreFile(uri)
            return
        }
        if (requestCode != REQ_IMPORT_SOUND) return
        runCatching {
            contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        val name = displayName(uri) ?: "Nada impor"
        // Target impor disimpan sebelum pemilih file dibuka:
        // -1 = nada default, 0..3 = nada khusus prioritas itu.
        val importTarget = settingsPrefs().getInt("sound_import_target", -1)
        val editor = settingsPrefs().edit().remove("sound_import_target")
        if (importTarget in 0..3) {
            editor.putString("sound_prio_${importTarget}_custom_uri", uri.toString())
                .putString("sound_prio_${importTarget}_custom_name", name)
                .putString("sound_prio_$importTarget", "custom")
            toastInfo(
                "nada prioritas " +
                    listOf("Tanpa", "Rendah", "Sedang", "Tinggi")[importTarget] + ": $name"
            )
        } else {
            editor.putString("sound_custom_uri", uri.toString())
                .putString("sound_custom_name", name)
                .putString("sound_sel", "custom")
            toastInfo("nada impor: $name")
        }
        editor.apply()
        if (::root.isInitialized) renderAll()
    }


    private fun displayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        }
    }.getOrNull()

    /**
     * Restore dari file backup (.cirotask / .json, mis. unduhan Telegram):
     * baca + parse dulu, tampilkan konfirmasi isi file, baru timpa data.
     * File tidak valid ditolak tanpa mengubah apa pun.
     */
    private fun handleRestoreFile(uri: Uri) {
        val fileName = displayName(uri) ?: "file backup"
        val raw = runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                val bytes = input.readBytes()
                require(bytes.size <= 10 * 1024 * 1024) { "file terlalu besar" }
                String(bytes, Charsets.UTF_8)
            } ?: throw IllegalStateException("file tidak bisa dibaca")
        }.getOrElse {
            toastInfo("gagal baca file: ${it.message ?: "tidak dikenal"}")
            return
        }
        val backup = runCatching { repo.parseBackupJson(raw) }.getOrElse {
            toastInfo("bukan backup CiroTask valid: ${it.message ?: "format tidak dikenal"}")
            return
        }
        val exported = if (backup.exportedAtMillis > 0)
            "\ndibuat: " + SimpleDateFormat("d MMM yyyy HH:mm", Locale("id", "ID"))
                .format(Date(backup.exportedAtMillis))
        else ""
        val cats = backup.categories?.let { "\nkategori: ${it.size}" } ?: ""
        AlertDialog.Builder(this)
            .setTitle("Restore backup?")
            .setMessage(
                "file: $fileName$exported\n" +
                    "task: ${backup.tasks.size} " +
                    "(${backup.doneCount} selesai, ${backup.notDoneCount} belum)$cats\n\n" +
                    "Task, kategori, dan pengaturan sekarang akan DITIMPA isi file ini."
            )
            .setPositiveButton("Restore") { _, _ ->
                // Cegah upload data lama yang masih menunggu debounce.
                BackupManager.cancelPendingBackup()
                repo.applyRestore(backup)
                BackupManager.recordRestore(
                    this, fileName, backup.tasks.size, backup.doneCount
                )
                AlarmScheduler.rescheduleNearest(this)
                toastInfo("restore beres: ${backup.tasks.size} task dimuat")
                if (::root.isInitialized) renderAll()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildShell() {
        palette = TerminalTheme.palette(repo.getThemeMode())
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setContentView(root)

        // Header: [~/ct] $ ciro@task:~_        (theme) (bell) (dots)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(7), dp(10), dp(7))
        }
        val logo = TextView(this).apply {
            text = "~/ct"
            gravity = Gravity.CENTER
            letterSpacing = 0.04f
            minHeight = dp(24)
            setPadding(dp(7), 0, dp(7), 0)
        }
        logo.tag = "logo"
        val title = TextView(this).apply {
            text = " \$ ciro@task:~_"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        title.tag = "title"
        headerTitle = title
        val themeBtn = iconBtn(R.drawable.ic_moon, "Tema") {
            val modes = TerminalThemeMode.values()
            repo.setThemeMode(modes[(repo.getThemeMode().ordinal + 1) % modes.size])
            renderAll()
        }
        val bell = iconBtn(R.drawable.ic_bell, "Alarm") {
            startActivity(Intent(this, AlarmActivity::class.java).apply {
                putExtra(AlarmScheduler.EXTRA_TEST, true)
            })
        }
        val dotsBtn = iconBtn(R.drawable.ic_dots, "Profil") { page = "Profil"; renderAll() }
        header.addView(logo); header.addView(title)
        header.addView(themeBtn); header.addView(bell); header.addView(dotsBtn)
        root.addView(header)
        root.addView(hairline("hline_header"))

        // Tab atas horizontal
        topTabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(6), 0, dp(6), 0)
        }
        root.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(topTabs)
        })
        root.addView(hairline("hline_tabs"))

        content = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(content)

        // Nav bawah ./Task ./Kalender ... (tanpa spasi)
        bottomNav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(8), dp(4), dp(8), dp(8)) }
        }
        root.addView(bottomNav)

        renderAll()
        cursorHandler.removeCallbacks(cursorBlink)
        cursorHandler.postDelayed(cursorBlink, 530)
    }

    private fun hairline(tag: String): View = View(this).apply {
        this.tag = tag
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
    }

    private fun iconBtn(iconRes: Int, desc: String, onClick: () -> Unit): FrameLayout =
        FrameLayout(this).apply {
            contentDescription = desc
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                .apply { setMargins(dp(8), 0, 0, 0) }
            addView(ImageView(this@MainActivity).apply {
                setImageResource(iconRes)
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER)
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
        TerminalTheme.applySharpBorder(box, palette.surface, palette.border, dp(1))
        (box.getChildAt(0) as ImageView).setColorFilter(palette.fg)
    }

    private fun renderAll() {
        palette = TerminalTheme.palette(repo.getThemeMode())
        TerminalTheme.applySystemBars(window, palette)
        root.setBackgroundColor(palette.bg)
        // header
        val header = root.getChildAt(0) as LinearLayout
        val logo = header.getChildAt(0) as TextView
        TerminalTheme.styleText(logo, palette.onAccent, 10.9f, true)
        TerminalTheme.applySharpBorder(logo, palette.accent, palette.accent, dp(1))
        (header.getChildAt(1) as TextView).apply {
            text = TerminalTheme.amberDollar(
                if (cursorOn) " \$ ciro@task:~_" else " \$ ciro@task:~ ", palette
            )
            TerminalTheme.styleText(this, palette.accent, 13.8f, true)
            letterSpacing = -0.01f
        }
        styleIconBtn(header.getChildAt(2) as FrameLayout)
        styleIconBtn(header.getChildAt(3) as FrameLayout)
        styleIconBtn(header.getChildAt(4) as FrameLayout)
        root.findViewWithTag<View>("hline_header")?.setBackgroundColor(palette.border)
        root.findViewWithTag<View>("hline_tabs")?.setBackgroundColor(palette.border)

        renderTabs()
        renderPage()
        renderBottomNav()
    }

    private fun renderTabs() {
        topTabs.removeAllViews()
        pages.forEach { p ->
            val active = p == page
            val color = if (active) palette.accent else palette.fgMuted
            val tv = TextView(this).apply {
                TerminalTheme.styleText(this, color, 11.8f, active)
                letterSpacing = 0.01f
                setPadding(dp(9), dp(7), dp(9), dp(7))
                val s = SpannableString("> $p")
                s.setSpan(ForegroundColorSpan(ColorUtils.setAlphaComponent(color, 128)), 0, 2, 0)
                text = s
            }
            val underline = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2))
                setBackgroundColor(if (active) palette.accent else android.graphics.Color.TRANSPARENT)
            }
            val tab = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
                addView(tv)
                addView(underline)
                setOnClickListener { page = p; renderAll() }
            }
            topTabs.addView(tab)
        }
    }

    private fun renderBottomNav() {
        bottomNav.removeAllViews()
        bottomNav.setPadding(dp(3), dp(3), dp(3), dp(3))
        TerminalTheme.applySharpBorder(bottomNav, palette.surface, palette.border, dp(1))
        pages.forEach { p ->
            val active = p == page
            val color = if (active) palette.accent else palette.fgMuted
            val tv = TextView(this).apply {
                gravity = Gravity.CENTER
                minHeight = dp(32)
                setPadding(dp(4), dp(5), dp(4), dp(5))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { page = p; renderAll() }
                TerminalTheme.styleText(this, color, 11.2f, active)
                // Bottom nav: ./Task ./Kalender ./Matrix ./Stats ./Profil, tanpa spasi.
                val navLabel = when (p) { "Tasks" -> "Task"; "Matriks" -> "Matrix"; else -> p }
                val s = SpannableString("./$navLabel")
                s.setSpan(ForegroundColorSpan(ColorUtils.setAlphaComponent(color, 153)), 0, 2, 0)
                s.setSpan(RelativeSizeSpan(0.94f), 0, 2, 0)
                text = s
                TerminalTheme.applySharpBorder(
                    this,
                    if (active) palette.surfaceAlt else android.graphics.Color.TRANSPARENT,
                    if (active) palette.accent else android.graphics.Color.TRANSPARENT,
                    dp(1)
                )
            }
            bottomNav.addView(tv)
        }
    }

    private fun renderPage() {
        content.removeAllViews()
        adapter = null; chipRow = null
        calNowLabel = null; calNowHourLabel = null
        when (page) {
            "Tasks" -> content.addView(tasksPage())
            "Kalender" -> content.addView(kalenderPage())
            "Matriks" -> content.addView(matrixPage())
            "Stats" -> content.addView(statsPage())
            else -> content.addView(profilPage())
        }
    }

    private fun scrollPage(inner: LinearLayout): ScrollView = ScrollView(this).apply {
        setBackgroundColor(palette.bg)
        addView(inner)
    }

    private fun pageBox(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(10), dp(10), dp(10), dp(12))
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
            setPadding(dp(10), dp(10), dp(10), 0)
        }

        // $ ~/tasks --all  [filter]  (kotak ikon corong di kanan, seperti mockup)
        val pathRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(30)
            ).apply { setMargins(0, dp(2), 0, dp(8)) }
        }
        val pathTv = TextView(this).apply {
            text = TerminalTheme.amberDollar("\$ ~/tasks --all", palette)
            setPadding(dp(9), dp(6), dp(9), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            gravity = Gravity.CENTER_VERTICAL
        }
        TerminalTheme.styleText(pathTv, palette.accent, 12.8f, true)
        TerminalTheme.applySharpBorder(pathTv, palette.surface, palette.border)
        val filterBtn = iconBtn(R.drawable.ic_filter, "Filter urutan") { showSortDialog() }
        filterBtn.layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            .apply { setMargins(dp(6), 0, 0, 0) }
        styleIconBtn(filterBtn)
        pathRow.addView(pathTv); pathRow.addView(filterBtn)
        col.addView(pathRow)

        chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(1), dp(2), dp(1), dp(8))
        }
        col.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        })

        val search = EditText(this).apply {
            hint = TerminalTheme.amberDollar("\$ grep task...", palette)
            setText(searchQuery)
            setSelection(searchQuery.length)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), 0, dp(9), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(32)
            ).apply { setMargins(0, dp(2), 0, dp(8)) }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {
                    searchQuery = s?.toString()?.trim() ?: ""
                    refreshTaskRows()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        TerminalTheme.styleText(search, palette.fg, 12.5f)
        search.setHintTextColor(palette.fgMuted)
        TerminalTheme.applySharpBorder(search, palette.surface, palette.border)
        col.addView(search)

        adapter = TaskAdapter(
            rows = emptyList(), palette = palette,
            categoryName = { code -> repo.getCategories().find { it.code == code }?.name ?: code },
            onToggleDone = { t ->
                if (t.isDone) {
                    val updated = t.copy(isDone = false, completedAtMillis = 0L)
                    repo.upsertTask(updated); AlarmScheduler.schedule(this, updated)
                } else {
                    val result = t.completeOccurrence()
                    result.forEach { repo.upsertTask(it) }
                    if (result.size > 1) AlarmScheduler.schedule(this, result[1])
                    else AlarmScheduler.cancel(this, result[0])
                }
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
            onDateClick = { t -> showDateMenu(t) },
            onSwipeComplete = { t ->
                val result = t.completeOccurrence()
                result.forEach { repo.upsertTask(it) }
                if (result.size > 1) AlarmScheduler.schedule(this, result[1])
                else AlarmScheduler.cancel(this, result[0])
                refreshTaskRows(); renderChips()
                Snackbar.make(root, "[x] ${t.title}", Snackbar.LENGTH_SHORT).show()
            },
            onSwipeDelete = { t ->
                AlarmScheduler.cancel(this, t); repo.deleteTask(t.id); refreshTaskRows(); renderChips()
                Snackbar.make(root, "[rm] ${t.title}", Snackbar.LENGTH_LONG)
                    .setAction("UNDO") { repo.upsertTask(t); AlarmScheduler.schedule(this, t); refreshTaskRows(); renderChips() }.show()
            },
            onPin = { t -> repo.upsertTask(t.copy(pinned = !t.pinned)); refreshTaskRows() },
            onWontDo = { t -> val w = t.copy(wontDo = true); repo.upsertTask(w); AlarmScheduler.cancel(this, w); refreshTaskRows() },
            onHeaderClick = { sectionKey ->
                val key = "collapse_task_$sectionKey"
                val prefs = settingsPrefs()
                prefs.edit().putBoolean(key, !prefs.getBoolean(key, false)).apply()
                refreshTaskRows()
            },
            // Jam task terdekat (border berputar) tiba: refresh supaya
            // border pindah ke task mendatang berikutnya + tanda terlewat.
            onNearestExpired = { refreshTaskRows() }
        )
        val recycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = this@MainActivity.adapter
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setPadding(0, 0, 0, dp(56))
            clipToPadding = false
        }
        col.addView(recycler)
        frame.addView(col)
        frame.addView(addFabButton())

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

    /**
     * Popup [TGL] ala TickTick: grid 3x3 pilihan tanggal cepat, bukan
     * edit full. Pilih Tanggal / Ulangi / Menunda membuka subpanel di
     * popup yang sama; tekan lama satu pilihan membuka edit full di
     * bagian terkait. Pilihan cepat mempertahankan jam lama.
     */
    private data class DateMenuCell(
        val iconRes: Int, val iconText: String? = null,
        val label: String, val sub: String = "",
        val enabled: Boolean = true,
        val section: String, val action: () -> Unit
    )

    private fun showDateMenu(task0: TaskItem) {
        val task = repo.getTasks().firstOrNull { it.id == task0.id } ?: task0
        val idLocale = Locale("id", "ID")
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            TerminalTheme.applySharpBorder(this, palette.surface, palette.accent, dp(2), 12f)
        }
        val headRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headRow.addView(TextView(this).apply {
            val sp = android.text.SpannableStringBuilder("$ tgl")
            sp.setSpan(ForegroundColorSpan(palette.amber), 0, 4, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sp.setSpan(StyleSpan(Typeface.BOLD), 0, 4, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text = sp
            TerminalTheme.styleText(this, palette.amber, 13f, true)
        })
        headRow.addView(TextView(this).apply {
            text = "\"" + task.title + "\""
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(dp(8), 0, dp(8), 0) }
            TerminalTheme.styleText(this, palette.accent, 13f, true)
        })
        headRow.addView(TextView(this).apply {
            text = if (task.dateMillis > 0)
                "[" + SimpleDateFormat("d MMM", idLocale).format(Date(task.dateMillis)) +
                (if (task.timeHour >= 0) String.format(idLocale, " %02d:%02d", task.timeHour, task.timeMinute) else "") + "]"
            else "[tanpa tanggal]"
            TerminalTheme.styleText(this, palette.fgMuted, 10.5f, true)
        })
        headRow.addView(TextView(this).apply {
            text = if (task.isDone) "[x]" else "[ ]"
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(3), dp(6), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(8), 0, 0, 0) }
            TerminalTheme.styleText(this, if (task.isDone) palette.amber else palette.accent, 11.5f, true)
            TerminalTheme.applySharpBorder(this, palette.surfaceAlt, palette.border, dp(1), 6f)
            setOnClickListener {
                val cur = repo.getTasks().firstOrNull { it.id == task.id } ?: task
                toggleTaskDone(cur)
                val now = repo.getTasks().firstOrNull { it.id == task.id } ?: cur
                text = if (now.isDone) "[x]" else "[ ]"
                TerminalTheme.styleText(this, if (now.isDone) palette.amber else palette.accent, 11.5f, true)
            }
        })
        container.addView(headRow)
        container.addView(dashedLine(palette.border).apply {
            (layoutParams as? LinearLayout.LayoutParams)?.setMargins(0, dp(10), 0, dp(2))
        })
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(content)
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        footer.addView(dashedLine(palette.border))
        footer.addView(TextView(this).apply {
            val sp = android.text.SpannableStringBuilder("// ")
            sp.setSpan(ForegroundColorSpan(palette.amber), 0, 3, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sp.setSpan(StyleSpan(Typeface.BOLD), 0, 3, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sp.append("Tekan lama untuk menyesuaikan pengaturan.")
            text = sp
            setPadding(dp(6), dp(9), 0, 0)
            TerminalTheme.styleText(this, palette.fgMuted, 10.5f, false)
        })
        container.addView(footer)

        val dialog = AlertDialog.Builder(this).setView(container).create()

        fun openFull(section: String) {
            dialog.dismiss()
            startActivity(
                Intent(this, TaskFormActivity::class.java)
                    .putExtra("task_id", task.id)
                    .putExtra("jump_section", section)
            )
        }
        fun closeApply(updated: TaskItem, msg: String) {
            repo.upsertTask(updated)
            AlarmScheduler.schedule(this, updated)
            refreshTaskRows(); renderChips()
            toastInfo(msg)
            dialog.dismiss()
        }
        fun dayAt(offsetDays: Int): Long = Calendar.getInstance().apply {
            timeInMillis = startOfDay(System.currentTimeMillis())
            add(Calendar.DAY_OF_YEAR, offsetDays)
        }.timeInMillis
        fun applyDay(day: Long, hour: Int = task.timeHour, minute: Int = task.timeMinute, msg: String) {
            // Kustom tanggal tertentu: tanggal kejadian ini diganti di
            // daftarnya, bukan ditinggal basi.
            val selected = if (task.repeatBasis == RepeatBasis.SELECTED_DATE) {
                val old = startOfDay(task.dateMillis)
                (task.repeatSelectedDates.map { startOfDay(it) }.filter { it != old } + day)
                    .distinct().sorted()
            } else task.repeatSelectedDates
            closeApply(
                task.copy(
                    dateMillis = day, timeHour = hour, timeMinute = minute,
                    repeatSelectedDates = selected,
                    reminderEnabled = task.reminderMinutes >= 0,
                    snoozeUntilMillis = 0L
                ), msg
            )
        }
        fun clearDate() = closeApply(
            task.copy(
                dateMillis = 0L, timeHour = -1, timeMinute = -1,
                reminderEnabled = false, constantReminder = false, snoozeUntilMillis = 0L
            ), "tanggal dibersihkan"
        )
        fun skipRecurrence() {
            val next = task.nextRepeatMillis(
                if (task.dateMillis > 0) task.dateMillis else System.currentTimeMillis()
            )
            if (next == null) {
                toastInfo("tidak ada kejadian berikutnya")
                return
            }
            closeApply(
                task.copy(
                    dateMillis = next, snoozeUntilMillis = 0L,
                    subtasks = task.subtasks.map { it.copy(isDone = false) }
                ),
                "dilewati ke " + SimpleDateFormat("EEE, d MMM", idLocale).format(Date(next))
            )
        }
        fun setRepeat(unit: RepeatUnit, days: List<Int>, msg: String) {
            val dueDay = if (task.dateMillis > 0) startOfDay(task.dateMillis) else dayAt(0)
            closeApply(
                task.copy(
                    dateMillis = dueDay,
                    reminderEnabled = task.reminderMinutes >= 0,
                    repeatUnit = unit, repeatInterval = 1, repeatBasis = RepeatBasis.DUE_DATE,
                    repeatDays = days, repeatSkipWeekend = false,
                    repeatMonthMode = "DATE", repeatMonthDay = 0, repeatWeekOrdinal = 1,
                    repeatWeekDay = Calendar.getInstance().apply { timeInMillis = dueDay }
                        .get(Calendar.DAY_OF_WEEK),
                    repeatWorkdayLast = false, repeatYearMonth = -1, repeatYearMode = "DATE",
                    repeatSelectedDates = emptyList(), snoozeUntilMillis = 0L
                ), msg
            )
        }
        fun snooze(minutes: Int, msg: String) {
            AlarmScheduler.snooze(this, task, minutes.coerceAtLeast(1))
            refreshTaskRows(); renderChips()
            toastInfo(msg)
            dialog.dismiss()
        }

        lateinit var renderGrid: () -> Unit

        fun optionRow(label: String, sub: String, selected: Boolean, action: () -> Unit): View {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(9), dp(10), dp(9))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(5)) }
                TerminalTheme.applySharpBorder(
                    this, if (selected) palette.accentSoft else palette.surfaceAlt,
                    if (selected) palette.accent else palette.border, dp(1), 8f
                )
                isClickable = true
                setOnClickListener { action() }
            }
            row.addView(TextView(this).apply {
                text = if (selected) "[x]" else "[ ]"
                TerminalTheme.styleText(this, palette.accent, 11f, true)
            })
            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(dp(9), 0, 0, 0) }
            }
            texts.addView(TextView(this).apply {
                text = label
                TerminalTheme.styleText(this, palette.fg, 12f, true)
            })
            if (sub.isNotEmpty()) texts.addView(TextView(this).apply {
                text = sub
                setPadding(0, dp(2), 0, 0)
                TerminalTheme.styleText(this, palette.fgMuted, 10.5f, false)
            })
            row.addView(texts)
            return row
        }
        fun subHeader(title: String) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(8)) }
            }
            row.addView(TextView(this).apply {
                text = "‹ kembali"
                setPadding(dp(8), dp(5), dp(8), dp(5))
                isClickable = true
                TerminalTheme.styleText(this, palette.accent, 11f, true)
                TerminalTheme.applySharpBorder(this, palette.surfaceAlt, palette.border, dp(1), 8f)
                setOnClickListener { renderGrid() }
            })
            row.addView(TextView(this).apply {
                text = title
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(dp(10), 0, 0, 0) }
                TerminalTheme.styleText(this, palette.fg, 12.5f, true)
            })
            content.addView(row)
        }

        fun showRepeat() {
            content.removeAllViews()
            footer.visibility = View.GONE
            subHeader("Ulangi")
            val workdays = listOf(
                Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY,
                Calendar.THURSDAY, Calendar.FRIDAY
            )
            val dueWeekday = Calendar.getInstance().apply {
                timeInMillis = if (task.dateMillis > 0) task.dateMillis else System.currentTimeMillis()
            }.get(Calendar.DAY_OF_WEEK)
            val isCustom = task.isRecurring() && !(
                task.repeatBasis == RepeatBasis.DUE_DATE && task.repeatInterval == 1 &&
                    !task.repeatSkipWeekend && task.repeatMonthMode == "DATE" &&
                    task.repeatMonthDay == 0 && task.repeatYearMode == "DATE" &&
                    task.repeatYearMonth < 0 && task.repeatSelectedDates.isEmpty() &&
                    (task.repeatUnit == RepeatUnit.MONTH || task.repeatUnit == RepeatUnit.YEAR ||
                        (task.repeatUnit == RepeatUnit.DAY &&
                            (task.repeatDays.isEmpty() || task.repeatDays.containsAll(workdays))) ||
                        (task.repeatUnit == RepeatUnit.WEEK && task.repeatDays.size <= 1))
                )
            content.addView(optionRow("Tidak berulang", "", !task.isRecurring()) {
                setRepeat(RepeatUnit.NONE, emptyList(), "pengulangan dimatikan")
            })
            content.addView(optionRow(
                "Harian", "tiap hari",
                task.repeatUnit == RepeatUnit.DAY && task.repeatDays.isEmpty() && !isCustom
            ) { setRepeat(RepeatUnit.DAY, emptyList(), "berulang harian") })
            content.addView(optionRow(
                "Setiap hari kerja", "Sen–Jum",
                task.repeatUnit == RepeatUnit.DAY && task.repeatDays.containsAll(workdays) && !isCustom
            ) { setRepeat(RepeatUnit.DAY, workdays, "berulang Sen–Jum") })
            content.addView(optionRow(
                "Mingguan", "tiap minggu di hari yang sama",
                task.repeatUnit == RepeatUnit.WEEK && !isCustom
            ) { setRepeat(RepeatUnit.WEEK, listOf(dueWeekday), "berulang mingguan") })
            content.addView(optionRow(
                "Bulanan", "tiap bulan di tanggal yang sama",
                task.repeatUnit == RepeatUnit.MONTH && !isCustom
            ) { setRepeat(RepeatUnit.MONTH, emptyList(), "berulang bulanan") })
            content.addView(optionRow(
                "Tahunan", "tiap tahun di tanggal yang sama",
                task.repeatUnit == RepeatUnit.YEAR && !isCustom
            ) { setRepeat(RepeatUnit.YEAR, emptyList(), "berulang tahunan") })
            content.addView(optionRow(
                "Kustom…", "atur lengkap di edit full", isCustom
            ) { openFull("ulangi") })
        }

        fun showSnooze() {
            content.removeAllViews()
            footer.visibility = View.GONE
            subHeader("Menunda")
            listOf(10 to "10 menit", 30 to "30 menit", 60 to "1 jam", 180 to "3 jam")
                .forEach { (mins, label) ->
                    content.addView(optionRow(label, "", false) {
                        snooze(mins, "ditunda $label")
                    })
                }
            val tomorrow9 = Calendar.getInstance().apply {
                timeInMillis = dayAt(1)
                set(Calendar.HOUR_OF_DAY, 9)
            }.timeInMillis
            val mins = ((tomorrow9 - System.currentTimeMillis() + 59_999L) / 60_000L).toInt()
            content.addView(optionRow("Besok 09:00", "", false) {
                snooze(mins, "ditunda s/d besok 09:00")
            })
        }

        fun showPick() {
            var selectedDay = if (task.dateMillis > 0) startOfDay(task.dateMillis) else dayAt(0)
            var hour = task.timeHour
            var minute = task.timeMinute
            val cursor = Calendar.getInstance().apply {
                timeInMillis = selectedDay
                set(Calendar.DAY_OF_MONTH, 1)
            }
            lateinit var renderPick: () -> Unit
            renderPick = {
                content.removeAllViews()
                footer.visibility = View.GONE
                subHeader("Pilih Tanggal")
                val nav = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, 0, 0, dp(6)) }
                }
                fun navBtn(label: String, delta: Int) = TextView(this).apply {
                    text = label
                    gravity = Gravity.CENTER
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    isClickable = true
                    TerminalTheme.styleText(this, palette.accent, 14f, true)
                    TerminalTheme.applySharpBorder(this, palette.surfaceAlt, palette.border, dp(1), 8f)
                    setOnClickListener { cursor.add(Calendar.MONTH, delta); renderPick() }
                }
                nav.addView(navBtn("‹", -1))
                nav.addView(TextView(this).apply {
                    text = SimpleDateFormat("MMMM yyyy", idLocale).format(cursor.time)
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    TerminalTheme.styleText(this, palette.fg, 12.5f, true)
                })
                nav.addView(navBtn("›", 1))
                content.addView(nav)

                val dayNames = listOf("Sen", "Sel", "Rab", "Kam", "Jum", "Sab", "Min")
                val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                dayNames.forEach { name ->
                    head.addView(TextView(this).apply {
                        text = name
                        gravity = Gravity.CENTER
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        TerminalTheme.styleText(this, palette.amber, 10f, true)
                    })
                }
                content.addView(head)

                val first = (cursor.clone() as Calendar).apply { set(Calendar.DAY_OF_MONTH, 1) }
                // Senin = kolom 0.
                val lead = (first.get(Calendar.DAY_OF_WEEK) + 5) % 7
                val gridStart = (first.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -lead) }
                val today = dayAt(0)
                for (week in 0 until 6) {
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(0, dp(2), 0, 0) }
                    }
                    for (dow in 0 until 7) {
                        val cellCal = (gridStart.clone() as Calendar).apply {
                            add(Calendar.DAY_OF_YEAR, week * 7 + dow)
                        }
                        val cellDay = startOfDay(cellCal.timeInMillis)
                        val inMonth = cellCal.get(Calendar.MONTH) == cursor.get(Calendar.MONTH)
                        val selected = cellDay == selectedDay
                        row.addView(TextView(this).apply {
                            text = cellCal.get(Calendar.DAY_OF_MONTH).toString()
                            gravity = Gravity.CENTER
                            setPadding(0, dp(7), 0, dp(7))
                            alpha = if (inMonth) 1f else 0.35f
                            isClickable = true
                            layoutParams = LinearLayout.LayoutParams(
                                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                            ).apply { setMargins(dp(1), 0, dp(1), 0) }
                            TerminalTheme.styleText(
                                this, if (selected) palette.onAccent else palette.fg, 11.5f, selected
                            )
                            TerminalTheme.applySharpBorder(
                                this,
                                if (selected) palette.accent else palette.surfaceAlt,
                                if (cellDay == today && !selected) palette.accent else palette.border,
                                dp(1), 8f
                            )
                            setOnClickListener {
                                selectedDay = cellDay
                                cursor.timeInMillis = cellDay
                                cursor.set(Calendar.DAY_OF_MONTH, 1)
                                renderPick()
                            }
                        })
                    }
                    content.addView(row)
                }

                content.addView(TextView(this).apply {
                    text = SimpleDateFormat("EEE, d MMM yyyy", idLocale).format(Date(selectedDay)) +
                        if (hour >= 0) String.format(idLocale, " · %02d:%02d", hour, minute) else " · tanpa jam"
                    gravity = Gravity.CENTER
                    setPadding(0, dp(10), 0, dp(6))
                    TerminalTheme.styleText(this, palette.accent, 11.5f, true)
                })
                val timeOptions = listOf<Pair<String, Pair<Int, Int>?>>(
                    "Tanpa jam" to null,
                    "09:00" to (9 to 0), "12:00" to (12 to 0),
                    "15:00" to (15 to 0), "18:00" to (18 to 0), "20:00" to (20 to 0)
                )
                timeOptions.chunked(3).forEach { chunk ->
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(0, 0, 0, dp(5)) }
                    }
                    chunk.forEach { (label, hm) ->
                        val selected = if (hm == null) hour < 0 else hour == hm.first && minute == hm.second
                        row.addView(TextView(this).apply {
                            text = label
                            gravity = Gravity.CENTER
                            setPadding(0, dp(7), 0, dp(7))
                            isClickable = true
                            layoutParams = LinearLayout.LayoutParams(
                                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                            ).apply { setMargins(dp(2), 0, dp(2), 0) }
                            TerminalTheme.styleText(
                                this, if (selected) palette.onAccent else palette.fg, 11f, selected
                            )
                            TerminalTheme.applySharpBorder(
                                this, if (selected) palette.accent else palette.surfaceAlt,
                                palette.border, dp(1), 8f
                            )
                            setOnClickListener {
                                if (hm == null) { hour = -1; minute = -1 }
                                else { hour = hm.first; minute = hm.second }
                                renderPick()
                            }
                        })
                    }
                    content.addView(row)
                }
                val actions = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, dp(3), 0, 0) }
                }
                actions.addView(TextView(this).apply {
                    text = "atur jam…"
                    gravity = Gravity.CENTER
                    setPadding(0, dp(9), 0, dp(9))
                    isClickable = true
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { setMargins(0, 0, dp(4), 0) }
                    TerminalTheme.styleText(this, palette.fg, 11.5f, true)
                    TerminalTheme.applySharpBorder(this, palette.surfaceAlt, palette.border, dp(1), 8f)
                    setOnClickListener {
                        TimePickerDialog(
                            this@MainActivity,
                            { _, h, m -> hour = h; minute = m; renderPick() },
                            if (hour >= 0) hour else 9,
                            if (minute >= 0) minute else 0,
                            true
                        ).show()
                    }
                })
                actions.addView(TextView(this).apply {
                    text = "[ simpan ]"
                    gravity = Gravity.CENTER
                    setPadding(0, dp(9), 0, dp(9))
                    isClickable = true
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { setMargins(dp(4), 0, 0, 0) }
                    TerminalTheme.styleText(this, palette.onAccent, 11.5f, true)
                    TerminalTheme.applySharpBorder(this, palette.accent, palette.accent, dp(1), 8f)
                    setOnClickListener {
                        applyDay(
                            selectedDay, hour, minute,
                            "tanggal: " + SimpleDateFormat("EEE, d MMM", idLocale).format(Date(selectedDay))
                        )
                    }
                })
                content.addView(actions)
            }
            renderPick()
        }

        renderGrid = {
            content.removeAllViews()
            footer.visibility = View.VISIBLE
            val todayCal = Calendar.getInstance()
            val nextMondayOffset = run {
                val dow = todayCal.get(Calendar.DAY_OF_WEEK)
                val diff = (Calendar.MONDAY - dow + 7) % 7
                if (diff == 0) 7 else diff
            }
            fun fmtDay(day: Long) = SimpleDateFormat("d MMM", idLocale).format(Date(day))
            val curTime = if (task.timeHour >= 0)
                String.format(idLocale, "%02d:%02d", task.timeHour, task.timeMinute) else "tanpa jam"
            val cells = listOf(
                DateMenuCell(0, "[${todayCal.get(Calendar.DAY_OF_MONTH)}]", "Hari ini",
                    "${fmtDay(dayAt(0))} · $curTime", section = "tanggal") { applyDay(dayAt(0), msg = "hari ini") },
                DateMenuCell(R.drawable.ic_cal_sun_up, null, "Besok",
                    "${fmtDay(dayAt(1))} · $curTime", section = "tanggal") { applyDay(dayAt(1), msg = "besok") },
                DateMenuCell(0, "Sen", "Senin depan",
                    "${fmtDay(dayAt(nextMondayOffset))} · $curTime", section = "tanggal") { applyDay(dayAt(nextMondayOffset), msg = "Senin depan") },
                DateMenuCell(R.drawable.ic_cal_grid, null, "Pilih Tanggal",
                    if (task.dateMillis > 0) "${fmtDay(startOfDay(task.dateMillis))} $curTime" else "tanpa tanggal",
                    section = "tanggal") { showPick() },
                DateMenuCell(R.drawable.ic_cal_skip, null, "Lewati\nKembaliannya",
                    if (task.isRecurring()) "ke kejadian berikutnya" else "tidak berulang",
                    enabled = task.isRecurring(), section = "ulangi") { skipRecurrence() },
                DateMenuCell(R.drawable.ic_cal_x, null, "Bersihkan", "hapus tanggal", section = "tanggal") { clearDate() },
                DateMenuCell(R.drawable.ic_cal_loop, null, "Ulangi",
                    task.repeatLabel().ifEmpty { "tidak berulang" }, section = "ulangi") { showRepeat() },
                DateMenuCell(R.drawable.ic_cal_sun_down, null, "Hari ini Sore",
                    "${fmtDay(dayAt(0))} · 18:00", section = "tanggal") { applyDay(dayAt(0), 18, 0, "hari ini sore 18:00") },
                DateMenuCell(R.drawable.ic_cal_clock, null, "Menunda", "+1 jam · besok · …", section = "pengingat") { showSnooze() }
            )
            cells.chunked(3).forEach { chunk ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, dp(16), 0, 0) }
                }
                chunk.forEach { cell ->
                    val col = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        alpha = if (cell.enabled) 1f else 0.45f
                        isClickable = true; isLongClickable = true
                        setOnClickListener {
                            if (cell.enabled) cell.action()
                            else toastInfo("hanya untuk task berulang")
                        }
                        setOnLongClickListener { openFull(cell.section); true }
                    }
                    val iconBox = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(dp(44), dp(38))
                        TerminalTheme.applySharpBorder(
                            this, palette.bg,
                            if (cell.enabled) palette.amber else palette.border, dp(2), 9f
                        )
                    }
                    iconBox.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(14), dp(2)).apply { setMargins(0, dp(6), 0, 0) }
                        setBackgroundColor(if (cell.enabled) palette.amber else palette.fgMuted)
                    })
                    if (cell.iconText != null) {
                        iconBox.addView(TextView(this).apply {
                            text = cell.iconText
                            gravity = Gravity.CENTER
                            includeFontPadding = false
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
                            ).apply { setMargins(0, 0, 0, dp(3)) }
                            TerminalTheme.styleText(
                                this, if (cell.enabled) palette.amber else palette.fgMuted, 13f, true
                            )
                        })
                    } else {
                        iconBox.addView(ImageView(this).apply {
                            setImageResource(cell.iconRes)
                            imageTintList = ColorStateList.valueOf(
                                if (cell.enabled) palette.amber else palette.fgMuted
                            )
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
                            )
                            setPadding(dp(9), 0, dp(9), dp(5))
                        })
                    }
                    col.addView(iconBox)
                    col.addView(TextView(this).apply {
                        text = cell.label
                        gravity = Gravity.CENTER
                        maxLines = 2
                        setLineSpacing(0f, 1.1f)
                        setPadding(dp(2), dp(6), dp(2), 0)
                        TerminalTheme.styleText(this, if (cell.enabled) palette.fg else palette.fgMuted, 11.5f, true)
                    })
                    col.addView(TextView(this).apply {
                        text = cell.sub
                        gravity = Gravity.CENTER
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        setPadding(dp(2), dp(2), dp(2), 0)
                        TerminalTheme.styleText(this, palette.fgMuted, 10f, false)
                    })
                    row.addView(col)
                }
                for (i in chunk.size until 3) row.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                content.addView(row)
            }
        }
        renderGrid()
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(
                (resources.displayMetrics.widthPixels * 0.92f).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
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
            // Tile tampil singkatan nama (PRI), identitas filter tetap kode internal.
            row.addView(categoryTile(if (code == "ALL") code else catShort(name, code), count, name, active,
                if (code == "ALL") null else code) {
                currentCat = code; renderChips(); refreshTaskRows()
            })
        }
        row.addView(categoryTile("CFG", "⚙", "KELOLA", false) {
            // Shortcut CFG langsung membuka bagian Kategori di Profil.
            settingsPrefs().edit().putBoolean("collapse_profil_kategori", false).apply()
            page = "Profil"; renderAll()
        })
    }

    // Tile kategori persis mockup .cat (perbaikan-tile-kategori.md).
    private fun categoryTile(
        code: String, count: String, name: String, active: Boolean,
        catCode: String? = null, onClick: () -> Unit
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
            addView(line(code,  catCode?.let { catColor(it) } ?: palette.accent,  10.9f, 0.03f, bold = true))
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
        val besokEnd = todayEnd + 86_400_000L
        // "7 Hari Berikutnya" = setelah Besok s/d hari ke-+7 (inklusif),
        // jadi batas atas eksklusifnya awal hari ke-+8.
        val tujuhHariEnd = todayStart + 8 * 86_400_000L
        // Urut kronologis jatuh tempo: hari dulu, lalu jam dari yang
        // terkecil (06:00 sebelum 07:30 sebelum 15:00). dateMillis saja
        // tidak cukup — isinya bisa jam saat task dibuat/dipilih di
        // kalender, bukan jam task-nya (timeHour/timeMinute).
        // dateMillis <= 0 = tanpa tanggal: urut paling belakang, bukan epoch.
        // Task bertanggal tanpa jam ditaruh setelah yang berjam di hari sama.
        fun dayKey(t: TaskItem): Long =
            if (t.dateMillis > 0) startOfDay(t.dateMillis) else Long.MAX_VALUE
        val byDueTime = compareBy<TaskItem> { dayKey(it) }
            .thenBy { it.timeHour < 0 }
            .thenBy { it.timeHour }
            .thenBy { it.timeMinute }
        val all = repo.getTasks()
            .filter { currentCat == "ALL" || it.categoryCode == currentCat }
            .filter {
                searchQuery.isEmpty() || it.title.contains(searchQuery, true) ||
                    it.notes.contains(searchQuery, true)
            }
            .sortedWith(
                when (sortMode) {
                    // Mode prioritas/kategori pilihan user sendiri lewat
                    // filter: kunci itu tetap utama, jam jadi penentu
                    // berikutnya. Mode tanggal (default) murni waktu —
                    // pin tidak melompat ke atas, task pinned sudah punya
                    // seksi Ditandai sendiri.
                    "prioritas" -> compareByDescending<TaskItem> { it.priority }
                        .then(byDueTime)
                    "kategori" -> compareBy<TaskItem> { it.categoryCode }
                        .then(byDueTime)
                    else -> byDueTime
                }
            )
        // Pengelompokan ala TickTick (Bahasa Indonesia). Task selesai /
        // wontDo hanya masuk Selesai, tidak dobel di seksi tanggal.
        // Task pinned yang masih terbuka tampil di Ditandai DAN tetap
        // tampil di seksi tanggalnya (atau Tanpa Tanggal).
        val open = all.filter { !it.isDone && !it.wontDo }
        val dated = open.filter { it.dateMillis > 0 }
        val ditandai = open.filter { it.pinned }
        val hariIni = dated.filter { it.dateMillis < todayEnd } // termasuk lewat jatuh tempo
        val besok = dated.filter { it.dateMillis in todayEnd until besokEnd }
        val tujuhHari = dated.filter { it.dateMillis in besokEnd until tujuhHariEnd }
        val nanti = dated.filter { it.dateMillis >= tujuhHariEnd }
        val tanpaTanggal = open.filter { it.dateMillis <= 0 }
        val selesai = all.filter { it.isDone || it.wontDo }
        val rows = mutableListOf<TaskRow>()
        // Seksi bisa dilipat; state tersimpan di prefs dengan kunci stabil
        // (collapse_task_<key>), judul tampil Bahasa Indonesia.
        fun addSection(key: String, title: String, items: List<TaskItem>) {
            if (items.isEmpty()) return
            val collapsed = settingsPrefs().getBoolean("collapse_task_$key", false)
            rows += TaskRow.Header(title, items.size, collapsed, key)
            if (!collapsed) items.forEach { rows += TaskRow.Task(it) }
        }
        addSection("ditandai", "Ditandai", ditandai)
        addSection("hari_ini", "Hari Ini", hariIni)
        addSection("besok", "Besok", besok)
        addSection("tujuh_hari", "7 Hari Berikutnya", tujuhHari)
        addSection("nanti", "Nanti", nanti)
        addSection("tanpa_tanggal", "Tidak Ada Tanggal", tanpaTanggal)
        addSection("Selesai", "Selesai", selesai)
        if (rows.isEmpty()) rows += TaskRow.Header("kosong — \$ +add buat task baru", 0)
        ad.update(rows, palette)
    }


    // ---------- KOMPONEN MOCKUP (Kalender) ----------
    private fun addFabButton(): Button = Button(this).apply {
        text = "+" + "\n" + "add"
        isAllCaps = false
        gravity = Gravity.CENTER
        setPadding(dp(4), 0, dp(4), 0)
        // Matikan min size bawaan Button (88x48dp) supaya tidak melebar.
        minWidth = 0; minimumWidth = dp(44)
        minHeight = 0; minimumHeight = dp(36)
        setLineSpacing(0f, 0.95f)
        layoutParams = FrameLayout.LayoutParams(
            dp(44), dp(36),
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
                ViewGroup.LayoutParams.MATCH_PARENT, dp(30)
            ).apply { setMargins(0, dp(2), 0, dp(8)) }
        }
        val tv = TextView(this).apply {
            text = TerminalTheme.amberDollar(title, palette)
            setPadding(dp(9), dp(6), dp(9), dp(6))
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }
        TerminalTheme.styleText(tv, palette.accent, 12.8f, true)
        TerminalTheme.applySharpBorder(tv, palette.surface, palette.border, dp(1))
        row.addView(tv)
        actions.forEach { row.addView(it) }
        return row
    }

    private fun topBarTextBtn(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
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
            cornerRadius = dp(4).toFloat()
            setColor(palette.surface)
            setStroke(dp(1), palette.border, dp(4).toFloat(), dp(3).toFloat())
        }
    }

    private fun categoryNameOf(code: String): String =
        repo.getCategories().find { it.code == code }?.name ?: code

    /** Terlewat: belum selesai/SKIP dan jatuh temponya sudah lewat.
     *  Berjam = tanggal+jam lewat; tanpa jam = harinya sudah sebelum hari ini.
     *  Sama seperti penanda di kartu halaman Task (TaskAdapter). */
    private fun isOverdue(t: TaskItem): Boolean {
        if (t.isDone || t.wontDo || t.dateMillis <= 0) return false
        val due = Calendar.getInstance().apply {
            timeInMillis = t.dateMillis
            if (t.timeHour >= 0) {
                set(Calendar.HOUR_OF_DAY, t.timeHour)
                set(Calendar.MINUTE, t.timeMinute)
                set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            } else {
                set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59)
                set(Calendar.SECOND, 59); set(Calendar.MILLISECOND, 999)
            }
        }
        return due.timeInMillis < System.currentTimeMillis()
    }

    /** Task "Next": belum selesai/SKIP, berjam, jatuh tempo mendatang
     *  paling dekat. Yang sudah lewat bukan Next (itu terlewat). */
    private fun isNextTask(t: TaskItem): Boolean {
        if (t.isDone || t.wontDo || t.dateMillis <= 0 || t.timeHour < 0) return false
        val now = System.currentTimeMillis()
        fun dueOf(x: TaskItem): Long? {
            if (x.isDone || x.wontDo || x.dateMillis <= 0 || x.timeHour < 0) return null
            return Calendar.getInstance().apply {
                timeInMillis = x.dateMillis
                set(Calendar.HOUR_OF_DAY, x.timeHour)
                set(Calendar.MINUTE, x.timeMinute.coerceAtLeast(0))
                set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }.timeInMillis.takeIf { it > now }
        }
        val myDue = dueOf(t) ?: return false
        return repo.getTasks().none { other ->
            other.id != t.id && (dueOf(other)?.let { it < myDue } == true)
        }
    }

    /** Meta dengan bagian tanggal/jam (mulai [redFrom]) merah bold + " Terlewat". */
    private fun overdueMeta(prefix: String, dateTime: String): CharSequence =
        android.text.SpannableStringBuilder(prefix + dateTime + " Terlewat").apply {
            setSpan(ForegroundColorSpan(palette.danger), prefix.length, length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(StyleSpan(Typeface.BOLD), prefix.length, length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

    /** Tempel "#tag" amber tebal di akhir teks meta (tag terpisah dari kategori). */
    private fun withTags(base: CharSequence, t: TaskItem): CharSequence {
        if (t.tags.isEmpty()) return base
        val sb = android.text.SpannableStringBuilder(base)
        t.tags.forEach { tag ->
            val start = sb.length
            sb.append("  #").append(tag)
            sb.setSpan(ForegroundColorSpan(palette.amber), start, sb.length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sb
    }

    /** Singkatan tampil kategori: 3 huruf pertama nama (pribadi -> PRI),
     *  bukan kode internal (DEF). Nama kosong -> kode internal. */
    private fun catShort(name: String, code: String): String =
        name.filter { it.isLetterOrDigit() }.take(3).uppercase().ifBlank { code }

    /** Chip kategori: PRI, klik memanjang jadi PRIBADI di tempat,
     *  klik lagi kembali PRI. Klik chip tidak ikut membuka edit kartu. */
    private fun catChip(code: String): TextView {
        val name = categoryNameOf(code)
        val short = catShort(name, code)
        val full = name.uppercase()
        var expanded = false
        return TextView(this).apply {
            text = short
            gravity = Gravity.CENTER
            letterSpacing = 0.04f
            minimumWidth = dp(40)
            minHeight = dp(24)
            setPadding(dp(5), dp(3), dp(5), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            isClickable = true
            contentDescription = "Kategori $short, tekan untuk lihat nama penuh"
            setOnClickListener {
                expanded = !expanded
                text = if (expanded) full else short
                contentDescription = if (expanded)
                    "Kategori $name, tekan untuk singkat"
                else "Kategori $short, tekan untuk lihat nama penuh"
            }
            TerminalTheme.styleText(this, catColor(code), 10f, true)
            TerminalTheme.applySharpBorder(this, palette.surfaceAlt, catColor(code), dp(1))
        }
    }

    private fun repeatLabelOf(t: TaskItem): String = t.repeatLabel()

    private fun calDayName(calDay: Int): String = when (calDay) {
        Calendar.MONDAY -> "Sen"; Calendar.TUESDAY -> "Sel"
        Calendar.WEDNESDAY -> "Rab"; Calendar.THURSDAY -> "Kam"
        Calendar.FRIDAY -> "Jum"; Calendar.SATURDAY -> "Sab"
        else -> "Min"
    }

    /**
     * Kartu task mockup .task: [chip] judul        edit > [DONE]
     *                                          meta kategori jam
     *                                          ↻ tiap ... (amber)
     */
    private fun mockupTaskCard(
        t: TaskItem, meta: String, repeatLine: String?, badge: String?, strikeDone: Boolean,
        onToggleDone: ((TaskItem) -> Unit)? = null
    ): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                startActivity(Intent(this@MainActivity, TaskFormActivity::class.java).putExtra("task_id", t.id))
            }
            TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
        }
        // Checkbox [ ]/[x] seperti halaman Task (Kalender): ketuk = toggle
        // selesai, tidak ikut membuka edit.
        if (onToggleDone != null) card.addView(TextView(this).apply {
            text = if (t.isDone) "[x]" else "[ ]"
            gravity = Gravity.CENTER
            minWidth = dp(30)
            minHeight = dp(30)
            setPadding(dp(2), dp(4), dp(2), dp(4))
            contentDescription = if (t.isDone) "Tandai belum selesai" else "Tandai selesai"
            TerminalTheme.styleText(this, if (t.isDone) palette.amber else palette.accent, 13f, true)
            setOnClickListener { onToggleDone(t) }
        })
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
            text = withTags(meta, t)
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

    private fun toggleTaskDone(t: TaskItem) {
        if (t.isDone) {
            val updated = t.copy(isDone = false, completedAtMillis = 0L)
            repo.upsertTask(updated); AlarmScheduler.schedule(this, updated)
        } else {
            val result = t.completeOccurrence()
            result.forEach { repo.upsertTask(it) }
            if (result.size > 1) AlarmScheduler.schedule(this, result[1])
            else AlarmScheduler.cancel(this, result[0])
        }
        renderPage()
    }

    // ---------- MATRIKS EISENHOWER (persis mockup) ----------

    // Eisenhower mengikuti prioritas: Tanpa=IV, Rendah=III Urgent,
    // Sedang=II Penting, Tinggi=I Urgent+Penting.
    private fun quadrantOf(t: TaskItem): Int = when (t.priority) {
        3 -> 1
        2 -> 2
        1 -> 3
        else -> 4
    }

    private fun matrixPage(): View {
        val frame = FrameLayout(this)
        val box = pageBox()
        val idLocale = Locale("id", "ID")
        val hideDone = settingsPrefs().getBoolean("matrix_hide_done", false)

        // $ ~/matrix --eisenhower  [⋮]
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(2), 0, dp(8)) }
        }
        top.addView(TextView(this).apply {
            val s = android.text.SpannableStringBuilder("$ ")
            s.setSpan(ForegroundColorSpan(palette.amber), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            s.append("~/matrix --eisenhower")
            text = s
            setPadding(dp(10), dp(9), dp(10), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            TerminalTheme.styleText(this, palette.accent, 13f, true)
            TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
        })
        val more = topBarTextBtn("⋮") {
            settingsPrefs().edit().putBoolean("matrix_hide_done", !hideDone).apply()
            toastInfo(if (!hideDone) "task selesai disembunyikan" else "task selesai ditampilkan")
            renderPage()
        }
        (more.layoutParams as? LinearLayout.LayoutParams)?.setMargins(dp(6), 0, 0, 0)
        top.addView(more)
        box.addView(top)

        data class Quad(
            val n: Int, val roman: String, val title: String,
            val action: String, val color: Int
        )
        val quads = listOf(
            Quad(1, "I", "Urgent & Important", "kerjakan", android.graphics.Color.parseColor("#FF5555")),
            Quad(2, "II", "Not Urgent & Important", "jadwalkan", palette.amber),
            Quad(3, "III", "Urgent & Unimportant", "delegasikan", android.graphics.Color.parseColor("#4DA3FF")),
            Quad(4, "IV", "Not Urgent & Unimportant", "tunda", android.graphics.Color.parseColor("#2ECC71"))
        )
        val tasks = repo.getTasks().filter { !hideDone || !it.isDone }
        val byQuad = tasks.groupBy { quadrantOf(it) }

        fun toggleDone(t: TaskItem) {
            if (t.isDone) {
                val updated = t.copy(isDone = false, completedAtMillis = 0L)
                repo.upsertTask(updated); AlarmScheduler.schedule(this, updated)
            } else {
                val result = t.completeOccurrence()
                result.forEach { repo.upsertTask(it) }
                if (result.size > 1) AlarmScheduler.schedule(this, result[1])
                else AlarmScheduler.cancel(this, result[0])
            }
            toastInfo(if (!t.isDone) "[x] ${t.title} selesai" else "[ ] ${t.title} aktif lagi")
            renderPage()
        }

        // Ringkasan: stripe atas warna kuadran + angka gede + KUADRAN n
        val summary = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(8)) }
        }
        quads.forEachIndexed { i, q ->
            val n = (byQuad[q.n] ?: emptyList()).size
            val cellSum = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(0, 0, if (i == 3) 0 else dp(5), 0) }
                TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
            }
            cellSum.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3))
                setBackgroundColor(q.color)
            })
            cellSum.addView(TextView(this).apply {
                text = n.toString()
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, dp(1))
                TerminalTheme.styleText(this, q.color, 16f, true)
            })
            cellSum.addView(TextView(this).apply {
                text = "KUADRAN ${q.roman}"
                gravity = Gravity.CENTER
                letterSpacing = 0.06f
                setPadding(0, 0, 0, dp(6))
                TerminalTheme.styleText(this, palette.fgMuted, 9f, true)
            })
            summary.addView(cellSum)
        }
        box.addView(summary)

        for (r in 0 until 2) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(6)) }
            }
            for (c in 0 until 2) {
                val q = quads[r * 2 + c]
                val items = (byQuad[q.n] ?: emptyList()).sortedWith(
                    compareBy<TaskItem>({ it.isDone }, { !it.pinned },
                        { if (it.dateMillis > 0) startOfDay(it.dateMillis) else Long.MAX_VALUE },
                        { it.timeHour < 0 }, { it.timeHour }, { it.timeMinute })
                )
                // Stripe atas warna kuadran, sisanya border netral; tinggi ngikut isi.
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { setMargins(0, 0, if (c == 1) 0 else dp(6), 0) }
                    TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
                }
                cell.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3))
                    setBackgroundColor(q.color)
                })
                val inner = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(8), dp(7), dp(8), dp(8))
                }
                val headRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                headRow.addView(TextView(this).apply {
                    text = q.roman
                    gravity = Gravity.CENTER
                    minWidth = dp(24)
                    setPadding(dp(4), dp(2), dp(4), dp(2))
                    TerminalTheme.styleText(this, palette.onAccent, 10f, true)
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = dp(2).toFloat()
                        setColor(q.color)
                    }
                })
                headRow.addView(TextView(this).apply {
                    text = q.title
                    setPadding(dp(6), 0, 0, 0)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    TerminalTheme.styleText(this, q.color, 10.5f, true)
                })
                headRow.addView(TextView(this).apply {
                    text = "[${items.size}]"
                    TerminalTheme.styleText(this, palette.fgMuted, 10.5f, true)
                })
                inner.addView(headRow)
                inner.addView(TextView(this).apply {
                    val s = android.text.SpannableStringBuilder("$ ")
                    s.setSpan(ForegroundColorSpan(palette.amber), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    s.append(q.action)
                    text = s
                    setPadding(0, dp(3), 0, dp(6))
                    TerminalTheme.styleText(this, palette.fgMuted, 9.5f, false)
                })
                inner.addView(dashedLine(palette.border))

                if (items.isEmpty()) inner.addView(nsHint("kosong."))
                else items.forEachIndexed { idx, t ->
                    if (idx > 0) inner.addView(dashedLine(palette.border))
                    val taskRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(0, dp(6), 0, dp(6))
                        setOnClickListener {
                            startActivity(
                                Intent(this@MainActivity, TaskFormActivity::class.java)
                                    .putExtra("task_id", t.id)
                            )
                        }
                    }
                    taskRow.addView(TextView(this).apply {
                        text = if (t.isDone) "[x]" else "[ ]"
                        minWidth = dp(28)
                        setPadding(0, 0, dp(4), 0)
                        isClickable = true
                        TerminalTheme.styleText(this, if (t.isDone) palette.amber else q.color, 11.5f, true)
                        setOnClickListener { toggleDone(t) }
                    })
                    taskRow.addView(catChip(t.categoryCode).apply {
                        minimumWidth = dp(34)
                        (layoutParams as LinearLayout.LayoutParams).setMargins(0, 0, dp(6), 0)
                    })
                    val texts = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    texts.addView(TextView(this).apply {
                        text = t.title
                        TerminalTheme.styleText(this, if (t.isDone) palette.fgMuted else palette.fg, 11f, true)
                        if (t.isDone) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                    })
                    texts.addView(TextView(this).apply {
                        if (t.dateMillis > 0) {
                            // Jam task ada di timeHour/timeMinute; dateMillis
                            // bisa berisi jam saat task dibuat/dipilih.
                            // Format sama kartu Task: "21 Des 06:30, Senin".
                            val day = SimpleDateFormat("d MMM", idLocale)
                                .format(Date(t.dateMillis))
                            val weekday = SimpleDateFormat("EEEE", idLocale)
                                .format(Date(t.dateMillis))
                            val dateTime = if (t.timeHour >= 0)
                                day + String.format(
                                    Locale.getDefault(), " %02d:%02d", t.timeHour, t.timeMinute
                                ) + ", " + weekday
                            else "$day, $weekday"
                            text = withTags(
                                if (isOverdue(t)) overdueMeta("", dateTime) else dateTime, t
                            )
                            TerminalTheme.styleText(this, android.graphics.Color.parseColor("#4DA3FF"), 9.5f, false)
                        } else {
                            text = withTags("tanpa tanggal", t)
                            TerminalTheme.styleText(this, palette.fgMuted, 9.5f, false)
                        }
                        setPadding(0, dp(2), 0, 0)
                    })
                    taskRow.addView(texts)
                    inner.addView(taskRow)
                }
                cell.addView(inner)
                row.addView(cell)
            }
            box.addView(row)
        }

        // Legenda di BAWAH grid: kotak dashed, muted + $ amber.
        box.addView(TextView(this).apply {
            val s = android.text.SpannableStringBuilder("$ ")
            s.setSpan(ForegroundColorSpan(palette.amber), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            s.setSpan(StyleSpan(Typeface.BOLD), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            s.append("I kerjakan · II jadwalkan · III delegasikan · IV tunda / hapus — tap [ ] buat centang task.")
            text = s
            setLineSpacing(0f, 1.4f)
            setPadding(dp(9), dp(8), dp(9), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(6), 0, 0) }
            TerminalTheme.styleText(this, palette.fgMuted, 10.5f, false)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(4).toFloat()
                setColor(android.graphics.Color.TRANSPARENT)
                setStroke(dp(1), palette.border, dp(4).toFloat(), dp(3).toFloat())
            }
        })

        box.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64))
        })
        frame.addView(scrollPage(box))
        frame.addView(addFabButton())
        return frame
    }

    // ---------- KALENDER (persis 3 screenshot mockup) ----------
    private var calNowAnchor: View? = null

    private fun calSameMonth(a: Long, b: Long): Boolean {
        val ca = Calendar.getInstance().apply { timeInMillis = a }
        val cb = Calendar.getInstance().apply { timeInMillis = b }
        return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) && ca.get(Calendar.MONTH) == cb.get(Calendar.MONTH)
    }

    /** Satu kejadian task di Kalender; isCurrent = kejadian saat ini
     *  (yang bisa dicentang), sisanya pratinjau pengulangan ala TickTick. */
    private data class CalOcc(val task: TaskItem, val day: Long, val isCurrent: Boolean)

    /** Semua kejadian pengulangan di rentang hari, urut tanggal lalu jam. */
    private fun calOccurrences(fromDay: Long, toDay: Long): List<CalOcc> =
        repo.getTasks().flatMap { t ->
            t.occurrencesBetween(fromDay, toDay).map { day ->
                CalOcc(t, day, day == startOfDay(t.dateMillis))
            }
        }.sortedWith(compareBy({ it.day }, { it.task.timeHour < 0 },
            { it.task.timeHour }, { it.task.timeMinute }, { it.task.title }))

    private fun calMonthRange(): Pair<Long, Long> {
        val first = Calendar.getInstance().apply {
            timeInMillis = calCursorDay; set(Calendar.DAY_OF_MONTH, 1)
        }
        val last = (first.clone() as Calendar).apply {
            set(Calendar.DAY_OF_MONTH, getActualMaximum(Calendar.DAY_OF_MONTH))
        }
        return startOfDay(first.timeInMillis) to startOfDay(last.timeInMillis)
    }

    private fun openTask(t: TaskItem) {
        startActivity(Intent(this, TaskFormActivity::class.java).putExtra("task_id", t.id))
    }

    private fun toggleCalTask(t: TaskItem) {
        if (t.isDone) {
            val updated = t.copy(isDone = false, completedAtMillis = 0L)
            repo.upsertTask(updated); AlarmScheduler.schedule(this, updated)
        } else {
            val result = t.completeOccurrence()
            result.forEach { repo.upsertTask(it) }
            if (result.size > 1) AlarmScheduler.schedule(this, result[1])
            else AlarmScheduler.cancel(this, result[0])
        }
        toastInfo(if (!t.isDone) "[x] ${t.title} selesai" else "[ ] ${t.title} aktif lagi")
        renderPage()
    }

    /** "$ now 19 Desember 2026, 07:11" — tanggal & jam sekarang, diperbarui handler kedip. */
    private fun calNowText(): CharSequence {
        val s = android.text.SpannableStringBuilder("$ now ")
        s.setSpan(ForegroundColorSpan(palette.amber), 0, 6, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        s.append(SimpleDateFormat("d MMMM yyyy, HH:mm", Locale("id", "ID")).format(Date()))
        return s
    }

    /** Geser ‹ › / swipe: Harian pindah hari, Bulan & Daftar pindah bulan (tanggal terpilih ikut). */
    private fun calNavigate(delta: Int) {
        if (calMode == "harian") {
            calSelectedDay += delta * 86_400_000L; calCursorDay = calSelectedDay
        } else {
            calSelectedDay = Calendar.getInstance().apply {
                timeInMillis = calSelectedDay; add(Calendar.MONTH, delta)
            }.timeInMillis
            calCursorDay = calSelectedDay
        }
        renderPage()
    }

    /**
     * ScrollView Kalender + swipe horizontal: geser kiri = berikutnya
     * (bulan depan / besok), geser kanan = sebelumnya (bulan lalu / kemarin).
     * Sentuhan hanya diambil alih kalau gerakan jelas mendatar; scroll vertikal,
     * tap task, dan checkbox tetap diteruskan seperti biasa.
     */
    private fun calSwipeScrollView(inner: LinearLayout): ScrollView {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        val swipeThreshold = dp(56)
        return object : ScrollView(this@MainActivity) {
            private var downX = 0f
            private var downY = 0f
            private var activePointerId = MotionEvent.INVALID_POINTER_ID
            private var tracking = false
            private var horizontal = false
            private var verticalLocked = false

            private fun resetSwipe() {
                tracking = false
                horizontal = false
                verticalLocked = false
                activePointerId = MotionEvent.INVALID_POINTER_ID
            }

            private fun startTracking(ev: MotionEvent) {
                downX = ev.x
                downY = ev.y
                activePointerId = ev.getPointerId(0)
                tracking = true
                horizontal = false
                verticalLocked = false
            }

            /** true kalau gerakan sudah jelas mendatar dan swipe boleh diambil alih. */
            private fun isHorizontalDrag(ev: MotionEvent): Boolean {
                if (!tracking || verticalLocked) return false
                val idx = ev.findPointerIndex(activePointerId)
                if (idx < 0) return false
                val dx = ev.getX(idx) - downX
                val dy = ev.getY(idx) - downY
                if (abs(dy) > touchSlop && abs(dy) >= abs(dx)) {
                    // Sudah niat scroll vertikal: jangan berubah jadi swipe.
                    verticalLocked = true
                    return false
                }
                return abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.5f
            }

            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> startTracking(ev)
                    MotionEvent.ACTION_MOVE -> {
                        if (!horizontal && isHorizontalDrag(ev)) {
                            horizontal = true
                            parent?.requestDisallowInterceptTouchEvent(true)
                            return true // anak terima ACTION_CANCEL: tap/checkbox batal
                        }
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> resetSwipe()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> resetSwipe()
                }
                return super.onInterceptTouchEvent(ev)
            }

            override fun onTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        if (!tracking) startTracking(ev)
                        return super.onTouchEvent(ev)
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (horizontal || isHorizontalDrag(ev)) {
                            horizontal = true
                            return true // tahan scroll vertikal selama swipe
                        }
                        return super.onTouchEvent(ev)
                    }
                    MotionEvent.ACTION_UP -> {
                        if (horizontal) {
                            val idx = ev.findPointerIndex(activePointerId)
                                .takeIf { it >= 0 } ?: ev.actionIndex
                            val dx = ev.getX(idx) - downX
                            resetSwipe()
                            if (abs(dx) >= swipeThreshold) {
                                calNavigate(if (dx < 0) 1 else -1)
                            }
                            return true
                        }
                        resetSwipe()
                        return super.onTouchEvent(ev)
                    }
                    MotionEvent.ACTION_POINTER_DOWN -> {
                        resetSwipe()
                        return super.onTouchEvent(ev)
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        resetSwipe()
                        return super.onTouchEvent(ev)
                    }
                }
                return super.onTouchEvent(ev)
            }
        }.apply {
            setBackgroundColor(palette.bg)
            addView(inner)
        }
    }

    private fun kalenderPage(): View {
        val frame = FrameLayout(this)
        val box = pageBox()
        calMode = settingsPrefs().getString("cal_mode", calMode) ?: calMode
        calNowAnchor = null
        calNowHourLabel = null
        calNowLabel = null

        // $ now 19 Desember 2026, 07:11 — jam jalan; klik = balik ke bulan/hari sekarang
        // di mode Bulan, Harian, maupun Daftar, sejauh apa pun sudah digeser.
        box.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(2), 0, dp(8)) }
            isClickable = true
            isFocusable = true
            TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
            setOnClickListener {
                calSelectedDay = startOfDay(System.currentTimeMillis())
                calCursorDay = calSelectedDay
                renderPage()
            }
            addView(TextView(this@MainActivity).apply {
                text = calNowText()
                setPadding(dp(10), dp(9), 0, dp(9))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                TerminalTheme.styleText(this, palette.accent, 13f, true)
                calNowLabel = this
            })
            addView(TextView(this@MainActivity).apply {
                text = "↩ hari ini"
                setPadding(0, dp(9), dp(10), dp(9))
                TerminalTheme.styleText(this, palette.fgMuted, 11f, false)
            })
        })
        box.addView(calModeSelector())

        box.addView(calSwipeHint())
        box.addView(calNavRow())
        when (calMode) {
            "bulan" -> { box.addView(calMonthGrid()); box.addView(calDayTimeline()) }
            "harian" -> box.addView(calDayView())
            else -> box.addView(calDaftarView())
        }

        box.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64))
        })
        val sv = calSwipeScrollView(box)
        frame.addView(sv)
        frame.addView(addFabButton())
        // Harian hari ini: langsung mendarat di jam sekarang, kayak mockup.
        calNowAnchor?.let { a -> sv.post { sv.smoothScrollTo(0, (a.top - dp(120)).coerceAtLeast(0)) } }
        return frame
    }


    /** Kotak dashed petunjuk geser, persis mockup. */
    private fun calSwipeHint(): View {
        val harian = calMode == "harian"
        val next = if (harian) "besok" else "bulan depan"
        val prev = if (harian) "kemarin" else "bulan lalu"
        return TextView(this).apply {
            val sb = android.text.SpannableStringBuilder()
            fun amber(t: String) {
                val st = sb.length; sb.append(t)
                sb.setSpan(ForegroundColorSpan(palette.amber), st, sb.length,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            fun accent(t: String) {
                val st = sb.length; sb.append(t)
                sb.setSpan(ForegroundColorSpan(palette.accent), st, sb.length,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(StyleSpan(Typeface.BOLD), st, sb.length,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            amber("$"); sb.append(" geser "); accent("‹ kiri")
            sb.append(" = $next · geser "); accent("kanan ›")
            sb.append(" = $prev — task berulang bertitik & terdaftar di semua tanggal ")
            sb.append("kejadiannya, daftar di bawah ngikutin tanggal yang dipilih. Ketuk ")
            accent("$ now")
            sb.append(" buat balik ke ").append(if (harian) "hari ini." else "bulan ini.")
            text = sb
            setLineSpacing(0f, 1.45f)
            setPadding(dp(9), dp(7), dp(9), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(8)) }
            TerminalTheme.styleText(this, palette.fgMuted, 10.5f, false)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(4).toFloat()
                setColor(android.graphics.Color.TRANSPARENT)
                setStroke(dp(1), palette.border, dp(4).toFloat(), dp(3).toFloat())
            }
        }
    }

    private fun calNavBtn(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        includeFontPadding = false
        setPadding(dp(10), dp(7), dp(10), dp(7))
        isClickable = true
        TerminalTheme.styleText(this, palette.accent, 11f, true)
        TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
        setOnClickListener { onClick() }
    }

    /** Baris tombol navigasi mockup: ‹ bulan lalu  -- Januari 2027 --  bulan depan › (Harian: kemarin/hari ini/besok). */
    private fun calNavRow(): View {
        val idLocale = Locale("id", "ID")
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(8)) }
        }
        if (calMode == "harian") {
            row.addView(calNavBtn("‹ kemarin") { calNavigate(-1) })
            row.addView(calNavBtn("hari ini") {
                calSelectedDay = startOfDay(System.currentTimeMillis())
                calCursorDay = calSelectedDay
                renderPage()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(dp(8), 0, dp(8), 0) }
            })
            row.addView(calNavBtn("besok ›") { calNavigate(1) })
        } else {
            row.addView(calNavBtn("‹ bulan lalu") { calNavigate(-1) })
            row.addView(TextView(this).apply {
                text = "-- " + SimpleDateFormat("MMMM yyyy", idLocale).format(Date(calCursorDay)) + " --"
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                TerminalTheme.styleText(this, palette.fgMuted, 11f, true)
            })
            row.addView(calNavBtn("bulan depan ›") { calNavigate(1) })
        }
        return row
    }

    /** Kotak dashed "$ 0 tasks di tanggal ini. idle." */
    private fun calIdleBox(msg: String): View = TextView(this).apply {
        val sb = android.text.SpannableStringBuilder("$")
        sb.setSpan(ForegroundColorSpan(palette.amber), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.append(" $msg")
        text = sb
        setPadding(dp(9), dp(8), dp(9), dp(8))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, dp(8), 0, 0) }
        TerminalTheme.styleText(this, palette.fgMuted, 10.5f, false)
        background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(4).toFloat()
            setColor(android.graphics.Color.TRANSPARENT)
            setStroke(dp(1), palette.border, dp(4).toFloat(), dp(3).toFloat())
        }
    }

    /** Mode Daftar: grid bintang, TASK tanggal, SEMUA TASK sebulan berkelompok. */
    private fun calDaftarView(): View {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val idLocale = Locale("id", "ID")
        val (mFrom, mTo) = calMonthRange()
        val monthTasks = calOccurrences(mFrom, mTo)

        wrap.addView(calStarGrid())
        wrap.addView(calDayTimeline())

        // > SEMUA TASK --JANUARI 2027, berkelompok per hari
        wrap.addView(calHead(
            "semua task --" + SimpleDateFormat("MMMM yyyy", idLocale).format(Date(calCursorDay)),
            monthTasks.size
        ))
        if (monthTasks.isEmpty()) {
            wrap.addView(calIdleBox("0 tasks di bulan ini. idle."))
        } else {
            monthTasks.groupBy { it.day }.forEach { (day, list) ->
                wrap.addView(TextView(this).apply {
                    val sb = android.text.SpannableStringBuilder("> ")
                    sb.setSpan(ForegroundColorSpan(palette.amber), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    val st = sb.length
                    sb.append(SimpleDateFormat("EEE, d MMM", idLocale).format(Date(day)).uppercase())
                    sb.setSpan(ForegroundColorSpan(palette.amber), st, sb.length,
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.append("  [${list.size} TASK]")
                    text = sb
                    letterSpacing = 0.04f
                    setPadding(dp(1), dp(10), 0, dp(1))
                    TerminalTheme.styleText(this, palette.fgMuted, 11f, true)
                })
                // SEMUA TASK ringkas persis mockup: jam, [ ], chip, judul saja.
                list.forEach { wrap.addView(calTaskRow(it.task, compact = true, isCurrent = it.isCurrent)) }
            }
        }
        return wrap
    }

    /** Tab nyatu satu bar: aktif bg olive + underline hijau, tag ikut hijau. */
    private fun calModeSelector(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(8)) }
            TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
        }
        listOf(
            Triple("bulan", "[grid]", "Bulan"),
            Triple("harian", "[blok]", "Harian"),
            Triple("daftar", "[list]", "Daftar")
        ).forEachIndexed { i, (mode, tag, lbl) ->
            if (i > 0) bar.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(1), ViewGroup.LayoutParams.MATCH_PARENT)
                setBackgroundColor(palette.border)
            })
            val on = calMode == mode
            val seg = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(4).toFloat()
                    setColor(
                        if (on) mixColor(palette.bg, palette.amber, 0.12f)
                        else android.graphics.Color.TRANSPARENT
                    )
                }
                setOnClickListener {
                    calMode = mode
                    settingsPrefs().edit().putString("cal_mode", mode).apply()
                    renderPage()
                }
            }
            seg.addView(TextView(this).apply {
                text = "$tag $lbl"
                gravity = Gravity.CENTER
                includeFontPadding = false
                setPadding(dp(4), dp(8), dp(4), dp(7))
                TerminalTheme.styleText(this, if (on) palette.accent else palette.fgMuted, 11f, on)
            })
            seg.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2))
                setBackgroundColor(if (on) palette.accent else android.graphics.Color.TRANSPARENT)
            })
            bar.addView(seg)
        }
        return bar
    }

    /** "> TASK --18 DES  [6]" + dashed. */
    private fun calHead(title: String, count: Int): View {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(1), dp(12), 0, dp(5))
        }
        head.addView(TextView(this).apply {
            val s = android.text.SpannableStringBuilder("> ")
            s.setSpan(ForegroundColorSpan(palette.amber), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            s.append(title.uppercase())
            text = s
            letterSpacing = 0.05f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            TerminalTheme.styleText(this, palette.accent, 12.5f, true)
        })
        head.addView(TextView(this).apply {
            text = "[$count]"
            TerminalTheme.styleText(this, palette.fgMuted, 11.5f, true)
        })
        wrap.addView(head)
        wrap.addView(dashedLine(palette.border))
        return wrap
    }

    /** Grid Bulan: MIN..SAB, sel tinggi, angka kiri atas, chip judul warna kategori (maks 3 + "+N lagi"). */
    /** Baris titik bulat warna kategori (maks 3), persis mockup. */
    private fun calDotsRow(
        occs: List<CalOcc>,
        dark: Boolean = false,
        center: Boolean = false
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (center) Gravity.CENTER
                      else Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                if (center) ViewGroup.LayoutParams.MATCH_PARENT
                else ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { if (center) setMargins(0, dp(3), 0, 0) }
        }
        occs.take(3).forEachIndexed { i, occ ->
            row.addView(View(this).apply {
                val size = dp(4)
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    if (i > 0) setMargins(dp(2), 0, 0, 0)
                }
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(if (dark) palette.onAccent else catColor(occ.task.categoryCode))
                }
                contentDescription = categoryNameOf(occ.task.categoryCode)
            })
        }
        return row
    }

    private fun calMonthGrid(): View {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val cursor = Calendar.getInstance().apply { timeInMillis = calCursorDay }
        val cursorMonth = cursor.get(Calendar.MONTH)

        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("MIN", "SEN", "SEL", "RAB", "KAM", "JUM", "SAB").forEachIndexed { i, d ->
            head.addView(TextView(this).apply {
                text = d; gravity = Gravity.CENTER
                letterSpacing = 0.06f
                setPadding(0, dp(2), 0, dp(4))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(0, 0, if (i == 6) 0 else dp(3), 0) }
                TerminalTheme.styleText(this, palette.amber, 9.5f, true)
            })
        }
        wrap.addView(head)

        val first = Calendar.getInstance().apply { timeInMillis = calCursorDay; set(Calendar.DAY_OF_MONTH, 1) }
        val lead = first.get(Calendar.DAY_OF_WEEK) - 1 // Minggu = kolom 0
        val totalCells = ((lead + first.getActualMaximum(Calendar.DAY_OF_MONTH) + 6) / 7) * 7
        val gridFrom = startOfDay(first.timeInMillis - lead * 86_400_000L)
        val tasksByDay = calOccurrences(gridFrom, gridFrom + (totalCells - 1) * 86_400_000L)
            .groupBy { it.day }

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
                    timeInMillis = first.timeInMillis; add(Calendar.DAY_OF_YEAR, idx - lead)
                }
                idx++
                val cellDay = startOfDay(cellCal.timeInMillis)
                val dim = cellCal.get(Calendar.MONTH) != cursorMonth
                val selected = cellDay == calSelectedDay
                val dayTasks = tasksByDay[cellDay] ?: emptyList()

                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    minimumHeight = dp(56)
                    setPadding(dp(3), dp(3), dp(3), dp(3))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { setMargins(0, 0, if (col == 6) 0 else dp(3), 0) }
                    alpha = if (dim && !selected) 0.35f else 1f
                    TerminalTheme.applySharpBorder(
                        this,
                        if (selected) mixColor(palette.bg, palette.amber, 0.10f) else palette.surface,
                        if (selected) palette.accent else palette.border, dp(1)
                    )
                    setOnClickListener { calSelectedDay = cellDay; calCursorDay = cellDay; renderPage() }
                }
                // Angka kiri atas + dot kategori kanan atas; terpilih = badge hijau teks gelap.
                val headRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
                headRow.addView(TextView(this).apply {
                    text = cellCal.get(Calendar.DAY_OF_MONTH).toString()
                    if (selected) {
                        // Badge tanggal terpilih ramping persis mockup: padding rapat,
                        // tanpa font-padding ekstra (styleText juga mematikannya).
                        setPadding(dp(3), 0, dp(3), 0)
                        includeFontPadding = false
                        background = android.graphics.drawable.GradientDrawable().apply {
                            cornerRadius = dp(2).toFloat()
                            setColor(palette.accent)
                        }
                        TerminalTheme.styleText(this, palette.onAccent, 11f, true)
                    } else {
                        TerminalTheme.styleText(this, if (dim) palette.fgMuted else palette.fg, 11.5f, false)
                    }
                })
                headRow.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                })
                headRow.addView(calDotsRow(dayTasks))   // dot warna kategori, kanan atas
                cell.addView(headRow)
                dayTasks.take(3).forEach { occ ->
                    val t = occ.task
                    cell.addView(TextView(this).apply {
                        val label = if (t.isRecurring()) "↻ " + t.title else t.title
                        text = if (label.length > 7) label.take(7) + "…" else label
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        setPadding(dp(3), dp(1), dp(3), dp(1))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(0, dp(2), 0, 0) }
                        TerminalTheme.styleText(this, palette.onAccent, 8.5f, true)
                        background = android.graphics.drawable.GradientDrawable().apply {
                            cornerRadius = dp(3).toFloat()
                            setColor(catColor(t.categoryCode))
                        }
                        if (t.isDone) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                    })
                }
                if (dayTasks.size > 3) cell.addView(TextView(this).apply {
                    text = "+${dayTasks.size - 3} lagi"
                    setPadding(dp(1), dp(2), 0, 0)
                    TerminalTheme.styleText(this, palette.fgMuted, 8.5f, false)
                })
                row.addView(cell)
            }
            wrap.addView(row)
        }
        return wrap
    }

    /** Grid dot mode Daftar: MIN..SAB, terpilih full hijau, maks 3 dot kategori. */
    private fun calStarGrid(): View {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val cursor = Calendar.getInstance().apply { timeInMillis = calCursorDay }
        val cursorMonth = cursor.get(Calendar.MONTH)
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("MIN", "SEN", "SEL", "RAB", "KAM", "JUM", "SAB").forEachIndexed { i, d ->
            head.addView(TextView(this).apply {
                text = d; gravity = Gravity.CENTER
                letterSpacing = 0.06f
                setPadding(0, dp(2), 0, dp(4))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(0, 0, if (i == 6) 0 else dp(3), 0) }
                TerminalTheme.styleText(this, palette.amber, 9.5f, true)
            })
        }
        wrap.addView(head)
        val first = Calendar.getInstance().apply { timeInMillis = calCursorDay; set(Calendar.DAY_OF_MONTH, 1) }
        val lead = first.get(Calendar.DAY_OF_WEEK) - 1
        val totalCells = ((lead + first.getActualMaximum(Calendar.DAY_OF_MONTH) + 6) / 7) * 7
        val gridFrom = startOfDay(first.timeInMillis - lead * 86_400_000L)
        val tasksByDay = calOccurrences(gridFrom, gridFrom + (totalCells - 1) * 86_400_000L)
            .groupBy { it.day }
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
                    timeInMillis = first.timeInMillis; add(Calendar.DAY_OF_YEAR, idx - lead)
                }
                idx++
                val cellDay = startOfDay(cellCal.timeInMillis)
                val dim = cellCal.get(Calendar.MONTH) != cursorMonth
                val selected = cellDay == calSelectedDay
                val dayTasks = tasksByDay[cellDay] ?: emptyList()
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    minimumHeight = dp(40)
                    setPadding(dp(1), dp(4), dp(1), dp(3))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { setMargins(0, 0, if (col == 6) 0 else dp(3), 0) }
                    alpha = if (dim && !selected) 0.35f else 1f
                    TerminalTheme.applySharpBorder(
                        this,
                        if (selected) palette.accent else palette.surface,
                        if (selected) palette.accent else palette.border, dp(1)
                    )
                    setOnClickListener { calSelectedDay = cellDay; calCursorDay = cellDay; renderPage() }
                }
                cell.addView(TextView(this).apply {
                    text = cellCal.get(Calendar.DAY_OF_MONTH).toString()
                    gravity = Gravity.CENTER
                    TerminalTheme.styleText(
                        this, if (selected) palette.onAccent else if (dim) palette.fgMuted else palette.fg,
                        12f, selected
                    )
                })
                if (dayTasks.isNotEmpty()) {
                    cell.addView(calDotsRow(dayTasks, dark = selected, center = true))
                } else {
                    // Jaga tinggi sel tetap sama walau tidak ada dot.
                    cell.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(1, dp(7)).apply {
                            setMargins(0, dp(3), 0, 0)
                        }
                    })
                }
                row.addView(cell)
            }
            wrap.addView(row)
        }
        return wrap
    }

    /** Baris list: jam persis di kiri (merah + "terlewat" di bawahnya kalau lewat),
     *  [x], chip, judul, edit ›. Tanpa meta kategori/tanggal.
     *  Kartu tanggal terpilih (Bulan/Daftar) dan "Tanpa Jam" Harian menampilkan
     *  baris bersyarat persis mockup, urut: #tag + pin, ↻ ulangi (+ durasi),
     *  ⏰ pengingat, catatan //, subtask — baris kosong tidak ditampilkan.
     *  compact = daftar SEMUA TASK: hanya jam, [ ], chip, judul (tanpa edit ›
     *  dan tanpa baris bersyarat). Label/warna mengikuti kartu halaman Task. */
    private fun calTaskRow(t: TaskItem, compact: Boolean = false, isCurrent: Boolean = true): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(6), 0, 0) }
        }
        val overdue = isCurrent && isOverdue(t)
        val isNext = isCurrent && isNextTask(t)
        row.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            minimumWidth = dp(48)
            setPadding(0, dp(8), dp(6), 0)
            addView(TextView(this@MainActivity).apply {
                text = if (t.timeHour >= 0)
                    String.format(Locale.getDefault(), "%02d:%02d", t.timeHour, t.timeMinute)
                else "--:--"
                TerminalTheme.styleText(
                    this,
                    when {
                        t.isDone -> palette.fgMuted
                        overdue -> palette.danger
                        t.timeHour >= 0 -> palette.amber
                        else -> palette.fgMuted
                    },
                    11f, true
                )
            })
            // Label kecil di bawah jam: selesai (abu-abu) / terlewat
            // (merah) / Next (oren, ikut berkedip bareng jamnya).
            val subLabel = when {
                !isCurrent -> null
                t.isDone -> "Selesai" to palette.fgMuted
                overdue -> "Terlewat" to palette.danger
                isNext -> "Next" to palette.amber
                else -> null
            }
            if (subLabel != null) addView(TextView(this@MainActivity).apply {
                text = subLabel.first
                setPadding(0, dp(2), 0, 0)
                TerminalTheme.styleText(this, subLabel.second, 8.5f, true)
            })
            if (isNext) {
                // Jam + "Next" berkedip oren; animator mati saat baris
                // lepas dari layar (refresh/pindah tab) biar tidak bocor.
                val blink = ObjectAnimator.ofFloat(this, "alpha", 1f, 0.25f).apply {
                    duration = 530
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                }
                addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) { blink.start() }
                    override fun onViewDetachedFromWindow(v: View) {
                        blink.cancel(); v.alpha = 1f
                    }
                })
            }
        })
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(7), dp(8), dp(7))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
            setOnClickListener { openTask(t) }
        }
        val r1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        r1.addView(TextView(this).apply {
            // Kejadian berikutnya: [↻] pratinjau, tidak bisa dicentang
            // (yang dicentang kejadian saat ini); ketuk = edit seri.
            text = if (!isCurrent) "[↻]" else if (t.isDone) "[x]" else "[ ]"
            minWidth = dp(30)
            setPadding(0, 0, dp(4), 0)
            isClickable = true
            TerminalTheme.styleText(this,
                if (!isCurrent) palette.fgMuted else if (t.isDone) palette.amber else palette.accent,
                11.5f, true)
            setOnClickListener { if (isCurrent) toggleCalTask(t) else openTask(t) }
        })
        r1.addView(catChip(t.categoryCode).apply {
            (layoutParams as LinearLayout.LayoutParams).setMargins(0, 0, dp(7), 0)
        })
        r1.addView(TextView(this).apply {
            text = t.title
            maxLines = 2
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            TerminalTheme.styleText(this, if (isCurrent && t.isDone) palette.fgMuted else palette.fg, 11.5f, true)
            if (isCurrent && t.isDone) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        })
        if (!compact) r1.addView(TextView(this).apply {
            text = "edit ›"
            setPadding(dp(6), 0, 0, 0)
            isClickable = true
            TerminalTheme.styleText(this, palette.amber, 10.5f, true)
            setOnClickListener { openTask(t) }
        })
        card.addView(r1)
        if (!compact) {
            // Baris bersyarat di bawah judul, indentasi dp(34) seperti
            // baris #tag sebelumnya. Urutan & label/warna sama dengan
            // kartu halaman Task (TaskAdapter).
            fun metaRow(text: CharSequence, color: Int, size: Float, bold: Boolean) {
                card.addView(TextView(this).apply {
                    this.text = text
                    setPadding(dp(34), dp(3), 0, 0)
                    TerminalTheme.styleText(this, color, size, bold)
                })
            }

            // 1) #tag bebas (kotak dashed amber) + 📌 pin + [SKIP] satu baris.
            val sb2 = android.text.SpannableStringBuilder()
            fun addTag(text: String, color: Int) {
                if (sb2.isNotEmpty()) sb2.append("  ")
                val start = sb2.length
                sb2.append(text.replace(' ', '\u00A0'))
                sb2.setSpan(ForegroundColorSpan(color), start, sb2.length,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb2.setSpan(StyleSpan(Typeface.BOLD), start, sb2.length,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            t.tags.forEach { tag ->
                if (sb2.isNotEmpty()) sb2.append("  ")
                val start = sb2.length
                sb2.append("#$tag".replace(' ', '\u00A0'))
                sb2.setSpan(DashedTagSpan(this, palette.amber, palette.amber),
                    start, sb2.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (t.pinned) addTag("📌", palette.amber)
            if (t.wontDo) addTag("[SKIP · tidak dilakukan]", palette.accent)
            if (sb2.isNotEmpty()) metaRow(sb2, palette.fgMuted, 10f, false)

            // 2) ↻ ulangi (+ durasi kalau ada). Durasi form disimpan
            // kelipatan 1440 menit = hari; 1440 (1 hari) itu default
            // task sehari, jadi tidak dilabeli biar tidak semua task
            // tampil "durasi 1 hari". Sisa legacy menit ditampilkan apa
            // adanya. Tanpa ulangi tapi berdurasi: baris durasi saja.
            val durationPart = when {
                t.durationMinutes > 1440 && t.durationMinutes % 1440 == 0 ->
                    "durasi ${t.durationMinutes / 1440} hari"
                t.durationMinutes > 0 && t.durationMinutes != 1440 ->
                    "durasi ${t.durationMinutes} menit"
                else -> null
            }
            val repeatPart = if (t.isRecurring())
                "↻ ${repeatLabelOf(t)}" else null
            val repeatLine = listOfNotNull(repeatPart, durationPart)
                .joinToString(" · ").takeIf { it.isNotEmpty() }
            if (repeatLine != null) metaRow(repeatLine, palette.accent, 10f, true)

            // 3) ⏰ pengingat: tunda (snooze) menang atas jenis pengingat.
            val snoozed = !t.isDone && t.snoozeUntilMillis > System.currentTimeMillis()
            if (snoozed || t.constantReminder || t.reminderEnabled) {
                metaRow(
                    when {
                        snoozed -> "⏰ tunda hingga " +
                            SimpleDateFormat("HH:mm", Locale.getDefault())
                                .format(Date(t.snoozeUntilMillis))
                        t.constantReminder -> "[CONST]"
                        t.reminderMinutes > 0 -> "⏰ ${t.reminderMinutes}m"
                        else -> "⏰ tepat waktu"
                    },
                    palette.amber, 10f, true
                )
            }

            // 4) Catatan //, garis miringnya amber tebal.
            if (t.notes.isNotBlank()) {
                val s = SpannableString("// ${t.notes}")
                s.setSpan(ForegroundColorSpan(palette.amber), 0, 2, 0)
                s.setSpan(StyleSpan(Typeface.BOLD), 0, 2, 0)
                metaRow(s, palette.fgMuted, 10.5f, false)
            }

            // 5) Subtask └─ [ ]/[x] judul; selesai dicoret + redup.
            // Ketuk subtask ikut membuka edit kartu (tidak toggle di sini).
            t.subtasks.forEach { st ->
                val s = SpannableString("└─ ${if (st.isDone) "[x]" else "[ ]"} ${st.title}")
                s.setSpan(ForegroundColorSpan(palette.amber), 0, 2, 0)
                s.setSpan(StyleSpan(Typeface.BOLD), 0, 2, 0)
                s.setSpan(
                    ForegroundColorSpan(if (st.isDone) palette.amber else palette.accent),
                    3, 6, 0
                )
                s.setSpan(StyleSpan(Typeface.BOLD), 3, 6, 0)
                if (st.isDone) {
                    s.setSpan(
                        ForegroundColorSpan(
                            androidx.core.graphics.ColorUtils
                                .setAlphaComponent(palette.fg, 128)
                        ),
                        7, s.length, 0
                    )
                    s.setSpan(StrikethroughSpan(), 7, s.length, 0)
                }
                metaRow(s, palette.fg, 10.5f, false)
            }
        }
        row.addView(card)
        return row
    }

    private fun calDayRows(day: Long): View {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val idLocale = Locale("id", "ID")
        val list = calOccurrences(day, day)
        if (list.isEmpty()) {
            wrap.addView(calIdleBox("0 tasks di tanggal ini. idle."))
        } else list.forEach { wrap.addView(calTaskRow(it.task, isCurrent = it.isCurrent)) }
        return wrap
    }

    private fun calDayTimeline(): View {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val idLocale = Locale("id", "ID")
        val n = calOccurrences(calSelectedDay, calSelectedDay).size
        wrap.addView(calHead("task --" + SimpleDateFormat("d MMM", idLocale).format(Date(calSelectedDay)), n))
        wrap.addView(calDayRows(calSelectedDay))
        return wrap
    }

    /** Blok Harian: border + bg tint warna kategori, meta rentang jam, garis "now" merah. */
    private fun calBlock(t: TaskItem, isCurrent: Boolean = true): View {
        val color = catColor(t.categoryCode)
        val block = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(2), 0, dp(4)) }
            TerminalTheme.applySharpBorder(this, mixColor(palette.bg, color, 0.14f), color, dp(1))
            setOnClickListener { openTask(t) }
        }
        val r1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        r1.addView(TextView(this).apply {
            text = if (!isCurrent) "[↻]" else if (t.isDone) "[x]" else "[ ]"
            minWidth = dp(30)
            setPadding(0, 0, dp(4), 0)
            isClickable = true
            TerminalTheme.styleText(this,
                if (!isCurrent) palette.fgMuted else if (t.isDone) palette.amber else palette.accent,
                11.5f, true)
            setOnClickListener { if (isCurrent) toggleCalTask(t) else openTask(t) }
        })
        r1.addView(catChip(t.categoryCode).apply {
            (layoutParams as LinearLayout.LayoutParams).setMargins(0, 0, dp(7), 0)
        })
        r1.addView(TextView(this).apply {
            text = t.title
            maxLines = 2
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            TerminalTheme.styleText(this, if (isCurrent && t.isDone) palette.fgMuted else palette.fg, 11.5f, true)
            if (isCurrent && t.isDone) paintFlags = paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
        })
        block.addView(r1)
        val start = Calendar.getInstance().apply {
            timeInMillis = t.dateMillis
            set(Calendar.HOUR_OF_DAY, t.timeHour); set(Calendar.MINUTE, t.timeMinute)
        }
        val end = (start.clone() as Calendar).apply {
            add(Calendar.MINUTE, if (t.durationMinutes > 0) t.durationMinutes else 60)
        }
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        block.addView(TextView(this).apply {
            val range = "${fmt.format(start.time)}–${fmt.format(end.time)}"
            text = withTags(
                if (isCurrent && isOverdue(t)) overdueMeta("", range) else range,
                t
            )
            setPadding(dp(34), dp(2), 0, 0)
            TerminalTheme.styleText(this, color, 10f, true)
        })
        return block
    }

    private fun calDayView(): View {
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val idLocale = Locale("id", "ID")
        val dayTasks = calOccurrences(calSelectedDay, calSelectedDay)
        wrap.addView(calHead(
            "task --" + SimpleDateFormat("d MMM", idLocale).format(Date(calSelectedDay)), dayTasks.size
        ))
        wrap.addView(TextView(this).apply {
            text = SimpleDateFormat("EEE, d MMMM yyyy", idLocale).format(Date(calSelectedDay))
            setPadding(dp(1), dp(7), 0, dp(4))
            TerminalTheme.styleText(this, palette.fg, 11.5f, true)
        })
        val noTime = dayTasks.filter { it.task.timeHour < 0 }
        if (noTime.isNotEmpty()) {
            wrap.addView(nsLabel("Tanpa Jam"))
            noTime.forEach { wrap.addView(calTaskRow(it.task, isCurrent = it.isCurrent)) }
        }
        val byHour = dayTasks.filter { it.task.timeHour >= 0 }.groupBy { it.task.timeHour }
        val today = startOfDay(System.currentTimeMillis())
        val now = Calendar.getInstance()
        for (h in 0..23) {
            val isNow = calSelectedDay == today && h == now.get(Calendar.HOUR_OF_DAY)
            val hourRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(2), 0, 0) }
            }
            hourRow.addView(TextView(this).apply {
                text = String.format(Locale.getDefault(), "%02d:00", h)
                minWidth = dp(48)
                setPadding(0, dp(4), dp(6), 0)
                TerminalTheme.styleText(this, palette.amber, 10.5f, true)
                if (isNow) {
                    alpha = if (cursorOn) 1f else 0.15f
                    calNowHourLabel = this
                }
            })
            val tasks = byHour[h].orEmpty().sortedBy { it.task.timeMinute }
            if (tasks.isEmpty()) {
                val slot = FrameLayout(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
                }
                if (isNow) {
                    slot.addView(View(this).apply {
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(2), Gravity.CENTER_VERTICAL
                        )
                        setBackgroundColor(palette.danger)
                    })
                    slot.addView(TextView(this).apply {
                        text = "now " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
                        setPadding(dp(5), dp(1), dp(5), dp(1))
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                            Gravity.END or Gravity.CENTER_VERTICAL
                        )
                        TerminalTheme.styleText(this, android.graphics.Color.WHITE, 9.5f, true)
                        setBackgroundColor(palette.danger)
                        translationY = -dp(9).toFloat()
                    })
                    calNowAnchor = slot
                } else {
                    slot.addView(dashedLine(palette.border).apply {
                        layoutParams = FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(1), Gravity.CENTER_VERTICAL
                        )
                    })
                }
                hourRow.addView(slot)
            } else {
                val slot = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                tasks.forEach { slot.addView(calBlock(it.task, it.isCurrent)) }
                hourRow.addView(slot)
            }
            wrap.addView(hourRow)
        }
        return wrap
    }

    // ---------- STATS ----------
    /**
     * Warna kategori satu-satunya: baca warna tersimpan (AUTO/MANUAL)
     * dari kategori. Profil, Kalender (dot/chip/blok), Stats, tile, dan
     * chip task semua lewat sini — tidak ada rumus urutan/hash lagi.
     * Kode tak dikenal (task yatim) jatuh ke palet auto deterministik.
     */
    private fun catColor(code: String): Int {
        val hex = repo.getCategories().firstOrNull { it.code == code }
            ?.let { Category.normalizeHex(it.colorHex) }
            ?.takeIf { it.isNotEmpty() }
            ?: Category.KNOWN_COLORS[code]
            ?: Category.AUTO_PALETTE[(code.hashCode() and 0x7fffffff) % Category.AUTO_PALETTE.size]
        return android.graphics.Color.parseColor(hex)
    }

    private fun mixColor(a: Int, b: Int, f: Float): Int {
        fun ch(shift: Int): Int {
            val av = (a shr shift) and 0xFF; val bv = (b shr shift) and 0xFF
            return (av + (bv - av) * f).toInt().coerceIn(0, 255)
        }
        return android.graphics.Color.rgb(ch(16), ch(8), ch(0))
    }

    private inner class DonutView(
        private val slices: List<Pair<Int, Float>>, private val strokeDp: Int = 17
    ) : View(this@MainActivity) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
        }
        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            val stroke = dp(strokeDp).toFloat()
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

    private fun dashedLine(lineColor: Int): View = object : View(this) {
        private val p = Paint().apply {
            color = lineColor
            strokeWidth = dp(1).toFloat()
            style = Paint.Style.STROKE
            pathEffect = DashPathEffect(floatArrayOf(dp(3).toFloat(), dp(3).toFloat()), 0f)
        }
        override fun onDraw(c: Canvas) {
            c.drawLine(0f, height / 2f, width.toFloat(), height / 2f, p)
        }
    }.apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)) }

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
        frame.addView(addFabButton())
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
                setPadding(dp(9), dp(8), dp(9), dp(14))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                TerminalTheme.applySharpBorder(this, palette.surface, palette.border)
            }
            b.addView(TextView(this).apply {
                TerminalTheme.styleText(this, palette.fgMuted, 12f, false)
                letterSpacing = 0.04f
                val s = SpannableString("$title ${list.size}")
                s.setSpan(ForegroundColorSpan(palette.accent), 0, title.length, 0)
                s.setSpan(StyleSpan(Typeface.BOLD), 0, title.length, 0)
                text = s
            })
            cats.map { c -> c to list.count { it.categoryCode == c.code } }
                .filter { it.second > 0 }
                .sortedByDescending { it.second }
                .chunked(3)
                .forEachIndexed { i, chunk ->
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(0, dp(if (i == 0) 6 else 4), 0, 0) }
                    }
                    chunk.forEach { (c, n) ->
                        row.addView(TextView(this).apply {
                            TerminalTheme.styleText(this, palette.fg, 10f, true)
                            val s = SpannableString("${c.code} $n")
                            s.setSpan(ForegroundColorSpan(palette.accent), 0, c.code.length, 0)
                            text = s
                            gravity = Gravity.CENTER_VERTICAL
                            minHeight = dp(22)
                            setPadding(dp(6), 0, dp(6), 0)
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply { setMargins(0, 0, dp(4), 0) }
                            TerminalTheme.applySharpBorder(this, palette.bg, palette.border, dp(1))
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

        // Heatmap 5x18 = 90 hari
        val heat = sectionBox(10)
        val monthNames = listOf("JAN", "FEB", "MAR", "APR", "MEI", "JUN", "JUL", "AGU", "SEP", "OKT", "NOV", "DES")
        val today = startOfDay(System.currentTimeMillis())
        val labelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(1), 0, dp(1), dp(5))
        }
        for (i in 3 downTo 0) {
            val cal = Calendar.getInstance().apply { timeInMillis = today; add(Calendar.MONTH, -i) }
            if (i != 3) labelRow.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            })
            labelRow.addView(TextView(this).apply {
                text = monthNames[cal.get(Calendar.MONTH)]
                TerminalTheme.styleText(this, palette.fgMuted, 10.5f, true)
            })
        }
        heat.addView(labelRow)
        val doneDays = done.groupingBy { startOfDay(it.completedAtMillis) }.eachCount()
        val gridRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (col in 0 until 18) {
            if (col > 0) gridRow.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            })
            val colView = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            for (r in 0 until 5) {
                val dayMs = today - (89 - (col * 5 + r)) * 86_400_000L
                val real = doneDays[dayMs] ?: 0
                val level = when { real >= 3 -> 2; real >= 1 -> 1; else -> 0 }
                val color = when (level) {
                    0 -> mixColor(palette.bg, palette.accent, 0.08f)
                    1 -> mixColor(palette.bg, palette.accent, 0.38f)
                    else -> mixColor(palette.bg, palette.accent, 0.90f)
                }
                colView.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(8), dp(8))
                        .apply { if (r < 4) bottomMargin = dp(3) }
                    setBackgroundColor(color)
                })
            }
            gridRow.addView(colView)
        }
        heat.addView(gridRow)
        box.addView(heat)

        // Grid bulan JAN..DES + bar chart dari hitungan per bulan (tahun berjalan)
        val year = Calendar.getInstance().get(Calendar.YEAR)
        val monthCounts = IntArray(12)
        tasks.forEach { t ->
            if (t.dateMillis <= 0) return@forEach // tanpa tanggal, bukan Jan 1970
            val cal = Calendar.getInstance().apply { timeInMillis = t.dateMillis }
            if (cal.get(Calendar.YEAR) == year) monthCounts[cal.get(Calendar.MONTH)]++
        }
        val maxMonth = monthCounts.max().coerceAtLeast(1)
        fun monthChip(label: String, value: Int, hot: Boolean): TextView = TextView(this).apply {
            TerminalTheme.styleText(this, palette.fgMuted, 10f, false)
            val s = SpannableString("$label\n$value")
            val n = label.length + 1
            s.setSpan(ForegroundColorSpan(if (hot) palette.fg else palette.fgMuted), 0, label.length, 0)
            s.setSpan(AbsoluteSizeSpan(10, true), 0, label.length, 0)
            s.setSpan(ForegroundColorSpan(if (hot) palette.amber else palette.fg), n, s.length, 0)
            s.setSpan(AbsoluteSizeSpan(12, true), n, s.length, 0)
            s.setSpan(StyleSpan(Typeface.BOLD), n, s.length, 0)
            text = s
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(4))
            TerminalTheme.applySharpBorder(
                this,
                if (hot) mixColor(palette.bg, palette.amber, 0.09f) else palette.surface,
                if (hot) palette.amber else palette.border,
                dp(1)
            )
        }
        for (r in 0 until 2) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(if (r == 0) 8 else 4), 0, 0) }
            }
            for (c in 0 until 6) {
                val m = r * 6 + c
                val hot = monthCounts[m] > 0 && monthCounts[m] >= maxMonth * 0.7
                row.addView(monthChip(monthNames[m], monthCounts[m], hot).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { setMargins(if (c == 0) 0 else dp(2), 0, if (c == 5) 0 else dp(2), 0) }
                })
            }
            box.addView(row)
        }

        val bars = sectionBox(10)
        val barRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (m in 0 until 12) {
            val colView = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            val track = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(12), dp(42))
                setPadding(dp(1), dp(1), dp(1), dp(1))
                TerminalTheme.applySharpBorder(this, palette.bg, palette.border, dp(1))
            }
            val fillDp = if (monthCounts[m] == 0) 0
                else maxOf(2, (monthCounts[m] * 40f / maxMonth).toInt())
            if (fillDp > 0) track.addView(View(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(fillDp), Gravity.BOTTOM
                )
                setBackgroundColor(palette.accent)
            })
            colView.addView(track)
            colView.addView(TextView(this).apply {
                text = String.format(Locale.getDefault(), "%02d", m + 1)
                setPadding(0, dp(4), 0, 0)
                TerminalTheme.styleText(this, palette.fgMuted, 9.5f)
            })
            barRow.addView(colView)
        }
        bars.addView(barRow)
        box.addView(bars)

        // > LS ./LISTS + donat + legenda
        box.addView(TextView(this).apply {
            TerminalTheme.styleText(this, palette.accent, 12.5f, true)
            letterSpacing = 0.05f
            setPadding(dp(1), dp(12), 0, dp(4))
            val s = SpannableString("> LS ./LISTS")
            s.setSpan(ForegroundColorSpan(palette.amber), 0, 1, 0)
            text = s
        })
        box.addView(dashedLine(palette.border))
        val donutBox = sectionBox(6).apply { setPadding(dp(10), dp(10), dp(10), dp(10)) }
        val donutRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        donutRow.addView(DonutView(cats.map { c ->
            catColor(c.code) to tasks.count { it.categoryCode == c.code }.toFloat()
        }).apply {
            layoutParams = LinearLayout.LayoutParams(dp(96), dp(96))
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
                ).apply { setMargins(0, dp(5) / 2, 0, dp(5) / 2) }
            }
            row.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(9), dp(9))
                    .apply { setMargins(0, 0, dp(7), 0) }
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
        cats.chunked(2).forEachIndexed { rowIdx, chunk ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(if (rowIdx == 0) 8 else 5), 0, 0) }
            }
            chunk.forEachIndexed { idx, c ->
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), dp(6), dp(8), dp(6))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { setMargins(if (idx == 0) 0 else dp(5) / 2, 0, if (idx == 0) dp(5) / 2 else 0, 0) }
                    TerminalTheme.applySharpBorder(this, palette.surface, palette.border)
                }
                cell.addView(TextView(this).apply {
                    text = c.code
                    minWidth = dp(32); minHeight = dp(20); gravity = Gravity.CENTER
                    setPadding(dp(5), 0, dp(5), 0)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, 0, dp(8), 0) }
                    TerminalTheme.styleText(this, palette.accent, 9.6f, true)
                    TerminalTheme.applySharpBorder(this, palette.bg, palette.border, dp(1))
                })
                cell.addView(TextView(this).apply {
                    text = c.name.lowercase()
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    TerminalTheme.styleText(this, palette.fg, 12f)
                })
                cell.addView(TextView(this).apply {
                    text = "${tasks.count { it.categoryCode == c.code }}"
                    TerminalTheme.styleText(this, palette.accent, 13f, true)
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

    // ---------- PROFIL ----------
    // Dibangun ulang persis mockup (view-profile): whoami, pstat, kategori,
    // set-row, notif preview live, aksi geser, suara, widget. Nilai dari CSS
    // mockup (1rem = 16sp): sec-head .78rem, set-row .78rem, pick .72rem, dst.
    private fun settingsPrefs() = getSharedPreferences("ciro_task_settings", Context.MODE_PRIVATE)

    private fun secHead(title: String, tag: String?, collapsed: Boolean = false): LinearLayout {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(12), 0, dp(6)) }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(dp(1), 0, dp(1), dp(4))
        }
        row.addView(TextView(this).apply {
            // ::before "> " terbuka / "» " terlipat, warna amber, judul uppercase ls .05
            text = android.text.SpannableString("${if (collapsed) "»" else ">"} ${title.uppercase()}").apply {
                setSpan(android.text.style.ForegroundColorSpan(palette.amber), 0, 1,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            letterSpacing = 0.05f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            TerminalTheme.styleText(this, if (collapsed) palette.fgMuted else palette.accent, 12.5f, true)
        })
        if (tag != null) row.addView(TextView(this).apply {
            text = "[$tag]"
            TerminalTheme.styleText(this, palette.fgMuted, 11.8f, true)
        })
        wrap.addView(row)
        wrap.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = dp(4).toFloat()
                setColor(android.graphics.Color.TRANSPARENT)
                setStroke(dp(1), palette.border, dp(4).toFloat(), dp(3).toFloat())
            }
        })
        return wrap
    }


    /**
     * Bagian Profil yang bisa dilipat (mockup): header ditekan untuk buka/tutup
     * isi di bawahnya. Default tertutup, state tersimpan di prefs
     * ("collapse_profil_<key>") jadi tetap sama setelah app dibuka lagi.
     * Mengembalikan container isi; pemanggil menambahkan view ke container itu.
     */
    private fun collapsibleSection(
        box: LinearLayout, key: String, title: String, tag: String?
    ): LinearLayout {
        val prefsKey = "collapse_profil_$key"
        var collapsed = settingsPrefs().getBoolean(prefsKey, true)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            visibility = if (collapsed) View.GONE else View.VISIBLE
        }
        var head = secHead(title, tag, collapsed)
        fun wireHead() {
            head.isClickable = true
            head.isFocusable = true
            head.contentDescription =
                "$title, ${if (collapsed) "terlipat, tekan untuk buka" else "tekan untuk lipat"}"
            head.setOnClickListener {
                collapsed = !collapsed
                settingsPrefs().edit().putBoolean(prefsKey, collapsed).apply()
                body.visibility = if (collapsed) View.GONE else View.VISIBLE
                // Bangun ulang header supaya tanda > / » dan redupnya ikut berubah.
                val idx = box.indexOfChild(head)
                box.removeView(head)
                head = secHead(title, tag, collapsed)
                wireHead()
                box.addView(head, idx)
            }
        }
        wireHead()
        box.addView(head)
        box.addView(body)
        return body
    }

    private fun dashedBtn(text: String, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = TerminalTheme.amberDollar(text, palette)
        gravity = Gravity.CENTER
        minHeight = dp(30)
        setPadding(dp(8), dp(6), dp(8), dp(6))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, dp(2), 0, dp(5)) }
        TerminalTheme.styleText(this, palette.accent, 12.2f, true)
        background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.RECTANGLE
            cornerRadius = dp(4).toFloat()
            setColor(android.graphics.Color.TRANSPARENT)
            setStroke(dp(1), palette.border, dp(4).toFloat(), dp(3).toFloat())
        }
        setOnClickListener { onClick() }
    }

    private fun pickChip(text: String, on: Boolean, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            gravity = Gravity.CENTER
            minHeight = dp(26)
            setPadding(dp(8), dp(5), dp(8), dp(5))
            tag = text
            TerminalTheme.styleText(this, if (on) palette.accent else palette.fg, 11.5f, on)
            TerminalTheme.applySharpBorder(
                this, if (on) palette.accentSoft else palette.surfaceAlt,
                if (on) palette.accent else palette.border, dp(1)
            )
            setOnClickListener { onClick() }
        }

    private fun restylePickRow(row: FlowLayout, selected: String) {
        for (i in 0 until row.childCount) {
            val chip = row.getChildAt(i) as TextView
            val on = chip.tag == selected
            TerminalTheme.styleText(chip, if (on) palette.accent else palette.fg, 11.5f, on)
            TerminalTheme.applySharpBorder(
                chip, if (on) palette.accentSoft else palette.surfaceAlt,
                if (on) palette.accent else palette.border, dp(1)
            )
        }
    }

    private fun nsLabel(text: String): TextView = TextView(this).apply {
        this.text = "--${text.uppercase()}"
        letterSpacing = 0.05f
        setPadding(0, dp(10), 0, dp(5))
        TerminalTheme.styleText(this, palette.fgMuted, 10.6f, true)
    }

    private fun nsHint(text: String): TextView = TextView(this).apply {
        this.text = android.text.SpannableString("// $text").apply {
            setSpan(android.text.style.ForegroundColorSpan(palette.amber), 0, 2,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, 2,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        setLineSpacing(0f, 1.5f)
        setPadding(0, dp(5), 0, 0)
        TerminalTheme.styleText(this, palette.fgMuted, 10.9f, false)
    }

    private fun setBox(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(9), dp(9), dp(9), dp(9))
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { setMargins(0, 0, 0, dp(12)) }
        TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
    }


    private fun streakDays(tasks: List<TaskItem>): Int {
        val days = tasks.filter { it.isDone && it.completedAtMillis > 0 }
            .map { startOfDay(it.completedAtMillis) }.toSet()
        var day = startOfDay(System.currentTimeMillis())
        if (day !in days) day -= 86_400_000L
        var streak = 0
        while (day in days) { streak++; day -= 86_400_000L }
        return streak
    }

    private fun profilPage(): View {
        val frame = FrameLayout(this)
        val box = pageBox()
        val tasks = repo.getTasks()
        val cats = repo.getCategories()
        val prefs = settingsPrefs()

        // ----- prof-head: [ciro] $ whoami -> ciro -----
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(4), 0, dp(12)) }
        }
        head.addView(TextView(this).apply {
            text = "[ciro]"
            gravity = Gravity.CENTER
            letterSpacing = 0.02f
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
                .apply { setMargins(0, 0, dp(10), 0) }
            TerminalTheme.styleText(this, palette.accent, 10.9f, true)
            TerminalTheme.applySharpBorder(this, palette.surfaceAlt, palette.border, dp(1))
        })
        val headText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        headText.addView(TextView(this).apply {
            text = android.text.SpannableString("\$ whoami → ciro").apply {
                setSpan(android.text.style.ForegroundColorSpan(palette.amber), 0, 10,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(android.text.style.RelativeSizeSpan(0.85f), 0, 10,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            TerminalTheme.styleText(this, palette.accent, 14.7f, true)
        })
        val uptimeDays = runCatching {
            val installed = packageManager.getPackageInfo(packageName, 0).firstInstallTime
            maxOf(1L, (System.currentTimeMillis() - installed) / 86_400_000L)
        }.getOrDefault(1L)
        headText.addView(TextView(this).apply {
            text = "uid=1000 · uptime ${uptimeDays}d · shell /bin/task"
            setPadding(0, dp(2), 0, 0)
            TerminalTheme.styleText(this, palette.fgMuted, 11.2f, false)
        })
        head.addView(headText)
        box.addView(head)

        // ----- prof-stats: total / streak / tuntas (data asli) -----
        val doneCount = tasks.count { it.isDone }
        val tuntasPct = if (tasks.isEmpty()) 0 else doneCount * 100 / tasks.size
        val statsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(12)) }
        }
        listOf(
            tasks.size.toString() to "TOTAL TASK",
            streakDays(tasks).toString() to "HARI STREAK",
            "$tuntasPct%" to "TUNTAS"
        ).forEachIndexed { i, (value, labelText) ->
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(6), dp(8), dp(6))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { if (i > 0) setMargins(dp(5), 0, 0, 0) }
                TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
            }
            cell.addView(TextView(this).apply {
                text = value
                TerminalTheme.styleText(this, palette.accent, 16f, true)
            })
            cell.addView(TextView(this).apply {
                text = labelText
                letterSpacing = 0.04f
                TerminalTheme.styleText(this, palette.fgMuted, 9.9f, false)
            })
            statsRow.addView(cell)
        }
        box.addView(statsRow)

        // ----- KATEGORI --KELOLA -----
        val kategoriBody = collapsibleSection(box, "kategori", "kategori --kelola", cats.size.toString())
        cats.forEach { c ->
            val count = tasks.count { it.categoryCode == c.code }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(6), dp(8), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(5)) }
                TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
            }
            row.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(14), dp(14))
                    .apply { setMargins(0, 0, dp(8), 0) }
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                    cornerRadius = dp(4).toFloat()
                    setColor(catColor(c.code))
                    setStroke(dp(1), palette.border)
                }
            })
            row.addView(catChip(c.code).apply {
                (layoutParams as LinearLayout.LayoutParams).setMargins(0, 0, dp(8), 0)
            })
            row.addView(TextView(this).apply {
                text = c.name.lowercase()
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, dp(6), 0) }
                TerminalTheme.styleText(this, palette.fg, 12.2f, true)
            })
            row.addView(TextView(this).apply {
                text = "[$count task]"
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                TerminalTheme.styleText(this, palette.fgMuted, 10.9f, false)
            })
            row.addView(TextView(this).apply {
                text = if (c.colorMode.equals(Category.COLOR_MANUAL, true)) "manual" else "auto"
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(dp(2), 0, dp(2), 0) }
                TerminalTheme.styleText(this, palette.fgMuted, 10.9f, false)
            })
            fun cmgrBtn(text: String, danger: Boolean, onClick: () -> Unit) = TextView(this).apply {
                this.text = text
                gravity = Gravity.CENTER
                minHeight = dp(24)
                setPadding(dp(7), dp(3), dp(7), dp(3))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(dp(4), 0, 0, 0) }
                TerminalTheme.styleText(this, if (danger) palette.amber else palette.fg, 10.9f, true)
                TerminalTheme.applySharpBorder(this, palette.surfaceAlt, palette.border, dp(1))
                setOnClickListener { onClick() }
            }
            row.addView(cmgrBtn("edit", false) { editCategoryDialog(c.code, c.name) })
            row.addView(cmgrBtn("rm", true) {
                if (c.code == "DEF") toastInfo("ERR: DEF = fallback, tidak bisa dihapus")
                else AlertDialog.Builder(this)
                    .setTitle("rm ${c.code}?")
                    .setMessage("$count task pindah ke DEF.")
                    .setPositiveButton("ya, hapus") { _, _ -> repo.deleteCategory(c.code); renderAll() }
                    .setNegativeButton("batal", null).show()
            })
            kategoriBody.addView(row)
        }
        kategoriBody.addView(dashedBtn("+ kategori baru") { editCategoryDialog(null, "") }
            .apply { (layoutParams as LinearLayout.LayoutParams).setMargins(0, dp(2), 0, dp(12)) })

        // ----- set-rows -----
        fun setRow(tile: String, text: String, chev: String, onClick: () -> Unit): LinearLayout {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(9), dp(7), dp(9), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(5)) }
                TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
                setOnClickListener { onClick() }
            }
            row.addView(TextView(this).apply {
                this.text = tile
                gravity = Gravity.CENTER
                letterSpacing = 0.04f
                minimumWidth = dp(34)
                minHeight = dp(20)
                setPadding(dp(5), dp(2), dp(5), dp(2))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, dp(9), 0) }
                TerminalTheme.styleText(this, palette.accent, 9.6f, true)
                TerminalTheme.applySharpBorder(this, palette.surfaceAlt, palette.border, dp(1))
            })
            row.addView(TextView(this).apply {
                this.text = text
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                TerminalTheme.styleText(this, palette.fg, 12.5f, false)
            })
            row.addView(TextView(this).apply {
                this.text = chev
                TerminalTheme.styleText(this, palette.fgMuted, 11.5f, false)
            })
            return row
        }
        val (themeTile, themeLabel) = when (repo.getThemeMode()) {
            TerminalThemeMode.DARK_GREEN -> "HIJAU" to "tema --hitam-hijau"
            TerminalThemeMode.DARK_AMBER -> "AMBER" to "tema --hitam-amber"
            TerminalThemeMode.LIGHT -> "PUTIH" to "tema --putih"
        }
        box.addView(setRow(themeTile, themeLabel, "ganti ›") {
            val modes = TerminalThemeMode.values()
            repo.setThemeMode(modes[(repo.getThemeMode().ordinal + 1) % modes.size])
            renderAll()
        })
        box.addView(setRow("BELL", "pengingat --cron", "07.00 ›") {
            toastInfo("Pengingat aktif jam 07.00 & 19.00")
        })
        box.addView(setRow("ALRM", "tes alarm --bunyi", "preview ›") {
            startActivity(Intent(this, AlarmActivity::class.java).apply {
                putExtra(AlarmScheduler.EXTRA_TEST, true)
            })
        })
        box.addView(setRow("CAL", "sync --calendar", "›") {
            toastInfo("Sinkronisasi kalender — belum tersambung")
        })
        box.addView(setRow("LANG", "locale", "Indonesia ›") {
            toastInfo("locale: Indonesia")
        })

        // ----- IZIN --ALARM (anti-kill, tetap fungsional) -----
        val izinBody = collapsibleSection(box, "izin", "izin --alarm", "anti-kill")
        val nextAlarm = getSharedPreferences("ciro_alarm", Context.MODE_PRIVATE)
            .getLong("next_alarm", 0L)
        val nextAlarmText = if (nextAlarm > System.currentTimeMillis())
            SimpleDateFormat("EEE, d MMM yyyy HH:mm", Locale("id", "ID")).format(Date(nextAlarm))
        else "Belum ada"
        izinBody.addView(label(
            "Battery Unrestricted: ${batteryUnrestricted()}\n" +
                "Exact Alarm: ${exactAlarmGranted()}\n" +
                "FullScreen Intent: ${fullScreenGranted()}\n" +
                "Alarm Berikutnya: $nextAlarmText",
            11f, palette.fg, false
        ))
        izinBody.addView(antiKillButton("[ Minta Izin Anti-Kill ]") { requestAntiKill() })
        izinBody.addView(antiKillButton("[ Test Alarm 5 Detik ]") { testAlarm5Detik() })
        izinBody.addView(label("// klik baris yang [ ] buat mengaktifkan", 10f, palette.fgMuted, false))
        izinBody.addView(permissionRow("alarm tepat waktu", exactAlarmGranted()) { requestExactAlarm() })
        izinBody.addView(permissionRow("notifikasi", notificationsGranted()) { requestNotifications() })
        izinBody.addView(permissionRow("layar penuh", fullScreenGranted()) { requestFullScreen() })
        izinBody.addView(permissionRow("baterai tanpa batas", batteryUnrestricted()) { requestBattery() })
        izinBody.addView(permissionRow("tampil di atas aplikasi lain", overlayGranted()) { requestOverlay() })

        // ----- NOTIF --PEMBERITAHUAN -----
        val notifBody = collapsibleSection(box, "notif", "notif --pemberitahuan", "android")
        var notifNormal = prefs.getBoolean("notif_normal", true)
        var notifPopup = prefs.getBoolean("notif_popup", true)
        var notifDetail = prefs.getString("notif_detail", "show") ?: "show"
        var notifSticky = prefs.getBoolean("notif_sticky", true)
        // "Matikan" label lama, sekarang Oke.
        var notifBtn1 = (prefs.getString("notif_btn1", "Selesai") ?: "Selesai")
            .let { if (it == "Matikan") "Oke" else it }
        var notifBtn2 = (prefs.getString("notif_btn2", "Tunda") ?: "Tunda")
            .let { if (it == "Matikan") "Oke" else it }

        val shade = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(10)) }
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = 6f * resources.displayMetrics.density
                setColor(android.graphics.Color.parseColor("#7D9AB0"))
                setStroke(dp(1), palette.border)
            }
        }
        val shadeTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(2), 0, dp(2), dp(8))
        }
        shadeTop.addView(TextView(this).apply {
            text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            TerminalTheme.styleText(this, android.graphics.Color.WHITE, 10.9f, true)
        })
        shadeTop.addView(TextView(this).apply {
            text = "▲ ◉ ▭"
            letterSpacing = 0.12f
            TerminalTheme.styleText(this, android.graphics.Color.WHITE, 9.6f, true)
        })
        shade.addView(shadeTop)
        val notifCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(11), dp(12), dp(9))
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = 12f * resources.displayMetrics.density
                setColor(android.graphics.Color.WHITE)
            }
            elevation = dp(2).toFloat()
        }
        val stickyTag = TextView(this).apply {
            text = "MENEMPEL"
            letterSpacing = 0.04f
            setPadding(dp(5), dp(1), dp(5), dp(1))
            TerminalTheme.styleText(this, palette.amber, 9f, true)
            TerminalTheme.applySharpBorder(this, palette.accentSoft, palette.amber, dp(1))
        }
        val notifHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        notifHead.addView(TextView(this).apply {
            text = "✓"
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18))
                .apply { setMargins(0, 0, dp(6), 0) }
            TerminalTheme.styleText(this, android.graphics.Color.parseColor("#2563EB"), 9.9f, true)
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(android.graphics.Color.parseColor("#FFF7E6"))
                setStroke(dp(2), android.graphics.Color.parseColor("#F5A623"))
            }
        })
        notifHead.addView(TextView(this).apply {
            text = "CiroTask"
            setPadding(0, 0, dp(6), 0)
            TerminalTheme.styleText(this, android.graphics.Color.parseColor("#2563EB"), 10.9f, true)
        })
        notifHead.addView(TextView(this).apply {
            text = "· Sekarang"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            TerminalTheme.styleText(this, android.graphics.Color.parseColor("#6B7280"), 10.9f, false)
        })
        notifHead.addView(stickyTag)
        notifCard.addView(notifHead)
        notifCard.addView(TextView(this).apply {
            text = "Belanja di supermarket"
            setPadding(0, dp(6), 0, 0)
            setLineSpacing(0f, 1.35f)
            TerminalTheme.styleText(this, android.graphics.Color.parseColor("#111111"), 14.1f, true)
        })
        val notifDetailTv = TextView(this).apply {
            text = "FAM keluarga · Hari ini 12:30 · pengingat tepat waktu"
            setPadding(0, dp(3), 0, 0)
            setLineSpacing(0f, 1.45f)
            TerminalTheme.styleText(this, android.graphics.Color.parseColor("#6B7280"), 10.9f, false)
        }
        notifCard.addView(notifDetailTv)
        val notifActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, 0)
        }
        fun notifActionBtn(): TextView = TextView(this).apply {
            minHeight = dp(24)
            setPadding(0, dp(2), dp(18), dp(2))
            TerminalTheme.styleText(this, android.graphics.Color.parseColor("#2563EB"), 12.2f, true)
        }
        val action1 = notifActionBtn()
        val action2 = notifActionBtn()
        fun notifActionToast(labelText: String) = toastInfo(when (labelText) {
            "Selesai" -> "[x] SELESAI — dari notif"
            "Tunda" -> "snooze — notif ditunda dari bilah status"
            "Buka" -> "\$ buka task dari notif"
            else -> "\$ oke — diamkan bunyi, pengingat sebelum bunyi lagi tepat waktu"
        })
        action1.setOnClickListener { notifActionToast(notifBtn1) }
        action2.setOnClickListener { notifActionToast(notifBtn2) }
        notifActions.addView(action1); notifActions.addView(action2)
        notifCard.addView(notifActions)
        shade.addView(notifCard)
        notifBody.addView(shade)
        val notifOffNote = label("", 10.5f, palette.fgMuted, false).apply {
            visibility = View.GONE
            setPadding(0, 0, 0, dp(10))
        }
        notifBody.addView(notifOffNote)

        val notifBox = setBox()
        val stickySwitch = TextView(this).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(18))
        }
        val stickyHint = nsHint("")
        val kindHint = nsHint("")
        val kindSwitches = mutableListOf<Pair<TextView, () -> Boolean>>()
        fun renderNotifPreview() {
            // Jenis pemberitahuan: preview shade hilang kalau notif biasa OFF.
            shade.visibility = if (notifNormal) View.VISIBLE else View.GONE
            notifOffNote.visibility = if (notifNormal) View.GONE else View.VISIBLE
            notifOffNote.text = "// notif biasa OFF — alarm tetap bunyi" +
                if (notifPopup) " dan popup layar penuh tetap muncul."
                else ", tanpa notif dan tanpa popup."
            kindHint.text = android.text.SpannableString(
                "// " + when {
                    notifNormal && notifPopup ->
                        "notif di bilah status + popup layar penuh, dua-duanya muncul."
                    notifNormal ->
                        "cuma notif di bilah status, tanpa popup layar penuh."
                    notifPopup ->
                        "cuma popup layar penuh, tanpa notif di bilah status."
                    else -> "alarm cuma bunyi, tanpa notif dan tanpa popup."
                }
            ).apply {
                setSpan(android.text.style.ForegroundColorSpan(palette.amber), 0, 2,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            kindSwitches.forEach { (sw, get) ->
                val on = get()
                sw.text = if (on) "ON" else "OFF"
                TerminalTheme.styleText(
                    sw, if (on) palette.onAccent else palette.fgMuted, 9.3f, true
                )
                TerminalTheme.applySharpBorder(
                    sw,
                    if (on) palette.accent else android.graphics.Color.TRANSPARENT,
                    if (on) palette.accent else palette.border, dp(1)
                )
            }
            notifDetailTv.visibility = if (notifDetail == "show") View.VISIBLE else View.GONE
            action1.text = notifBtn1
            action2.text = notifBtn2
            stickyTag.visibility = if (notifSticky) View.VISIBLE else View.GONE
            stickyHint.text = android.text.SpannableString(
                "// " + if (notifSticky)
                    "notif tetap di bilah status sampai kamu ambil tindakan — ga bisa digeser hilang."
                else "notif bisa digeser hilang dari bilah status kayak notif biasa."
            ).apply {
                setSpan(android.text.style.ForegroundColorSpan(palette.amber), 0, 2,
                    android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            stickySwitch.text = if (notifSticky) "ON" else "OFF"
            TerminalTheme.styleText(
                stickySwitch,
                if (notifSticky) palette.onAccent else palette.fgMuted, 9.3f, true
            )
            TerminalTheme.applySharpBorder(
                stickySwitch,
                if (notifSticky) palette.accent else android.graphics.Color.TRANSPARENT,
                if (notifSticky) palette.accent else palette.border, dp(1)
            )
        }
        notifBox.addView(nsLabel("Jenis Pemberitahuan").apply { setPadding(0, 0, 0, dp(5)) })
        fun kindRow(
            title: String, get: () -> Boolean, toggle: () -> Unit
        ): LinearLayout {
            val sw = TextView(this).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(18))
            }
            kindSwitches.add(sw to get)
            return LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(6), dp(8), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(5)) }
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                    cornerRadius = dp(4).toFloat()
                    setColor(palette.surfaceAlt)
                    setStroke(dp(1), palette.border, dp(4).toFloat(), dp(3).toFloat())
                }
                setOnClickListener { toggle(); renderNotifPreview() }
                addView(TextView(this@MainActivity).apply {
                    text = title
                    layoutParams = LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                    )
                    TerminalTheme.styleText(this, palette.fg, 12.2f, true)
                })
                addView(sw)
            }
        }
        notifBox.addView(kindRow("Notif Biasa", { notifNormal }) {
            notifNormal = !notifNormal
            prefs.edit().putBoolean("notif_normal", notifNormal).apply()
            toastInfo(if (notifNormal) "Notif biasa: ON" else "Notif biasa: OFF")
        })
        notifBox.addView(kindRow("Popup Layar Penuh", { notifPopup }) {
            notifPopup = !notifPopup
            prefs.edit().putBoolean("notif_popup", notifPopup).apply()
            toastInfo(if (notifPopup) "Popup layar penuh: ON" else "Popup layar penuh: OFF")
        })
        notifBox.addView(kindHint)
        notifBox.addView(nsLabel("Rincian Notifikasi").apply { setPadding(0, 0, 0, dp(5)) })
        val detailRow = FlowLayout(this)
        detailRow.addView(pickChip("Tampilkan", notifDetail == "show") {
            notifDetail = "show"
            prefs.edit().putString("notif_detail", notifDetail).apply()
            restylePickRow(detailRow, "Tampilkan"); renderNotifPreview()
            toastInfo("Rincian notif: Tampilkan")
        })
        detailRow.addView(pickChip("Sembunyikan", notifDetail == "hide") {
            notifDetail = "hide"
            prefs.edit().putString("notif_detail", notifDetail).apply()
            restylePickRow(detailRow, "Sembunyikan"); renderNotifPreview()
            toastInfo("Rincian notif: Sembunyikan")
        })
        notifBox.addView(detailRow)
        notifBox.addView(nsLabel("Pengingat yang Menempel"))
        val stickyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(5), 0, 0) }
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = dp(4).toFloat()
                setColor(palette.surfaceAlt)
                setStroke(dp(1), palette.border, dp(4).toFloat(), dp(3).toFloat())
            }
            setOnClickListener {
                notifSticky = !notifSticky
                prefs.edit().putBoolean("notif_sticky", notifSticky).apply()
                renderNotifPreview()
                toastInfo(if (notifSticky) "Pengingat menempel: ON" else "Pengingat menempel: OFF")
            }
        }
        stickyRow.addView(TextView(this).apply {
            text = "Pengingat Menempel"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            TerminalTheme.styleText(this, palette.fg, 12.2f, true)
        })
        stickyRow.addView(stickySwitch)
        notifBox.addView(stickyRow)
        notifBox.addView(stickyHint)
        fun notifBtnRow(labelText: String, current: () -> String, set: (String) -> Unit): FlowLayout {
            notifBox.addView(nsLabel(labelText))
            val row = FlowLayout(this)
            listOf("Selesai", "Tunda", "Buka", "Oke").forEach { opt ->
                row.addView(pickChip(opt, current() == opt) {
                    set(opt)
                    restylePickRow(row, opt); renderNotifPreview()
                })
            }
            notifBox.addView(row)
            return row
        }
        notifBtnRow("Tombol Notifikasi Tugas — Tombol 1", { notifBtn1 }) {
            notifBtn1 = it
            prefs.edit().putString("notif_btn1", it).apply()
            toastInfo("Tombol 1 notif: $it")
        }
        notifBtnRow("Tombol Notifikasi Tugas — Tombol 2", { notifBtn2 }) {
            notifBtn2 = it
            prefs.edit().putString("notif_btn2", it).apply()
            toastInfo("Tombol 2 notif: $it")
        }
        notifBox.addView(nsHint("preview di atas langsung berubah ngikutin pilihan ini."))
        notifBody.addView(notifBox)
        renderNotifPreview()

        // ----- AKSI --GESER -----
        val aksiBody = collapsibleSection(box, "aksi", "aksi --geser", "swipe")
        val swipeBox = setBox()
        swipeBox.addView(nsHint(
            "geser task di daftar: setengah = tombol aksi muncul · geser penuh (>60%) " +
                "kanan = langsung selesai · geser penuh kiri = langsung hapus."
        ).apply { setPadding(0, 0, 0, dp(4)) })
        val swipeOpts = listOf(
            "Selesai" to "Selesai", "tanggal" to "Tanggal", "pin" to "Pin",
            "wontdo" to "Tidak Akan Dilakukan", "hapus" to "Hapus", "none" to "Kosong"
        )
        val swipeDefaults = mapOf(
            "right" to listOf("Selesai", "tanggal"),
            "left" to listOf("wontdo", "pin", "hapus")
        )
        fun swipeSlot(side: String, index: Int): String =
            prefs.getString("swipe_${side}_$index", swipeDefaults.getValue(side)[index])
                ?: swipeDefaults.getValue(side)[index]
        val swipeRows = mutableListOf<Triple<String, Int, FlowLayout>>()
        listOf(
            Triple("right", "Geser ke kanan →", listOf("Kiri", "Kanan")),
            Triple("left", "Geser ke kiri ←", listOf("Kiri", "Tengah", "Kanan"))
        ).forEach { (side, title, slots) ->
            swipeBox.addView(nsLabel(title))
            slots.forEachIndexed { i, slotName ->
                swipeBox.addView(TextView(this).apply {
                    text = "--$slotName"
                    setPadding(0, dp(6), 0, dp(5))
                    TerminalTheme.styleText(this, palette.fgMuted, 10.6f, true)
                })
                val row = FlowLayout(this)
                val selectedLabel = swipeOpts.first { it.first == swipeSlot(side, i) }.second
                swipeOpts.forEach { (opt, optLabel) ->
                    row.addView(pickChip(optLabel, selectedLabel == optLabel) {
                        prefs.edit().putString("swipe_${side}_$i", opt).apply()
                        restylePickRow(row, optLabel)
                        toastInfo(
                            "aksi geser ${if (side == "right") "kanan" else "kiri"} · " +
                                "${slotName.lowercase()} = $optLabel"
                        )
                    })
                }
                swipeRows += Triple(side, i, row)
                swipeBox.addView(row)
            }
        }
        swipeBox.addView(dashedBtn("\$ setel ulang ke bawaan default") {
            val edit = prefs.edit()
            swipeDefaults.forEach { (side, slots) ->
                slots.forEachIndexed { i, opt -> edit.putString("swipe_${side}_$i", opt) }
            }
            edit.apply()
            swipeRows.forEach { (side, i, row) ->
                restylePickRow(row, swipeOpts.first { it.first == swipeSlot(side, i) }.second)
            }
            toastInfo("\$ aksi geser: setel ulang ke default")
        }.apply { (layoutParams as LinearLayout.LayoutParams).setMargins(0, dp(8), 0, 0) })
        aksiBody.addView(swipeBox)

        // ----- SUARA --PEMBERITAHUAN -----
        val suaraBody = collapsibleSection(box, "suara", "suara --pemberitahuan", "webaudio")
        val soundBox = setBox()
        soundBox.addView(nsLabel("Nada default").apply { setPadding(0, 0, 0, dp(5)) })
        soundBox.addView(nsHint(
            "dipakai tes alarm dan prioritas yang nadanya \"Ikut default\"."
        ).apply { setPadding(0, 0, 0, dp(5)) })
        var soundSel = prefs.getString("sound_sel", "pop") ?: "pop"
        val sounds = mutableListOf(
            Triple("none", "Tidak ada", "0s"),
            Triple("bawaan", "Bawaan", "1s"),
            Triple("pop", "Terminal Pop", "2s"),
            Triple("acclivity", "Acclivity", "1s"),
            Triple("alarm", "Alarm", "4s"),
            Triple("beep", "Beep", "7s"),
            Triple("bell", "Bicycle Bell", "1s")
        )
        prefs.getString("sound_custom_name", null)?.let { sounds += Triple("custom", it, "impor") }
        val soundRows = mutableListOf<Pair<String, LinearLayout>>()
        val prioLabels = listOf("Tanpa", "Rendah", "Sedang", "Tinggi")
        val prioValueViews = mutableListOf<Pair<Int, TextView>>()
        fun soundNameOf(id: String, priority: Int? = null): String = when (id) {
            "default" -> "Ikut default"
            "custom" -> (priority?.let { prefs.getString("sound_prio_${it}_custom_name", null) }
                ?: prefs.getString("sound_custom_name", null) ?: "Nada impor")
            else -> sounds.firstOrNull { it.first == id }?.second ?: id
        }
        fun refreshPrioSoundRows() {
            prioValueViews.forEach { (priority, valueTv) ->
                val sel = prefs.getString("sound_prio_$priority", "default") ?: "default"
                valueTv.text = if (sel == "default")
                    "Ikut default (${soundNameOf(soundSel)})"
                else soundNameOf(sel, priority)
            }
        }
        fun restyleSoundRows() {
            soundRows.forEach { (id, row) ->
                val on = id == soundSel
                val radio = row.getChildAt(0) as TextView
                val name = row.getChildAt(1) as TextView
                radio.text = if (on) "(•)" else "( )"
                TerminalTheme.styleText(radio, if (on) palette.accent else palette.fgMuted, 12.5f, true)
                TerminalTheme.styleText(name, if (on) palette.accent else palette.fg, 12.5f, false)
                TerminalTheme.applySharpBorder(
                    row, if (on) palette.accentSoft else palette.surface,
                    if (on) palette.accent else palette.border, dp(1)
                )
            }
            refreshPrioSoundRows()
        }
        sounds.forEach { (id, name, dur) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(32)
                setPadding(dp(9), dp(7), dp(9), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(5)) }
                setOnClickListener {
                    soundSel = id
                    prefs.edit().putString("sound_sel", id).apply()
                    restyleSoundRows()
                    previewSound(id)
                }
            }
            row.addView(TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, dp(9), 0) }
            })
            row.addView(TextView(this).apply {
                text = name
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, dp(9), 0) }
            })
            row.addView(TextView(this).apply {
                text = "[> play]"
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                TerminalTheme.styleText(this, palette.amber, 10.6f, true)
            })
            row.addView(TextView(this).apply {
                text = dur
                TerminalTheme.styleText(this, palette.fgMuted, 11.2f, true)
            })
            soundRows += id to row
            soundBox.addView(row)
        }
        restyleSoundRows()
        fun launchSoundImport(target: Int) {
            prefs.edit().putInt("sound_import_target", target).apply()
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "audio/*"
            }
            runCatching { startActivityForResult(intent, REQ_IMPORT_SOUND) }
                .onFailure {
                    prefs.edit().remove("sound_import_target").apply()
                    toastInfo("pemilih file tidak bisa dibuka di HP ini")
                }
        }
        soundBox.addView(dashedBtn("+ impor nada / musik (default)") {
            launchSoundImport(-1)
        })

        // Nada per prioritas: tiap prioritas boleh punya nada sendiri.
        // Belum diatur / "Ikut default" = pakai nada default di atas.
        soundBox.addView(nsLabel("Nada per prioritas"))
        soundBox.addView(nsHint(
            "tap baris prioritas buat pilih nadanya (langsung preview). " +
                "impor file juga bisa per prioritas dari pilihan paling bawah."
        ).apply { setPadding(0, 0, 0, dp(5)) })
        fun choosePrioSound(priority: Int) {
            val options = mutableListOf<Pair<String, String>>()
            options += "default" to "Ikut default (${soundNameOf(soundSel)})"
            sounds.filter { it.first != "custom" }
                .forEach { options += it.first to it.second }
            val prioCustomName = prefs.getString("sound_prio_${priority}_custom_name", null)
            val globalCustomName = prefs.getString("sound_custom_name", null)
            when {
                prioCustomName != null -> options += "custom" to prioCustomName
                globalCustomName != null ->
                    options += "custom" to "$globalCustomName (impor default)"
            }
            options += "import" to "+ Impor nada / musik…"
            val current = prefs.getString("sound_prio_$priority", "default") ?: "default"
            val checked = options.indexOfFirst { it.first == current }.coerceAtLeast(0)
            lateinit var dialog: AlertDialog
            dialog = AlertDialog.Builder(this)
                .setTitle("Nada prioritas ${prioLabels[priority]}")
                .setSingleChoiceItems(
                    options.map { it.second }.toTypedArray(), checked
                ) { _, which ->
                    val (id, _) = options[which]
                    dialog.dismiss()
                    if (id == "import") {
                        launchSoundImport(priority)
                    } else {
                        prefs.edit().putString("sound_prio_$priority", id).apply()
                        refreshPrioSoundRows()
                        toastInfo("nada ${prioLabels[priority]}: ${soundNameOf(id, priority)}")
                        previewSound(
                            if (id == "default") soundSel else id,
                            if (id == "custom")
                                prefs.getString("sound_prio_${priority}_custom_uri", null)
                            else null
                        )
                    }
                }
                .setNegativeButton("Batal", null)
                .create()
            dialog.show()
        }
        listOf(3, 2, 1, 0).forEach { priority ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(32)
                setPadding(dp(9), dp(7), dp(9), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(5)) }
                TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
                setOnClickListener { choosePrioSound(priority) }
            }
            row.addView(TextView(this).apply {
                text = prioLabels[priority]
                layoutParams = LinearLayout.LayoutParams(dp(64), ViewGroup.LayoutParams.WRAP_CONTENT)
                TerminalTheme.styleText(
                    this,
                    if (priority >= 3) palette.danger else palette.fg, 12.5f, true
                )
            })
            val valueTv = TextView(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                ).apply { setMargins(0, 0, dp(9), 0) }
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                TerminalTheme.styleText(this, palette.accent, 12.5f, false)
            }
            prioValueViews += priority to valueTv
            row.addView(valueTv)
            row.addView(TextView(this).apply {
                text = "ganti >"
                TerminalTheme.styleText(this, palette.amber, 10.6f, true)
            })
            soundBox.addView(row)
        }
        refreshPrioSoundRows()
        soundBox.addView(nsHint("file impor diputar lokal dari perangkat ini aja — tidak diupload ke mana-mana."))
        soundBox.addView(nsHint(
            "nada panjang = susah kelewat. nada bawaan disintesis langsung di HP — tanpa file. " +
                "tap baris = pilih + dengar preview. alarm task bunyi pakai nada " +
                "prioritasnya; kalau belum diatur atau file-nya rusak/hilang, " +
                "jatuh ke nada default. berulang s/d SELESAI / snooze / dimatikan."
        ))
        suaraBody.addView(soundBox)

        // ----- BACKUP --TELEGRAM -----
        val backupBody = collapsibleSection(box, "backup", "backup --telegram", "auto")
        val backupBox = setBox()
        backupBox.addView(nsHint(
            "tiap task di-edit, disimpan, atau dihapus, cadangan (task + kategori + " +
                "pengaturan) langsung terkirim otomatis ke Telegram. mirip CiroDisiplin, " +
                "tapi cuma Telegram — tidak ke Drive."
        ).apply { setPadding(0, 0, 0, dp(4)) })
        var backupAuto = BackupManager.isAutoEnabled(this)
        val backupSwitch = TextView(this).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(18))
        }
        fun restyleBackupSwitch() {
            backupSwitch.text = if (backupAuto) "ON" else "OFF"
            TerminalTheme.styleText(
                backupSwitch,
                if (backupAuto) palette.onAccent else palette.fgMuted, 9.3f, true
            )
            TerminalTheme.applySharpBorder(
                backupSwitch,
                if (backupAuto) palette.accent else android.graphics.Color.TRANSPARENT,
                if (backupAuto) palette.accent else palette.border, dp(1)
            )
        }
        restyleBackupSwitch()
        val backupRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(5), 0, dp(5)) }
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = dp(4).toFloat()
                setColor(palette.surfaceAlt)
                setStroke(dp(1), palette.border, dp(4).toFloat(), dp(3).toFloat())
            }
            setOnClickListener {
                backupAuto = !backupAuto
                BackupManager.setAutoEnabled(this@MainActivity, backupAuto)
                restyleBackupSwitch()
                toastInfo(if (backupAuto) "Auto backup: ON" else "Auto backup: OFF")
            }
        }
        backupRow.addView(TextView(this).apply {
            text = "Auto Backup"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            TerminalTheme.styleText(this, palette.fg, 12.2f, true)
        })
        backupRow.addView(backupSwitch)
        backupBox.addView(backupRow)
        backupBox.addView(TextView(this).apply {
            text = "pemicu: [EDIT] [SAVE] [DEL]"
            setPadding(0, dp(2), 0, 0)
            TerminalTheme.styleText(this, palette.fgMuted, 10.9f, true)
        })
        backupBox.addView(nsLabel("Backup Terakhir"))
        val backupLastTv = TextView(this).apply {
            TerminalTheme.styleText(this, palette.fg, 11.5f, false)
        }
        val backupLogTv = TextView(this).apply {
            setPadding(0, dp(4), 0, 0)
            setLineSpacing(0f, 1.4f)
            TerminalTheme.styleText(this, palette.fgMuted, 10.9f, false)
        }
        fun refreshBackupStatus() {
            backupLastTv.text = prefs.getString(BackupManager.PREF_LAST, null)
                ?: "belum pernah backup"
            val log = prefs.getString(BackupManager.PREF_LOG, "") ?: ""
            backupLogTv.text = log
            backupLogTv.visibility = if (log.isBlank()) View.GONE else View.VISIBLE
        }
        refreshBackupStatus()
        backupBox.addView(backupLastTv)
        backupBox.addView(backupLogTv)
        backupBox.addView(dashedBtn("\$ backup sekarang") {
            BackupManager.backupNow(this, repo.exportBackupJson())
            // Upload async: segarkan status/log setelah hasil tercatat.
            backupLastTv.postDelayed({ refreshBackupStatus() }, 3_500)
        }.apply { (layoutParams as LinearLayout.LayoutParams).setMargins(0, dp(8), 0, 0) })
        backupBox.addView(nsLabel("Restore Backup"))
        backupBox.addView(nsHint(
            "pilih file .cirotask / .json dari chat Telegram. task (termasuk " +
                "selesai/belum + centang subtask), kategori, dan pengaturan " +
                "sekarang ditimpa isi file — ada konfirmasi dulu sebelum jalan."
        ).apply { setPadding(0, 0, 0, dp(4)) })
        backupBox.addView(dashedBtn("\$ restore dari file backup") {
            // .cirotask tidak punya MIME khusus, jadi tampilkan semua file;
            // isi file divalidasi pas dipilih (bukan backup = ditolak).
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
            }
            runCatching { startActivityForResult(intent, REQ_RESTORE_BACKUP) }
                .onFailure { toastInfo("pemilih file tidak bisa dibuka di HP ini") }
        })
        val restoreLast = prefs.getString(BackupManager.PREF_RESTORE_LAST, null)
        if (restoreLast != null) {
            backupBox.addView(TextView(this).apply {
                text = "restore terakhir: $restoreLast"
                setPadding(0, dp(2), 0, 0)
                TerminalTheme.styleText(this, palette.fgMuted, 10.9f, false)
            })
        }
        backupBody.addView(backupBox)

        // ----- WIDGET --STDOUT -----
        val widgetBody = collapsibleSection(box, "widget", "widget --stdout", null)
        // Tanpa tanggal urut paling belakang di widget, bukan epoch.
        val upcoming = tasks.filter { !it.isDone }
            .sortedBy { if (it.dateMillis > 0) it.dateMillis else Long.MAX_VALUE }
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun widgetBox(dark: Boolean): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            TerminalTheme.applySharpBorder(
                this,
                if (dark) android.graphics.Color.parseColor("#060A06") else palette.surface,
                if (dark) android.graphics.Color.parseColor("#2D5A2D") else palette.border, dp(1)
            )
        }
        fun widgetHead(boxW: LinearLayout, title: String, count: String) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(TextView(this).apply {
                text = title.uppercase()
                letterSpacing = 0.04f
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                TerminalTheme.styleText(this, palette.accent, 10.9f, true)
            })
            row.addView(TextView(this).apply {
                text = count
                TerminalTheme.styleText(this, palette.amber, 10.9f, true)
            })
            boxW.addView(row.apply { setPadding(0, 0, 0, dp(6)) })
        }
        fun gridRow(left: LinearLayout, right: LinearLayout): LinearLayout {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(5)) }
            }
            left.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            right.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                .apply { setMargins(dp(5), 0, 0, 0) }
            row.addView(left); row.addView(right)
            return row
        }
        // Widget 1: daftar task berikutnya
        val w1 = widgetBox(false)
        widgetHead(w1, "~/tasks --all", upcoming.size.toString())
        upcoming.take(4).forEach { t ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(3), 0, dp(3))
            }
            row.addView(TextView(this).apply {
                text = t.categoryCode
                gravity = Gravity.CENTER
                minimumWidth = dp(28)
                minHeight = dp(18)
                setPadding(dp(4), dp(1), dp(4), dp(1))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, dp(6), 0) }
                TerminalTheme.styleText(this, palette.accent, 9f, true)
                TerminalTheme.applySharpBorder(this, palette.surfaceAlt, palette.border, dp(1))
            })
            row.addView(TextView(this).apply {
                text = t.title
                maxLines = 2
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                TerminalTheme.styleText(this, palette.fg, 10.6f, false)
            })
            row.addView(TextView(this).apply {
                text = if (t.dateMillis > 0)
                    SimpleDateFormat("d MMM", Locale("id", "ID")).format(Date(t.dateMillis))
                else "tanpa tanggal"
                TerminalTheme.styleText(this, palette.fgMuted, 10.6f, false)
            })
            w1.addView(row)
        }
        if (upcoming.isEmpty()) w1.addView(TextView(this).apply {
            text = "0 task. idle."
            TerminalTheme.styleText(this, palette.fgMuted, 10.6f, false)
        })
        // Widget 2 (dark): donut per kategori
        val w2 = widgetBox(true)
        widgetHead(w2, "~/tasks --all", tasks.size.toString())
        val catCounts = cats.map { c ->
            Triple(c, tasks.count { it.categoryCode == c.code }, catColor(c.code))
        }.filter { it.second > 0 }.sortedByDescending { it.second }
        val donutRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        donutRow.addView(DonutView(catCounts.map { it.third to it.second.toFloat() }, strokeDp = 10).apply {
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(64))
                .apply { setMargins(0, 0, dp(10), 0) }
        })
        val legend = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        catCounts.take(4).forEach { (c, count, _) ->
            val pct = if (tasks.isEmpty()) 0.0 else count * 100.0 / tasks.size
            legend.addView(TextView(this).apply {
                text = "${c.code} ${c.name.lowercase()} — " +
                    String.format(Locale("id", "ID"), "%.1f%%", pct)
                setLineSpacing(0f, 1.9f)
                TerminalTheme.styleText(
                    this, android.graphics.Color.parseColor("#C9F7C9"), 11.2f, true
                )
            })
        }
        donutRow.addView(legend)
        w2.addView(donutRow)
        grid.addView(gridRow(w1, w2))
        // Widget 3 & 4: mini kalender bulan ini (terang & dark)
        fun miniCalWidget(dark: Boolean): LinearLayout {
            val w = widgetBox(dark)
            val cal = Calendar.getInstance()
            val monthName = SimpleDateFormat("MMMM yyyy", Locale("id", "ID")).format(cal.time)
            widgetHead(w, monthName, cal.get(Calendar.DAY_OF_MONTH).toString())
            val first = Calendar.getInstance().apply {
                set(Calendar.DAY_OF_MONTH, 1)
            }
            // Mockup mulai Senin (M S S R K J S)
            val lead = (first.get(Calendar.DAY_OF_WEEK) + 5) % 7
            val daysInMonth = first.getActualMaximum(Calendar.DAY_OF_MONTH)
            val today = cal.get(Calendar.DAY_OF_MONTH)
            val cells = mutableListOf<String>()
            cells += listOf("M", "S", "S", "R", "K", "J", "S")
            repeat(lead) { cells += "·" }
            for (d in 1..daysInMonth) cells += d.toString()
            while (cells.size % 7 != 0) cells += ""
            cells.chunked(7).forEach { week ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                week.forEachIndexed { i, cell ->
                    val isToday = cell == today.toString()
                    row.addView(TextView(this).apply {
                        text = cell
                        gravity = Gravity.CENTER
                        setPadding(0, dp(2), 0, dp(2))
                        layoutParams = LinearLayout.LayoutParams(
                            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                        ).apply { if (i > 0) setMargins(dp(2), 0, 0, dp(2)) else setMargins(0, 0, 0, dp(2)) }
                        val fgColor = when {
                            isToday -> palette.onAccent
                            dark -> android.graphics.Color.parseColor("#C9F7C9")
                            else -> palette.fg
                        }
                        TerminalTheme.styleText(this, fgColor, 9f, isToday)
                        TerminalTheme.applySharpBorder(
                            this,
                            when {
                                isToday -> palette.accent
                                dark -> android.graphics.Color.parseColor("#111A11")
                                else -> palette.surfaceAlt
                            },
                            if (isToday) palette.accent else palette.border, dp(1)
                        )
                    })
                }
                w.addView(row)
            }
            return w
        }
        grid.addView(gridRow(miniCalWidget(false), miniCalWidget(true)))
        widgetBody.addView(grid)
        box.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(64))
        })

        frame.addView(scrollPage(box))
        frame.addView(addFabButton())
        return frame
    }

    private var previewPlayer: MediaPlayer? = null

    /** Preview nada: sintesis ToneGenerator (tanpa file), bawaan/impor via MediaPlayer. */
    private fun previewSound(id: String, customUri: String? = null) {
        runCatching { previewPlayer?.stop(); previewPlayer?.release() }
        previewPlayer = null
        fun playUri(uri: Uri?) {
            if (uri == null) { toastInfo("nada tidak ditemukan"); return }
            runCatching {
                previewPlayer = MediaPlayer().apply {
                    setDataSource(this@MainActivity, uri)
                    setOnCompletionListener { it.release(); if (previewPlayer === it) previewPlayer = null }
                    prepare(); start()
                }
            }.onFailure { toastInfo("nada tidak bisa diputar") }
        }
        when (id) {
            "none" -> toastInfo("nada: tidak ada")
            "bawaan" -> playUri(
                RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            )
            "custom" -> playUri(
                (customUri ?: settingsPrefs().getString("sound_custom_uri", null))
                    ?.let { Uri.parse(it) }
            )
            else -> {
                val (tone, durMs) = when (id) {
                    "pop" -> ToneGenerator.TONE_PROP_BEEP to 400
                    "acclivity" -> ToneGenerator.TONE_PROP_ACK to 500
                    "alarm" -> ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD to 1200
                    "beep" -> ToneGenerator.TONE_PROP_BEEP2 to 900
                    else -> ToneGenerator.TONE_PROP_PROMPT to 600
                }
                runCatching {
                    val gen = ToneGenerator(AudioManager.STREAM_ALARM, 80)
                    gen.startTone(tone, durMs)
                    android.os.Handler(mainLooper).postDelayed({ gen.release() }, durMs + 200L)
                }.onFailure { toastInfo("nada tidak bisa diputar") }
            }
        }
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
        AlarmScheduler.scheduleTest(this)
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
        val existing = code?.let { c -> repo.getCategories().firstOrNull { it.code == c } }
        var mode = if (existing?.colorMode.equals(Category.COLOR_MANUAL, true))
            Category.COLOR_MANUAL else Category.COLOR_AUTO
        var selectedHex = Category.normalizeHex(existing?.colorHex)
            .ifEmpty { repo.nextAutoCategoryColor(code) }
        val usedBy = repo.getCategories()
            .filter { it.code != code }
            .groupBy({ Category.normalizeHex(it.colorHex) }, { it.code })

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(4))
        }
        fun field(hintText: String, value: String, enabled: Boolean = true) = EditText(this).apply {
            hint = hintText
            setText(value)
            isEnabled = enabled
            setSingleLine(true)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(4), 0, dp(4)) }
            setHintTextColor(palette.fgMuted)
            TerminalTheme.styleText(this, palette.fg, 13f, false)
            TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
        }
        fun label(text: String, color: Int = palette.fgMuted, size: Float = 11f) = TextView(this).apply {
            this.text = text
            setPadding(0, dp(8), 0, dp(2))
            TerminalTheme.styleText(this, color, size, true)
        }

        val etCode = field("Kode singkat (mis. FAM)", code ?: "", code == null)
        val etName = field("Nama kategori", name)
        box.addView(etCode)
        box.addView(etName)

        // Preview satu warna: dot + kode/nama + hex/mode.
        val previewDot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(17), dp(17))
                .apply { setMargins(0, 0, dp(8), 0) }
        }
        val previewText = TextView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            TerminalTheme.styleText(this, palette.fg, 12f, true)
        }
        box.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), dp(8), dp(9), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(6), 0, dp(2)) }
            TerminalTheme.applySharpBorder(this, palette.surface, palette.border, dp(1))
            addView(previewDot)
            addView(previewText)
        })

        box.addView(label("\$ edit kategori ${code ?: "baru"} --warna", palette.accent, 12f))

        // Pilihan mode persis mockup: [AUTO] / [MANUAL].
        lateinit var autoBtn: TextView
        lateinit var manualBtn: TextView
        fun modeBtn(title: String, desc: String, onClick: () -> Unit) = TextView(this).apply {
            text = "$title\n$desc"
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { onClick() }
        }
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(4), 0, dp(4)) }
        }

        val autoBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val autoText = TextView(this).apply {
            setLineSpacing(0f, 1.35f)
            TerminalTheme.styleText(this, palette.fgMuted, 11.5f, false)
        }
        autoBox.addView(autoText)

        val manualBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        manualBox.addView(label("\$ pilih warna:"))
        val swatchBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        manualBox.addView(swatchBox)

        val hexPreview = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(38))
                .apply { setMargins(0, dp(4), dp(8), dp(4)) }
        }
        val etHex = field("#RRGGBB", selectedHex).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(0, dp(4), dp(8), dp(4)) }
        }
        manualBox.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(hexPreview)
            addView(etHex)
            addView(TextView(this@MainActivity).apply {
                text = "bebas,\nmis. #00D4FF"
                TerminalTheme.styleText(this, palette.fgMuted, 11f, false)
            })
        })

        // Color picker bebas versi native: slider R/G/B.
        val rgbBars = mutableListOf<SeekBar>()
        val rgbValues = mutableListOf<TextView>()
        listOf("R", "G", "B").forEach { ch ->
            val bar = SeekBar(this).apply {
                max = 255
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                progressTintList = ColorStateList.valueOf(palette.accent)
                thumbTintList = ColorStateList.valueOf(palette.accent)
            }
            val value = TextView(this).apply {
                minWidth = dp(34)
                gravity = Gravity.END
                TerminalTheme.styleText(this, palette.fgMuted, 11f, false)
            }
            rgbBars.add(bar)
            rgbValues.add(value)
            manualBox.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = ch
                    minWidth = dp(18)
                    TerminalTheme.styleText(this, palette.amber, 11f, true)
                })
                addView(bar)
                addView(value)
            })
        }

        val warn = TextView(this).apply {
            setPadding(0, dp(6), 0, dp(2))
            setLineSpacing(0f, 1.35f)
            TerminalTheme.styleText(this, palette.amber, 11.5f, false)
        }

        var syncing = false
        fun refresh(updateHexField: Boolean = true) {
            val color = android.graphics.Color.parseColor(selectedHex)
            previewDot.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.RECTANGLE
                cornerRadius = dp(4).toFloat()
                setColor(color)
                setStroke(dp(1), palette.border)
            }
            hexPreview.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(4).toFloat()
                setColor(color)
                setStroke(dp(1), palette.border)
            }
            val shownCode = etCode.text.toString().trim().uppercase().ifBlank { "???" }
            val shownName = etName.text.toString().trim().ifBlank { "kategori" }
            previewText.text = "$shownCode  $shownName   $selectedHex · ${mode.lowercase()}"
            autoText.text = "\$ auto: warna bebas pilihan = $selectedHex. " +
                "App tidak akan kasih warna yang sama dengan kategori lain, " +
                "dan warna ini disimpan jadi tidak berubah sendiri."
            val dup = usedBy[selectedHex]?.joinToString(", ")
            warn.text = when {
                mode == Category.COLOR_MANUAL && dup != null ->
                    "! warna ini sudah dipakai $dup — tetap boleh, tapi dotnya jadi susah dibedain."
                else -> ""
            }
            autoBox.visibility = if (mode == Category.COLOR_AUTO) View.VISIBLE else View.GONE
            manualBox.visibility = if (mode == Category.COLOR_MANUAL) View.VISIBLE else View.GONE
            listOf(autoBtn to (mode == Category.COLOR_AUTO),
                manualBtn to (mode == Category.COLOR_MANUAL)).forEach { (btn, on) ->
                TerminalTheme.styleText(btn, if (on) palette.onAccent else palette.fg, 11.5f, on)
                TerminalTheme.applySharpBorder(
                    btn,
                    if (on) palette.accent else palette.surface,
                    if (on) palette.accent else palette.border, dp(1)
                )
            }
            // Swatch palet terminal: yang dipakai kategori lain redup + label kode.
            swatchBox.removeAllViews()
            Category.MANUAL_PALETTE.chunked(5).forEach { chunk ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, dp(3), 0, dp(3)) }
                }
                chunk.forEachIndexed { i, hex ->
                    val owner = usedBy[hex]?.firstOrNull()
                    row.addView(TextView(this).apply {
                        text = owner ?: ""
                        gravity = Gravity.BOTTOM or Gravity.END
                        setPadding(dp(3), dp(2), dp(3), dp(2))
                        alpha = if (owner != null && hex != selectedHex) 0.38f else 1f
                        layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
                            .apply { if (i > 0) setMargins(dp(6), 0, 0, 0) }
                        TerminalTheme.styleText(this, android.graphics.Color.BLACK, 9f, true)
                        background = android.graphics.drawable.GradientDrawable().apply {
                            cornerRadius = dp(4).toFloat()
                            setColor(android.graphics.Color.parseColor(hex))
                            if (hex == selectedHex) setStroke(dp(2), android.graphics.Color.WHITE)
                        }
                        contentDescription = "Warna $hex" + (owner?.let { ", dipakai $it" } ?: "")
                        setOnClickListener {
                            selectedHex = hex
                            refresh()
                        }
                    })
                }
                swatchBox.addView(row)
            }
            syncing = true
            if (updateHexField && etHex.text.toString() != selectedHex) {
                etHex.setText(selectedHex)
                etHex.setSelection(etHex.text.length)
            }
            val rgb = listOf(
                android.graphics.Color.red(color),
                android.graphics.Color.green(color),
                android.graphics.Color.blue(color)
            )
            rgbBars.forEachIndexed { i, bar -> bar.progress = rgb[i] }
            rgbValues.forEachIndexed { i, tv -> tv.text = rgb[i].toString() }
            syncing = false
        }

        autoBtn = modeBtn("[AUTO]", "warna bebas pertama, nggak akan sama") {
            mode = Category.COLOR_AUTO
            if (usedBy.containsKey(selectedHex)) selectedHex = repo.nextAutoCategoryColor(code)
            refresh()
        }
        manualBtn = modeBtn("[MANUAL]", "pilih sendiri, pilihanmu menang") {
            mode = Category.COLOR_MANUAL
            refresh()
        }
        (autoBtn.layoutParams as LinearLayout.LayoutParams).setMargins(0, 0, dp(4), 0)
        (manualBtn.layoutParams as LinearLayout.LayoutParams).setMargins(dp(4), 0, 0, 0)
        modeRow.addView(autoBtn)
        modeRow.addView(manualBtn)
        box.addView(modeRow)
        box.addView(autoBox)
        autoBox.addView(TextView(this).apply {
            text = "acak warna bebas lain"
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(7), dp(10), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(6), 0, dp(2)) }
            TerminalTheme.styleText(this, palette.fg, 11.5f, true)
            TerminalTheme.applySharpBorder(this, palette.surfaceAlt, palette.border, dp(1))
            setOnClickListener {
                mode = Category.COLOR_AUTO
                val free = repo.freeCategoryColors(code).filter { it != selectedHex }
                selectedHex = if (free.isNotEmpty()) free.random() else {
                    var hex: String
                    do {
                        val c = android.graphics.Color.HSVToColor(
                            floatArrayOf((0..359).random().toFloat(), 0.72f, 1f)
                        )
                        hex = String.format(Locale.US, "#%06X", c and 0xFFFFFF)
                    } while (hex == selectedHex || usedBy.containsKey(hex))
                    hex
                }
                refresh()
            }
        })
        box.addView(manualBox)
        box.addView(warn)

        etHex.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (syncing) return
                val hex = Category.normalizeHex(s?.toString())
                if (hex.isNotEmpty()) {
                    selectedHex = hex
                    refresh(updateHexField = false)
                } else {
                    warn.text = "! hex harus format #RRGGBB"
                }
            }
        })
        rgbBars.forEach { bar ->
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (syncing || !fromUser) return
                    selectedHex = String.format(
                        Locale.US, "#%02X%02X%02X",
                        rgbBars[0].progress, rgbBars[1].progress, rgbBars[2].progress
                    )
                    refresh()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        listOf(etCode, etName).forEach { et ->
            et.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { if (!syncing) refresh() }
            })
        }
        refresh()

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (code == null) "Kategori baru" else "Edit $code")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Simpan", null)
            .setNegativeButton("Batal", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val newCode = etCode.text.toString().trim().uppercase().take(4)
                val newName = etName.text.toString().trim()
                val hex = Category.normalizeHex(
                    if (mode == Category.COLOR_MANUAL) etHex.text.toString() else selectedHex
                )
                when {
                    newCode.isEmpty() || newName.isEmpty() ->
                        warn.text = "! kode dan nama kategori wajib diisi"
                    hex.isEmpty() ->
                        warn.text = "! hex harus format #RRGGBB"
                    code == null && repo.getCategories().any { it.code == newCode } ->
                        warn.text = "! kode $newCode sudah dipakai kategori lain"
                    else -> {
                        val cats = repo.getCategories().toMutableList()
                        val idx = cats.indexOfFirst { it.code == (code ?: newCode) }
                        val saved = Category(newCode, newName, hex, mode)
                        if (idx >= 0) cats[idx] = saved else cats.add(saved)
                        repo.saveCategories(cats)
                        repo.triggerBackup("edit", "Kategori $newCode")
                        dialog.dismiss()
                        renderAll()
                    }
                }
            }
        }
        dialog.show()
    }

    private fun toastInfo(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    companion object {
        private const val REQ_NOTIF = 7001
        private const val REQ_IMPORT_SOUND = 7002
        private const val REQ_RESTORE_BACKUP = 7003
        fun startOfDay(ms: Long): Long = Calendar.getInstance().apply {
            timeInMillis = ms
            set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
}
