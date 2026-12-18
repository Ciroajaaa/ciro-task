package com.ciro.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.ciro.alarm.data.TaskItem
import com.ciro.alarm.data.TaskRepository
import java.util.Calendar

/**
 * Penjadwal alarm task. Versi awal (sebelum desain mockup) alarmnya nyala
 * karena simpan task langsung setAlarmClock; form baru tidak pernah
 * menjadwalkan apa pun. Objek ini mengembalikan perilaku itu.
 */
object AlarmScheduler {
    const val EXTRA_TASK_ID = "task_id"
    const val EXTRA_TASK_TITLE = "task_title"

    /** Waktu jatuh tempo task: tanggal dateMillis + jam timeHour:timeMinute. */
    fun dueMillis(task: TaskItem): Long {
        val cal = Calendar.getInstance().apply { timeInMillis = task.dateMillis }
        if (task.timeHour >= 0) {
            cal.set(Calendar.HOUR_OF_DAY, task.timeHour)
            cal.set(Calendar.MINUTE, task.timeMinute.coerceAtLeast(0))
        }
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /** Trigger alarm, atau null kalau task tidak perlu alarm. */
    fun triggerMillis(task: TaskItem, now: Long = System.currentTimeMillis()): Long? {
        if (task.isDone || task.wontDo) return null
        if (!task.reminderEnabled && !task.constantReminder) return null
        val due = dueMillis(task)
        if (due <= now) return null // sudah lewat, jangan bunyi telat
        val beforeMin = if (task.reminderMinutes >= 0) task.reminderMinutes else 0
        val trigger = due - beforeMin * 60_000L
        // Pengingat "X menit sebelum" sudah lewat tapi jatuh tempo belum:
        // bunyikan sebentar lagi sebagai catch-up, bukan dilewati diam-diam.
        return if (trigger <= now) now + 10_000L else trigger
    }

    private fun pendingIntent(context: Context, task: TaskItem): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = "com.ciro.alarm.TASK_ALARM"
            putExtra(EXTRA_TASK_ID, task.id)
            putExtra(EXTRA_TASK_TITLE, task.title)
        }
        return PendingIntent.getBroadcast(
            context, task.id.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** Jadwalkan (atau batalkan kalau tidak memenuhi syarat) alarm satu task. */
    fun schedule(context: Context, task: TaskItem) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val trigger = triggerMillis(task)
        if (trigger == null) {
            am.cancel(pendingIntent(context, task))
            return
        }
        val pi = pendingIntent(context, task)
        val showPi = PendingIntent.getActivity(
            context, 1002, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        if (canExact) {
            // setAlarmClock: exact + tembus Doze, sama seperti versi awal.
            am.setAlarmClock(AlarmManager.AlarmClockInfo(trigger, showPi), pi)
        } else {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi)
        }
    }

    fun cancel(context: Context, task: TaskItem) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        am.cancel(pendingIntent(context, task))
    }

    /** Snooze: bunyikan lagi N menit dari sekarang untuk task yang sama. */
    fun snooze(context: Context, task: TaskItem, minutes: Int) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val trigger = System.currentTimeMillis() + minutes * 60_000L
        val pi = pendingIntent(context, task)
        val showPi = PendingIntent.getActivity(
            context, 1002, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
        if (canExact) am.setAlarmClock(AlarmManager.AlarmClockInfo(trigger, showPi), pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi)
    }

    /** Jadwalkan ulang semua task aktif (boot / app dibuka). */
    fun rescheduleAll(context: Context) {
        TaskRepository(context).getTasks().forEach { schedule(context, it) }
    }
}
