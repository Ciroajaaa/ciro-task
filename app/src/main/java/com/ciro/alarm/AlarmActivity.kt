package com.ciro.alarm

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ciro.alarm.data.RepeatUnit
import com.ciro.alarm.data.TaskItem
import com.ciro.alarm.data.completeOccurrence
import com.ciro.alarm.data.TaskRepository
import com.ciro.alarm.data.TerminalThemeMode
import com.ciro.alarm.ui.TerminalTheme
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Layar alarm penuh gaya terminal, persis mockup "$ alarm --bunyi". */
class AlarmActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
            km.requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            )
        }

        val repo = TaskRepository(this)
        // Layar alarm mengikuti tema app yang dipilih (sengaja, jangan dipaksa gelap).
        val themeMode = repo.getThemeMode()
        val palette = TerminalTheme.palette(themeMode)
        TerminalTheme.applySystemBars(window, palette)
        // Task yang ditampilkan = task pemicu alarm ini (id dibawa
        // scheduler -> receiver -> service), BUKAN tebakan terdekat.
        val triggerId = intent.getStringExtra(AlarmScheduler.EXTRA_TASK_ID)
            ?: getSharedPreferences("ciro_alarm", Context.MODE_PRIVATE)
                .getString(AlarmScheduler.PREF_NEXT_TASK_ID, null)
        val isTest = intent.getBooleanExtra(AlarmScheduler.EXTRA_TEST, false) ||
            triggerId == AlarmScheduler.TEST_TASK_ID
        val task = if (isTest) null
            else triggerId?.let { id -> repo.getTasks().firstOrNull { it.id == id } }
        fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

        fun dashedBox(fill: Int, stroke: Int): GradientDrawable =
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 4f
                setColor(fill)
                setStroke(dp(1), stroke, dp(5).toFloat(), dp(4).toFloat())
            }

        fun span(text: String, vararg parts: Pair<IntRange, Int>): CharSequence =
            SpannableString(text).apply {
                parts.forEach { (range, color) ->
                    setSpan(ForegroundColorSpan(color), range.first, range.last + 1,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }

        val statusBarH = resources.getIdentifier("status_bar_height", "dimen", "android")
            .takeIf { it > 0 }?.let { resources.getDimensionPixelSize(it) } ?: dp(24)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // Atas diberi ruang status bar + heads-up notifikasi alarm
            // (~84dp) biar top bar & jam tidak ketutup floating notif.
            setPadding(dp(14), statusBarH + dp(96), dp(14), dp(14))
            setBackgroundColor(palette.bg)
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(palette.bg)
            addView(root)
        })

        fun tv(text: CharSequence, size: Float, color: Int, bold: Boolean = false,
               center: Boolean = false, topPad: Int = 2, bottomPad: Int = 2) =
            TextView(this).apply {
                this.text = text
                if (center) gravity = Gravity.CENTER
                setPadding(0, dp(topPad), 0, dp(bottomPad))
                TerminalTheme.styleText(this, color, size, bold)
            }

        // Bar atas berbingkai: $ alarm --bunyi ........ pid 1218 · SIGALRM
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(7), dp(10), dp(7))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        TerminalTheme.applySharpBorder(topBar, palette.surface, palette.border, dp(1))
        topBar.addView(tv(TerminalTheme.amberDollar("\$ alarm --bunyi", palette),
            12f, palette.accent, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        topBar.addView(tv("pid 1218 · SIGALRM", 11f, palette.fgMuted))
        root.addView(topBar)

        // Ikon kotak oranye kecil kedip-kedip, kayak mockup.
        fun blinkingDot(sizeDp: Int): View = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
            setBackgroundColor(palette.amber)
            ObjectAnimator.ofFloat(this, "alpha", 1f, 0.1f).apply {
                duration = 500
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                start()
            }
        }

        val clockRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        clockRow.addView(tv(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()),
            62f, palette.accent, true, center = true, topPad = 14, bottomPad = 0))
        clockRow.addView(blinkingDot(12).apply {
            (layoutParams as LinearLayout.LayoutParams).apply {
                leftMargin = dp(8)
                topMargin = dp(34)
            }
        })
        root.addView(clockRow)
        val dateText = "> " + SimpleDateFormat("EEEE, dd MMMM yyyy", Locale("id", "ID")).format(Date())
        root.addView(tv(span(dateText, 0..0 to palette.amber),
            12f, palette.fg, true, center = true, topPad = 4, bottomPad = 4))

        if (task?.constantReminder == true) {
            val badge = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(6), dp(12), dp(6))
                background = dashedBox(Color.TRANSPARENT, palette.amber)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    setMargins(0, dp(8), 0, dp(4))
                }
            }
            badge.addView(blinkingDot(9).apply {
                (layoutParams as LinearLayout.LayoutParams).rightMargin = dp(8)
            })
            badge.addView(tv("PENGINGAT KONSTAN  ·  BUNYI TERUS", 11f, palette.amber, true,
                center = true, topPad = 0, bottomPad = 0))
            root.addView(badge)
        }

        if (task != null) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(12), 0, dp(14)) }
            }
            TerminalTheme.applySharpBorder(card, palette.surface, palette.border, dp(1))

            // Baris meta: [EDU] belajar · 21 Des 11:48 ........ !>>
            val metaRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val chip = tv(task.categoryCode, 10.5f, palette.accent, true,
                center = true, topPad = 3, bottomPad = 3).apply {
                setPadding(dp(8), dp(3), dp(8), dp(3))
            }
            TerminalTheme.applySharpBorder(chip, palette.accentSoft, palette.border, dp(1))
            metaRow.addView(chip)
            val catName = repo.getCategories().firstOrNull { it.code == task.categoryCode }
                ?.name?.lowercase() ?: task.categoryCode.lowercase()
            val dateStr = if (task.dateMillis > 0)
                SimpleDateFormat("dd MMM", Locale("id", "ID")).format(Date(task.dateMillis))
            else "tanpa tanggal"
            val timeStr = if (task.dateMillis > 0 && task.timeHour >= 0)
                String.format(Locale.getDefault(), " %02d:%02d", task.timeHour, task.timeMinute) else ""
            metaRow.addView(tv("  $catName · $dateStr$timeStr", 11f, palette.fgMuted).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            val prio = when (task.priority) { 3 -> "!>>"; 2 -> ">>"; 1 -> ">"; else -> "" }
            if (prio.isNotEmpty())
                metaRow.addView(tv(prio, 11f,
                    if (task.priority >= 3) palette.danger else palette.amber, true))
            card.addView(metaRow)

            card.addView(tv(task.title, 19f, palette.fg, true, topPad = 8, bottomPad = 4))

            if (task.notes.isNotBlank()) {
                val note = "// ${task.notes}"
                card.addView(tv(span(note, 0..1 to palette.amber),
                    11.5f, palette.fgMuted, topPad = 3, bottomPad = 3))
            }

            task.subtasks.forEach { st ->
                val line = "└─ ${if (st.isDone) "[x]" else "[ ]"} ${st.title}"
                val sub = tv(
                    if (st.isDone) span(line, 0..1 to palette.amber) else line,
                    11.5f, if (st.isDone) palette.fgMuted else palette.amber,
                    topPad = 2, bottomPad = 2
                )
                if (st.isDone) sub.paintFlags = sub.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
                card.addView(sub)
            }

            val repeat = if (task.repeatUnit != RepeatUnit.NONE) "↻ ${repeatLabel(task)}" else ""
            val reminder = when {
                task.reminderMinutes == 0 -> "tepat waktu"
                task.reminderMinutes > 0 -> "${task.reminderMinutes}m sebelum"
                task.constantReminder -> "konstan"
                else -> ""
            }
            if (repeat.isNotEmpty() || reminder.isNotEmpty()) {
                card.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(1)
                    ).apply { setMargins(0, dp(8), 0, dp(8)) }
                    background = dashedBox(Color.TRANSPARENT, palette.border)
                })
                val line = listOf(repeat, reminder).filter { it.isNotEmpty() }
                    .joinToString("   ")
                val reminderStart = if (reminder.isNotEmpty()) line.indexOf(reminder) else -1
                card.addView(tv(
                    if (reminderStart >= 0)
                        span(line, reminderStart until line.length to palette.amber)
                    else line,
                    11.5f, palette.accent, true, topPad = 2, bottomPad = 2
                ))
            }
            root.addView(card)
        } else {
            // Test alarm / task pemicu sudah terhapus: jangan tampilkan task lain.
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(12), 0, dp(14)) }
            }
            TerminalTheme.applySharpBorder(card, palette.surface, palette.border, dp(1))
            card.addView(tv(if (isTest) "TEST" else "ALARM", 10.5f, palette.amber, true))
            card.addView(tv(if (isTest) "Test Alarm" else "Alarm",
                19f, palette.fg, true, topPad = 8, bottomPad = 4))
            card.addView(tv(
                if (isTest) "// ini alarm tes, bukan task beneran"
                else "// task pemicu alarm ini sudah tidak ada",
                11.5f, palette.fgMuted, topPad = 3, bottomPad = 3))
            root.addView(card)
        }

        fun stopAlarm() {
            startService(Intent(this, AlarmService::class.java).apply { action = "STOP_ALARM" })
        }

        root.addView(tv("--TUNDA (SNOOZE)", 11f, palette.fgMuted, topPad = 2, bottomPad = 6))

        val snoozeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("+5m" to 5, "+10m" to 10, "+30m" to 30, "+1 jam" to 60).forEachIndexed { i, (lbl, mins) ->
            val b = tv(lbl, 12f, palette.accent, true, center = true, topPad = 9, bottomPad = 9).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply {
                        if (i > 0) leftMargin = dp(6)
                    }
                setOnClickListener {
                    if (task != null) AlarmScheduler.snooze(this@AlarmActivity, task, mins)
                    else if (isTest)
                        AlarmScheduler.scheduleTest(this@AlarmActivity, mins * 60_000L)
                    stopAlarm(); finish()
                }
            }
            TerminalTheme.applySharpBorder(b, palette.surface, palette.border, dp(1))
            snoozeRow.addView(b)
        }
        root.addView(snoozeRow)

        val btnDone = tv("[x] SELESAI", 14f, palette.onAccent, true,
            center = true, topPad = 12, bottomPad = 12).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(12), 0, dp(8)) }
            setOnClickListener {
                if (task != null) {
                    // Berulang: maju ke kejadian berikutnya, alarm
                    // dihitung ulang untuk kejadian itu (bukan cancel).
                    val result = task.completeOccurrence(System.currentTimeMillis())
                    result.next?.let { repo.upsertTask(it) }
                    repo.upsertTask(result.completed)
                    AlarmScheduler.schedule(
                        this@AlarmActivity, result.next ?: result.completed
                    )
                } else if (isTest) {
                    // Test menimpa next_alarm: pasang lagi alarm task asli.
                    AlarmScheduler.rescheduleNearest(this@AlarmActivity)
                }
                stopAlarm(); finish()
            }
        }
        TerminalTheme.applySharpBorder(btnDone, palette.accent, palette.accent)
        root.addView(btnDone)

        // Pilihan kedua di popup, sama seperti di notifikasi:
        // SELESAI di atas, OKE di sini.
        val btnStop = tv("[ ] OKE", 14f, palette.amber, true,
            center = true, topPad = 11, bottomPad = 11).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            background = dashedBox(
                Color.parseColor(
                    if (themeMode == TerminalThemeMode.LIGHT) "#FFF3D6" else "#2A1E05"
                ), palette.amber)
            setOnClickListener {
                // OKE: kalau ini pengingat sebelum, bunyi lagi tepat
                // di jam task; tepat waktu cukup 1x. Sama persis
                // dengan tombol Oke di notifikasi.
                if (task != null) AlarmScheduler.acknowledgeOke(this@AlarmActivity, task)
                else if (isTest) AlarmScheduler.rescheduleNearest(this@AlarmActivity)
                stopAlarm(); finish()
            }
        }
        root.addView(btnStop)

        root.addView(tv("SELESAI = tandai task tuntas · OKE = diamkan bunyi aja,\nkalau pengingat sebelum, bunyi lagi tepat waktu",
            10.5f, palette.fgMuted, center = true, topPad = 12, bottomPad = 4))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate()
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
        Calendar.MONDAY -> "Sen"; Calendar.TUESDAY -> "Sel"
        Calendar.WEDNESDAY -> "Rab"; Calendar.THURSDAY -> "Kam"
        Calendar.FRIDAY -> "Jum"; Calendar.SATURDAY -> "Sab"
        else -> "Min"
    }
}
