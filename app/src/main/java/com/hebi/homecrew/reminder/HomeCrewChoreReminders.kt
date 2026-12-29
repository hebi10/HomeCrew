package com.hebi.homecrew.reminder

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hebi.homecrew.MainActivity
import com.hebi.homecrew.R
import com.hebi.homecrew.data.local.HomeCrewDatabase
import com.hebi.homecrew.data.local.HomeCrewRoomRepository
import com.hebi.homecrew.data.local.RESTORE_REMINDER_RESET_KEY
import com.hebi.homecrew.data.local.finishRestoreReminderReset
import com.hebi.homecrew.data.local.homeCrewLocalWriteMutex
import com.hebi.homecrew.ui.setup.LocalHouseholdStore
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val CHORE_CHANNEL = "homecrew_chore_time_v1"

internal fun choreReminderDue(time: String, now: ZonedDateTime, lastDay: Long?): Boolean {
    val scheduled = HomeCrewReminderTime.parse(time) ?: return false
    val minutesLate = (now.hour - scheduled.hour) * 60 + now.minute - scheduled.minute
    return minutesLate in 0..119 && lastDay != now.toLocalDate().toEpochDay()
}

internal fun canNotifyChores(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
            context, Manifest.permission.POST_NOTIFICATIONS
        ) != PackageManager.PERMISSION_GRANTED) return false
    return NotificationManagerCompat.from(context).areNotificationsEnabled() &&
        context.getSystemService(NotificationManager::class.java)
            .getNotificationChannel(CHORE_CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
}

internal object HomeCrewChoreReminders {
    private const val WORK = "homecrew.chore-alerts.v1"
    private const val ALERT = 26012
    private fun prefs(context: Context) = context.getSharedPreferences(WORK, Context.MODE_PRIVATE)
    fun selected(context: Context): Set<String> = prefs(context).getStringSet("ids", emptySet()).orEmpty().toSet()

    @Synchronized
    fun set(context: Context, id: String, enabled: Boolean) {
        val old = selected(context)
        val next = if (enabled) old + id else old - id
        prefs(context).edit().putStringSet("ids", next).apply()
        if (!enabled) NotificationManagerCompat.from(context).cancel(id, ALERT)
        schedule(context)
    }

    suspend fun recoverAfterRestore(context: Context): Boolean = withContext(NonCancellable) {
        finishRestoreReminderReset(HomeCrewDatabase.get(context).chores()) {
            clear(context)
        }
    }

    @Synchronized
    private fun clear(context: Context) {
        selected(context).forEach { NotificationManagerCompat.from(context).cancel(it, ALERT) }
        // The Room marker may only be removed after the reset has reached disk.
        check(prefs(context).edit().clear().commit())
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
    }

    @Synchronized
    fun schedule(context: Context) {
        val manager = WorkManager.getInstance(context)
        if (selected(context).isEmpty()) {
            manager.cancelUniqueWork(WORK)
        } else {
            val work = PeriodicWorkRequestBuilder<HomeCrewChoreReminderWorker>(15, TimeUnit.MINUTES).build()
            manager.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, work)
        }
    }

    suspend fun checkDue(context: Context, stopped: () -> Boolean) {
        if (recoverAfterRestore(context)) return
        val ids = selected(context)
        if (ids.isEmpty() || !canNotifyChores(context) || LocalHouseholdStore(context).load() == null) return
        val dao = HomeCrewDatabase.get(context).chores()
        val store = prefs(context)
        val today = ZonedDateTime.now().toLocalDate()
        val day = today.toEpochDay()
        if (store.getLong("extended", Long.MIN_VALUE) != day) {
            HomeCrewRoomRepository(dao).extendUpcoming(today)
            store.edit().putLong("extended", day).apply()
        }
        val outstanding = dao.pendingReminders(day).associateBy { it.id }
        for (id in ids) {
            if (stopped()) return
            val task = outstanding[id]
            if (task == null) {
                NotificationManagerCompat.from(context).cancel(id, ALERT)
                continue
            }
            val now = ZonedDateTime.now()
            if (!choreReminderDue(task.scheduledTime, now, store.getLong("day:$id", Long.MIN_VALUE))) continue
            // A restore may have committed while this worker was reading the old schedule.
            homeCrewLocalWriteMutex.withLock {
                if (dao.readState(RESTORE_REMINDER_RESET_KEY) == null &&
                    dao.pendingReminder(id, day) == task && !stopped()) {
                    deliver(context, id, task.name, day)
                }
            }
        }
    }

    @Synchronized
    @SuppressLint("MissingPermission")
    private fun deliver(context: Context, id: String, name: String, day: Long) {
        val store = prefs(context)
        if (id !in selected(context) || !canNotifyChores(context) ||
            day != ZonedDateTime.now().toLocalDate().toEpochDay() ||
            store.getLong("day:$id", Long.MIN_VALUE) == day) return
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHORE_CHANNEL, "집안일별 알림", NotificationManager.IMPORTANCE_DEFAULT)
        )
        val open = PendingIntent.getActivity(
            context, ALERT, Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHORE_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("${context.getString(R.string.app_name)} · 예정된 집안일")
            .setContentText(name)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true)
            .setTimeoutAfter(TimeUnit.HOURS.toMillis(2)).build()
        NotificationManagerCompat.from(context).notify(id, ALERT, notification)
        store.edit().putLong("day:$id", day).apply()
    }
}

internal class HomeCrewChoreReminderWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        HomeCrewChoreReminders.checkDue(applicationContext) { isStopped }
        Result.success()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Result.retry()
    }
}
