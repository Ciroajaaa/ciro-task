package com.ciro.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ciro.alarm.data.TaskRepository
import com.ciro.alarm.data.completeOccurrence

/**
 * Aksi tombol notifikasi alarm (pengaturan Profil > NOTIF:
 * tombol 1 / tombol 2 = Selesai / Tunda / Buka / Oke).
 * Perilakunya meniru tombol di AlarmActivity persis:
 * Selesai = tandai tuntas + hitung ulang alarm, Tunda = snooze
 * 5 menit, Buka = buka layar alarm (bunyi tetap jalan),
 * Oke = diamkan bunyi saja, task tetap jalan; kalau yang bunyi
 * pengingat sebelum, bunyi lagi tepat di jam task (popup sama).
 */
class NotifActionReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_SELESAI = "com.ciro.alarm.NOTIF_SELESAI"
        const val ACTION_TUNDA = "com.ciro.alarm.NOTIF_TUNDA"
        const val ACTION_BUKA = "com.ciro.alarm.NOTIF_BUKA"
        const val ACTION_MATIKAN = "com.ciro.alarm.NOTIF_MATIKAN"

        /** Label pengaturan -> action receiver. */
        fun actionFor(label: String): String = when (label) {
            "Selesai" -> ACTION_SELESAI
            "Tunda" -> ACTION_TUNDA
            "Buka" -> ACTION_BUKA
            // "Matikan" = label lama sebelum diganti Oke.
            else -> ACTION_MATIKAN
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getStringExtra(AlarmScheduler.EXTRA_TASK_ID)
            ?: context.getSharedPreferences("ciro_alarm", Context.MODE_PRIVATE)
                .getString(AlarmScheduler.PREF_NEXT_TASK_ID, null)
        val isTest = intent.getBooleanExtra(AlarmScheduler.EXTRA_TEST, false) ||
            taskId == AlarmScheduler.TEST_TASK_ID
        val repo = TaskRepository(context)
        val task = if (isTest) null
            else repo.getTasks().firstOrNull { it.id == taskId }

        fun stopAlarm() {
            context.stopService(Intent(context, AlarmService::class.java))
        }

        when (intent.action) {
            ACTION_SELESAI -> {
                if (task != null) {
                    // Berulang: maju ke kejadian berikutnya, alarm
                    // dihitung ulang untuk kejadian itu (bukan cancel).
                    val result = task.completeOccurrence(System.currentTimeMillis())
                    result.next?.let { repo.upsertTask(it) }
                    repo.upsertTask(result.completed)
                    AlarmScheduler.schedule(context, result.next ?: result.completed)
                } else if (isTest) {
                    // Test menimpa next_alarm: pasang lagi alarm task asli.
                    AlarmScheduler.rescheduleNearest(context)
                }
                stopAlarm()
            }
            ACTION_TUNDA -> {
                if (task != null) AlarmScheduler.snooze(context, task, 5)
                else if (isTest) AlarmScheduler.scheduleTest(context, 5 * 60_000L)
                stopAlarm()
            }
            ACTION_BUKA -> {
                // Buka layar alarm; bunyi tetap jalan sampai
                // SELESAI / snooze / MATIKAN di layar itu.
                context.startActivity(Intent(context, AlarmActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    if (taskId != null) putExtra(AlarmScheduler.EXTRA_TASK_ID, taskId)
                    if (isTest) putExtra(AlarmScheduler.EXTRA_TEST, true)
                })
            }
            else -> { // ACTION_MATIKAN = tombol Oke
                if (task != null) AlarmScheduler.acknowledgeOke(context, task)
                else if (isTest) AlarmScheduler.rescheduleNearest(context)
                stopAlarm()
            }
        }
    }
}
