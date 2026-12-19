package com.ciro.alarm

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.ToneGenerator
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.ciro.alarm.data.TaskItem
import com.ciro.alarm.data.TaskRepository

class AlarmService : Service() {
    private var mediaPlayer: MediaPlayer? = null
    private var toneGenerator: ToneGenerator? = null
    private var toneHandler: Handler? = null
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
        // Jenis pemberitahuan (Profil > NOTIF): notif biasa + popup layar
        // penuh, dua-duanya default ON dan bisa dimatikan sendiri-sendiri.
        val notifNormal = settings.getBoolean("notif_normal", true)
        val notifPopup = settings.getBoolean("notif_popup", true)
        val showDetail = (settings.getString("notif_detail", "show") ?: "show") == "show"
        val sticky = settings.getBoolean("notif_sticky", true)
        // "Matikan" label lama, sekarang tampil sebagai Oke.
        fun btnLabel(key: String, def: String): String =
            (settings.getString(key, def) ?: def).let { if (it == "Matikan") "Oke" else it }
        val btn1 = btnLabel("notif_btn1", "Selesai")
        val btn2 = btnLabel("notif_btn2", "Tunda")

        val title = when {
            isTest -> "Test Alarm"
            task != null -> task.title
            else -> "Alarm"
        }
        val text = when {
            isTest -> "// ini alarm tes, bukan task beneran"
            task != null -> noteSubtaskText(task)
            else -> "// task pemicu alarm ini sudah tidak ada"
        }

        // Ketuk notif: popup ON membuka layar alarm, popup OFF cukup
        // membuka aplikasi (tidak ada layar penuh).
        val contentPi = if (notifPopup) fullScreenPi else PendingIntent.getActivity(
            this, 2002,
            Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = NotificationCompat.Builder(this, "ciro_alarm_channel")
            .setSmallIcon(R.drawable.ic_stat_alarm)
            .setColor(0xFFFFB000.toInt())
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(contentPi)
            .setAutoCancel(false)
        // Popup OFF = tanpa full-screen intent sama sekali.
        if (notifPopup) builder.setFullScreenIntent(fullScreenPi, true)
        if (notifNormal) {
            builder.setContentTitle(title)
                .setPriority(NotificationCompat.PRIORITY_MAX)
                .setOngoing(sticky)
            if (showDetail && text.isNotBlank()) {
                builder.setContentText(text)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            }
            // Tombol 1 / tombol 2 dari pengaturan Profil > NOTIF.
            // Label sama di dua slot cukup tampil sekali.
            // Pengecualian pengingat SEBELUM: pilihan SELESAI / OKE
            // wajib ada dua-duanya di notif (sama kayak popup),
            // karena OKE di situ yang menentukan bunyi lagi tepat
            // waktu. Default tombolnya Selesai/Tunda, jadi tanpa
            // ini Oke tidak muncul kecuali slot diganti manual.
            // Pilihan Profil lain (mis. Tunda) tetap ikut sebagai
            // tombol ketiga; tepat waktu tetap ikut pengaturan.
            val early = task != null && !task.isDone && !task.wontDo &&
                task.reminderMinutes > 0 && task.dateMillis > 0L &&
                AlarmScheduler.dueMillis(task) > System.currentTimeMillis()
            val labels = if (early)
                (listOf("Selesai", "Oke") + listOf(btn1, btn2)).distinct().take(3)
            else listOf(btn1, btn2).distinct()
            labels.forEachIndexed { i, label ->
                builder.addAction(0, label, actionPi(label, i, taskId, isTest))
            }
        } else {
            // Notif biasa OFF: foreground service tetap wajib punya notif,
            // jadi tampilkan yang paling minimal dan senyap, tanpa tombol.
            // Suara alarm (dan popup kalau ON) tetap jalan seperti biasa.
            builder.setContentTitle("CiroTask")
                .setContentText("// alarm bunyi")
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .setSilent(true)
                .setOngoing(true)
        }
        val notification = builder.build()

        startForeground(1, notification)
        if (notifPopup) wakeUpScreen()
        startAlarmSound(task?.priority)
        if (notifPopup) startActivity(fullScreenIntent)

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

    /**
     * Isi notif task: catatan lalu subtask, sama seperti kartu task/layar
     * alarm. Kategori, hari, dan jenis pengingat sengaja tidak ditampilkan.
     * Kalau dua-duanya kosong hasilnya kosong, jadi notif hanya judul task.
     */
    private fun noteSubtaskText(task: TaskItem): String {
        val lines = mutableListOf<String>()
        task.notes.trim().takeIf { it.isNotEmpty() }?.let { lines += "// $it" }
        task.subtasks.forEach { subtask ->
            val title = subtask.title.trim()
            if (title.isNotEmpty()) {
                lines += "└─ ${if (subtask.isDone) "[x]" else "[ ]"} $title"
            }
        }
        return lines.joinToString("\n")
    }

    @Suppress("DEPRECATION")
    private fun wakeUpScreen() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        screenWakeLock = pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "ciro:screen_wake"
        ).apply { acquire(30_000L) }
    }

    /**
     * Suara mengikuti nada prioritas task (Profil > suara >
     * nada per prioritas, sound_prio_0..3). Prioritas yang belum
     * diatur / "default", tes alarm, dan task yang sudah hilang
     * memakai nada default (sound_sel). Kalau nada prioritas
     * tidak dikenal atau file impornya hilang/rusak, jatuh ke
     * nada default; kalau itu pun gagal, nada alarm sistem.
     * Mesin alarm aslinya tidak berubah: foreground service,
     * full-screen intent, wake lock, USAGE_ALARM, berulang
     * sampai SELESAI / snooze / dimatikan. "none" = senyap
     * (layar tetap bangun), termasuk kalau dipilih per prioritas.
     */
    private fun startAlarmSound(priority: Int?) {
        val settings = getSharedPreferences("ciro_task_settings", Context.MODE_PRIVATE)
        val defaultSel = settings.getString("sound_sel", "pop") ?: "pop"
        val prioSel = priority?.takeIf { it in 0..3 }
            ?.let { settings.getString("sound_prio_$it", null) }
            ?.takeIf { it.isNotBlank() && it != "default" }
        if (prioSel != null) {
            playSelectedSound(settings, prioSel, priority, fallbackSel = defaultSel)
        } else {
            playSelectedSound(settings, defaultSel, null, fallbackSel = null)
        }
    }

    private fun playSelectedSound(
        settings: android.content.SharedPreferences,
        sel: String,
        priority: Int?,
        fallbackSel: String?
    ) {
        fun fallback() {
            if (fallbackSel != null && fallbackSel != sel) {
                playSelectedSound(settings, fallbackSel, null, fallbackSel = null)
            } else {
                // Terakhir: nada alarm bawaan sistem, alarm jangan diam.
                playUriLooping(null)
            }
        }
        when (sel) {
            "none" -> Unit
            "bawaan" -> {
                val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                if (!playUriLooping(uri, allowSystemFallback = fallbackSel == null)) fallback()
            }
            "custom" -> {
                val uri = (priority?.let {
                    settings.getString("sound_prio_${it}_custom_uri", null)
                } ?: settings.getString("sound_custom_uri", null))?.let { Uri.parse(it) }
                if (uri == null ||
                    !playUriLooping(uri, allowSystemFallback = fallbackSel == null)
                ) fallback()
            }
            "pop", "acclivity", "alarm", "beep", "bell" -> playToneLooping(sel)
            else -> fallback()
        }
    }

    /** true kalau berhasil bunyi; gagal + boleh fallback = nada alarm sistem. */
    private fun playUriLooping(uri: Uri?, allowSystemFallback: Boolean = true): Boolean {
        val fallback = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        fun tryPlay(u: Uri?): Boolean {
            if (u == null) return false
            return runCatching {
                mediaPlayer = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    setDataSource(this@AlarmService, u)
                    isLooping = true
                    prepare()
                    start()
                }
                true
            }.getOrDefault(false)
        }
        if (tryPlay(uri)) return true
        if (allowSystemFallback && uri != fallback) return tryPlay(fallback)
        return false
    }

    private fun playToneLooping(id: String) {
        val (tone, durMs) = when (id) {
            "pop" -> ToneGenerator.TONE_PROP_BEEP to 400
            "acclivity" -> ToneGenerator.TONE_PROP_ACK to 500
            "alarm" -> ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD to 1200
            "beep" -> ToneGenerator.TONE_PROP_BEEP2 to 900
            else -> ToneGenerator.TONE_PROP_PROMPT to 600
        }
        val gen = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, 100) }.getOrNull()
        if (gen == null) {
            playUriLooping(null)
            return
        }
        toneGenerator = gen
        val handler = Handler(Looper.getMainLooper())
        toneHandler = handler
        val repeat = object : Runnable {
            override fun run() {
                runCatching { gen.startTone(tone, durMs) }
                handler.postDelayed(this, durMs + 350L)
            }
        }
        handler.post(repeat)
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
        toneHandler?.removeCallbacksAndMessages(null)
        toneHandler = null
        runCatching { toneGenerator?.stopTone() }
        toneGenerator?.release()
        toneGenerator = null
        runCatching { mediaPlayer?.stop() }
        mediaPlayer?.release()
        mediaPlayer = null
        if (screenWakeLock?.isHeld == true) screenWakeLock?.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
