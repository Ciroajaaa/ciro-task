package com.ciro.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import android.widget.TimePicker
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private lateinit var statusText: TextView
    private lateinit var timePicker: TimePicker

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        timePicker = findViewById(R.id.timePicker)
        timePicker.setIs24HourView(true)

        val btnSetAlarm = findViewById<Button>(R.id.btnSetAlarm)
        val btnCancelAlarm = findViewById<Button>(R.id.btnCancelAlarm)
        val btnPermissions = findViewById<Button>(R.id.btnPermissions)
        val btnTest5s = findViewById<Button>(R.id.btnTest5s)

        btnSetAlarm.setOnClickListener { scheduleAlarmAtTime(timePicker.hour, timePicker.minute) }
        btnCancelAlarm.setOnClickListener { cancelAlarm() }
        btnPermissions.setOnClickListener { requestAllPermissions() }
        btnTest5s.setOnClickListener { scheduleAlarmInSeconds(5) }

        if (intent?.getBooleanExtra("test_5s", false) == true) {
            scheduleAlarmInSeconds(5)
        }

        updateStatus()
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
    }

    private fun updateStatus() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val ignoringBattery = pm.isIgnoringBatteryOptimizations(packageName)
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) am.canScheduleExactAlarms() else true
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        val canFullScreen = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) nm.canUseFullScreenIntent() else true
        val nextAlarm = getSharedPreferences("ciro_alarm", MODE_PRIVATE).getLong("next_alarm", 0L)
        val nextStr = if (nextAlarm > System.currentTimeMillis()) {
            SimpleDateFormat("HH:mm:ss (dd/MM)", Locale.getDefault()).format(Date(nextAlarm))
        } else {
            "Belum ada"
        }
        statusText.text = "Battery Unrestricted: $ignoringBattery\nExact Alarm: $canExact\nFullScreen Intent: $canFullScreen\nAlarm Berikutnya: $nextStr"
    }

    private fun requestAllPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 101)
        }
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            })
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            if (!am.canScheduleExactAlarms()) {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = Uri.parse("package:$packageName")
                })
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            if (!nm.canUseFullScreenIntent()) {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                    data = Uri.parse("package:$packageName")
                })
            }
        }
    }

    private fun scheduleAlarmAtTime(hour: Int, minute: Int) {
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis()) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        scheduleAlarmAtMillis(cal.timeInMillis)
        val formatted = SimpleDateFormat("HH:mm", Locale.getDefault()).format(cal.time)
        Toast.makeText(this, "Alarm disetel jam $formatted", Toast.LENGTH_SHORT).show()
        updateStatus()
    }

    private fun scheduleAlarmInSeconds(seconds: Int) {
        scheduleAlarmAtMillis(System.currentTimeMillis() + seconds * 1000L)
        Toast.makeText(this, "Alarm diset ${seconds} detik lagi!", Toast.LENGTH_SHORT).show()
        updateStatus()
    }

    private fun scheduleAlarmAtMillis(triggerAt: Long) {
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager

        getSharedPreferences("ciro_alarm", MODE_PRIVATE)
            .edit()
            .putLong("next_alarm", triggerAt)
            .apply()

        val intent = Intent(this, AlarmReceiver::class.java)
        val pi = PendingIntent.getBroadcast(
            this, 1001, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val showIntent = PendingIntent.getActivity(
            this, 1002, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val info = AlarmManager.AlarmClockInfo(triggerAt, showIntent)
        am.setAlarmClock(info, pi)
    }

    private fun cancelAlarm() {
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            this, 1001, Intent(this, AlarmReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.cancel(pi)
        getSharedPreferences("ciro_alarm", MODE_PRIVATE).edit().remove("next_alarm").apply()
        Toast.makeText(this, "Alarm dibatalkan", Toast.LENGTH_SHORT).show()
        updateStatus()
    }
}
