package com.habitraid.app.data

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import java.time.Clock
import java.time.Instant
import java.time.LocalTime

data class ScheduledHabitReminder(val habitId: String, val name: String, val time: String)

/** A delayed alarm can arrive after midnight. Keep today's occurrence if it is still ahead. */
internal fun nextHabitReminder(time: String, clock: Clock = Clock.systemUTC()): Instant {
    val now = clock.instant().atOffset(BEIJING_OFFSET)
    val today = now.with(LocalTime.parse(time))
    return (if (today.isAfter(now)) today else today.plusDays(1)).toInstant()
}

interface HabitReminderScheduler {
    fun reconcile(reminders: List<ScheduledHabitReminder>): Boolean
    fun upsert(reminder: ScheduledHabitReminder): Boolean
    fun cancel(habitId: String)
    fun clearAll()
}

object NoopHabitReminderScheduler : HabitReminderScheduler {
    override fun reconcile(reminders: List<ScheduledHabitReminder>) = true
    override fun upsert(reminder: ScheduledHabitReminder) = true
    override fun cancel(habitId: String) = Unit
    override fun clearAll() = Unit
}

class AndroidHabitReminderScheduler(context: Context) : HabitReminderScheduler {
    private val app = context.applicationContext
    private val preferences = app.getSharedPreferences("habit_reminders", Context.MODE_PRIVATE)
    private val alarmManager = app.getSystemService(AlarmManager::class.java)

    override fun reconcile(reminders: List<ScheduledHabitReminder>): Boolean {
        val desired = reminders.map { it.habitId }.toSet()
        preferences.getStringSet("ids", emptySet()).orEmpty().toSet().filterNot { it in desired }.forEach(::cancel)
        reminders.forEach(::upsert)
        return Build.VERSION.SDK_INT < 33 || app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    override fun upsert(reminder: ScheduledHabitReminder): Boolean {
        val ids = preferences.getStringSet("ids", emptySet()).orEmpty().toMutableSet().also { it.add(reminder.habitId) }
        preferences.edit().putString("name_${reminder.habitId}", reminder.name)
            .putString("time_${reminder.habitId}", reminder.time).putStringSet("ids", ids).apply()
        schedule(reminder.habitId, reminder.time)
        return Build.VERSION.SDK_INT < 33 || app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    override fun cancel(habitId: String) {
        alarmManager.cancel(pendingIntent(habitId))
        app.getSystemService(NotificationManager::class.java).cancel(habitId.hashCode())
        val remaining = preferences.getStringSet("ids", emptySet()).orEmpty().toMutableSet().also { it.remove(habitId) }
        preferences.edit().remove("name_$habitId").remove("time_$habitId").putStringSet("ids", remaining).apply()
    }

    override fun clearAll() {
        preferences.getStringSet("ids", emptySet()).orEmpty().toSet().forEach(::cancel)
    }

    fun restoreAll() {
        preferences.getStringSet("ids", emptySet()).orEmpty().toSet().forEach { id ->
            preferences.getString("time_$id", null)?.let { time ->
                if (HabitReminder(true, time).valid()) schedule(id, time)
            }
        }
    }

    private fun schedule(habitId: String, time: String) {
        val atMillis = nextHabitReminder(time).toEpochMilli()
        val intent = pendingIntent(habitId)
        if (Build.VERSION.SDK_INT >= 31 && !alarmManager.canScheduleExactAlarms())
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, intent)
        else alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, intent)
    }

    private fun pendingIntent(habitId: String): PendingIntent {
        val intent = Intent(app, HabitReminderReceiver::class.java).apply {
            action = ACTION
            data = Uri.parse("habitraid://reminder/$habitId")
        }
        return PendingIntent.getBroadcast(app, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    internal fun deliver(habitId: String) {
        val name = preferences.getString("name_$habitId", null) ?: return
        val time = preferences.getString("time_$habitId", null) ?: return
        val notifications = app.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 33 && app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            schedule(habitId, time)
            return
        }
        notifications.createNotificationChannel(NotificationChannel(CHANNEL_ID, "习惯提醒", NotificationManager.IMPORTANCE_DEFAULT))
        val notification = Notification.Builder(app, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("习惯提醒")
            .setContentText(name)
            .setAutoCancel(true)
            .build()
        notifications.notify(habitId.hashCode(), notification)
        schedule(habitId, time)
    }

    companion object {
        private const val ACTION = "com.habitraid.app.HABIT_REMINDER"
        private const val CHANNEL_ID = "habit_reminders"
    }
}

class HabitReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.data?.lastPathSegment ?: return
        AndroidHabitReminderScheduler(context).deliver(id)
    }
}

class HabitReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) AndroidHabitReminderScheduler(context).restoreAll()
    }
}
