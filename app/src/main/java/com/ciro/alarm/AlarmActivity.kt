package com.ciro.alarm

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ciro.alarm.data.TaskRepository
import com.ciro.alarm.ui.TerminalTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Layar alarm penuh gaya terminal (pengganti ungu generik "CIRO ALARM AKTIF!"). */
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
        val palette = TerminalTheme.palette(repo.getThemeMode())
        TerminalTheme.applySystemBars(window, palette)
        // Mesin asli tidak membawa extras: tampilkan task pengingat
        // aktif yang jatuh temponya paling dekat.
        val task = repo.getTasks()
            .filter { !it.isDone && !it.wontDo && (it.reminderEnabled || it.constantReminder) }
            .minByOrNull { AlarmScheduler.dueMillis(it) }
            ?: repo.getTasks().firstOrNull { !it.isDone }
        fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(22))
            setBackgroundColor(palette.bg)
        }
        setContentView(root)

        fun tv(text: String, size: Float, color: Int, bold: Boolean = false, center: Boolean = true) =
            TextView(this).apply {
                this.text = TerminalTheme.amberDollar(text, palette)
                if (center) gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, dp(4))
                TerminalTheme.styleText(this, color, size, bold)
            }

        root.addView(tv("\$ alarm --bunyi", 12f, palette.accent, true))
        root.addView(tv(SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()), 56f, palette.accent, true))
        root.addView(tv(
            SimpleDateFormat("EEEE, dd MMM yyyy", Locale("id", "ID")).format(Date()),
            12f, palette.fgMuted
        ))

        if (task != null) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(18), 0, dp(18)) }
            }
            TerminalTheme.applySharpBorder(card, palette.surface, palette.accent)
            card.addView(tv("[${task.categoryCode}]", 11f, palette.accent, true, center = false))
            card.addView(tv(task.title, 20f, palette.fg, true, center = false))
            if (task.notes.isNotBlank())
                card.addView(tv("// ${task.notes}", 11f, palette.fgMuted, center = false))
            task.subtasks.forEach { st ->
                card.addView(tv("└─ ${if (st.isDone) "[x]" else "[ ]"} ${st.title}", 11f, palette.fg, center = false))
            }
            if (task.constantReminder)
                card.addView(tv("⏰ pengingat konstan", 11f, palette.amber, true, center = false))
            root.addView(card)
        }

        fun stopAlarm() {
            startService(Intent(this, AlarmService::class.java).apply { action = "STOP_ALARM" })
        }

        val snoozeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("+5m" to 5, "+10m" to 10, "+30m" to 30, "+1 jam" to 60).forEach { (lbl, mins) ->
            val b = Button(this).apply {
                text = lbl
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(dp(3), 0, dp(3), 0) }
                setOnClickListener {
                    if (task != null) AlarmScheduler.snooze(this@AlarmActivity, task, mins)
                    stopAlarm(); finish()
                }
            }
            TerminalTheme.styleText(b, palette.fg, 12f, true)
            TerminalTheme.applySharpBorder(b, palette.surface, palette.border)
            snoozeRow.addView(b)
        }
        root.addView(snoozeRow)

        val btnDone = Button(this).apply {
            text = "[x] SELESAI"
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(14), 0, dp(8)) }
            setOnClickListener {
                if (task != null) {
                    val doneTask = task.copy(isDone = true, completedAtMillis = System.currentTimeMillis())
                    repo.upsertTask(doneTask)
                    AlarmScheduler.cancel(this@AlarmActivity, doneTask)
                }
                stopAlarm(); finish()
            }
        }
        TerminalTheme.styleText(btnDone, palette.onAccent, 15f, true)
        TerminalTheme.applySharpBorder(btnDone, palette.accent, palette.accent)
        root.addView(btnDone)

        val btnStop = Button(this).apply {
            text = "MATIKAN ALARM"
            setOnClickListener { stopAlarm(); finish() }
        }
        TerminalTheme.styleText(btnStop, palette.danger, 13f, true)
        TerminalTheme.applySharpBorder(btnStop, palette.surface, palette.danger)
        root.addView(btnStop)
    }
}
