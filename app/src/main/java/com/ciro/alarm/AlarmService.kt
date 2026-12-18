package com.ciro.alarm

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.ciro.alarm.data.TaskItem
import com.ciro.alarm.data.TaskRepository
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class AlarmService : Service() {
    private var mediaPlayer: MediaPlayer? = null
    private var screenWakeLock: PowerManager.WakeLock? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP_ALARM") {
            stopSelf()
            return START_NOT_STICKY
        }

        createChannel()
        val taskId = intent?.getStringExtra(AlarmScheduler.EXTRA_TASK_ID)
            ?: getSharedPreferences("ciro_alarm", Context.MODE_PRIVATE)
                .getString(AlarmScheduler.PREF_NEXT_TASK_ID, null)
        val isTest = intent?.getBooleanExtra(AlarmScheduler.EXTRA_TEST, false) == true ||
            taskId == AlarmScheduler.TEST_TASK_ID
        val fullScreenIntent = Intent(this, AlarmActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            if (taskId != null) putExtra(AlarmScheduler.EXTRA_TASK_ID, taskId)
            if (isTest) putExtra(AlarmScheduler.EXTRA_TEST, true)
        }
        val fullScreenPi = PendingIntent.getActivity(
            this, 2001, fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val repo = TaskRepository(this)
        val task = if (isTest) null
            else repo.getTasks().firstOrNull { it.id == taskId }
        val settings = getSharedPreferences("ciro_task_settings", Context.MODE_PRIVATE)
        val showDetail = (settings.getString("notif_detail", "show") ?: "show") == "show"
        val sticky = settings.getBoolean("notif_sticky", true)
        val btn1 = settings.getString("notif_btn1", "Selesai") ?: "Selesai"
        val btn2 = settings.getString("notif_btn2", "Tunda") ?: "Tunda"

        val title = when {
            isTest -> "Test Alarm"
            task != null -> task.title
            else -> "Alarm"
        }
        val text = when {
            isTest -> "// ini alarm tes, bukan task beneran"
            task != null -> detailText(repo, task)
            else -> "// task pemicu alarm ini sudah tidak ada"
        }

        val builder = NotificationCompat.Builder(this, "ciro_alarm_channel")
            .setSmallIcon(R.drawable.ic_stat_alarm)
            .setColor(0xFFFFB000.toInt())
            .setContentTitle(title)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(fullScreenPi)
            .setFullScreenIntent(fullScreenPi, true)
            .setOngoing(sticky)
            .setAutoCancel(false)
        if (showDetail) {
            builder.setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
        }
        // Tombol 1 / tombol 2 dari pengaturan Profil > NOTIF.
        // Label sama di dua slot cukup tampil sekali.
        listOf(btn1, btn2).distinct().forEachIndexed { i, label ->
            builder.addAction(0, label, actionPi(label, i, taskId, isTest))
        }
        val notification = builder.build()

        startForeground(1, notification)
        wakeUpScreen()
        startAlarmSound()
        startActivity(fullScreenIntent)

        return START_STICKY
    }

    /** PendingIntent aksi notif ke NotifActionReceiver. */
    private fun actionPi(
        label: String, slot: Int, taskId: String?, isTest: Boolean
    ): PendingIntent {
        val intent = Intent(this, NotifActionReceiver::class.java).apply {
            action = NotifActionReceiver.actionFor(label)
            // data unik per slot+label: PendingIntent tidak tertukar
            // walau extras-nya beda.
            data = Uri.parse("ciro://notif/$slot/$label")
            if (taskId != null) putExtra(AlarmScheduler.EXTRA_TASK_ID, taskId)
            if (isTest) putExtra(AlarmScheduler.EXTRA_TEST, true)
        }
        return PendingIntent.getBroadcast(
            this, 2101 + slot, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /** "FAM keluarga · Hari ini 12:30 · pengingat tepat waktu" (mockup). */
    private fun detailText(repo: TaskRepository, task: TaskItem): String {
        val catName = repo.getCategories().firstOrNull { it.code == task.categoryCode }
            ?.name?.lowercase() ?: task.categoryCode.lowercase()
        val dayLabel = relativeDay(task.dateMillis)
        val timeStr = if (task.timeHour >= 0)
            String.format(Locale.getDefault(), " %02d:%02d", task.timeHour, task.timeMinute)
        else ""
        val reminder = when {
            task.reminderMinutes == 0 -> "pengingat tepat waktu"
            task.reminderMinutes > 0 -> "pengingat ${task.reminderMinutes}m sebelum"
            task.constantReminder -> "pengingat konstan"
            else -> ""
        }
        return listOf(
            "${task.categoryCode} $catName",
            "$dayLabel$timeStr",
            reminder
        ).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    private fun relativeDay(millis: Long): String {
        fun startOfDay(ms: Long): Long = Calendar.getInstance().apply {
            timeInMillis = ms
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val diffDays = (startOfDay(millis) - startOfDay(System.currentTimeMillis())) /
            86_400_000L
        return when (diffDays) {
            0L -> "Hari ini"
            1L -> "Besok"
            -1L -> "Kemarin"
            else -> SimpleDateFormat("dd MMM", Locale("id", "ID")).format(Date(millis))
        }
    }

    @Suppress("DEPRECATION")
    private fun wakeUpScreen() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        screenWakeLock = pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "ciro:screen_wake"
        ).apply { acquire(30_000L) }
    }

    private fun startAlarmSound() {
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        mediaPlayer = MediaPlayer().apply {
            setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            setDataSource(this@AlarmService, uri)
            isLooping = true
            prepare()
            start()
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                "ciro_alarm_channel",
                "CiroAlarm",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                setBypassDnd(true)
                lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(ch)
        }
    }

    override fun onDestroy() {
        mediaPlayer?.stop()
        mediaPlayer?.release()
        mediaPlayer = null
        if (screenWakeLock?.isHeld == true) screenWakeLock?.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
