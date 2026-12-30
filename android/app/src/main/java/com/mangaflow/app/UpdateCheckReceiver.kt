package com.mangaflow.app
import com.mangaflow.app.mihon.MihonAdapter
import com.mangaflow.app.mihon.MihonExtensionLoader

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Daily alarm receiver (next 09:00 local, inexact) that checks favorites for
 * new chapters and posts one notification.
 *
 * Not exported and with no intent-filter: the alarm PendingIntent is an
 * explicit component intent, so other apps cannot trigger a check.
 * Boot rescheduling lives in [BootRescheduleReceiver] below.
 */
class UpdateCheckReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_CHECK) return
        if (context.resources.getBoolean(R.bool.lite_enabled)) return
        if (!App.prefs.updateNotifications) return
        if (!RUNNING.compareAndSet(false, true)) return
        val pending = goAsync()
        try {
            App.bg {
                try {
                    runCheck()
                } catch (_: Throwable) {
                } finally {
                    RUNNING.set(false)
                    pending.finish()
                }
            }
        } catch (_: Throwable) {
            // Submission rejected (executor shut down): still finish so the
            // broadcast does not hang, and clear RUNNING or checks stay blocked.
            RUNNING.set(false)
            pending.finish()
        }
    }

    private fun runCheck() {
        val ctx: Context = App.instance
        // Permission FIRST: without it, touch neither baselines nor the stamp.
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (App.prefs.incognito) return
        val now = System.currentTimeMillis()
        // Throttle: default lastUpdateCheckAt=0 always passes.
        if (now - App.prefs.lastUpdateCheckAt < THROTTLE_MS) return
        val deadline = now + RUN_DEADLINE_MS

        val names = mutableListOf<String>()
        val stamps = HashMap(App.prefs.updateCheckedAt)
        val favorites = App.library.favorites()
            .filter { !MihonAdapter.isMihonSource(it.sourceId) }
            .sortedWith(
                compareBy<StoredManga> { stamps["${it.sourceId}|${it.url}"] ?: 0L }
                    .thenByDescending { it.lastUpdated }
            )
            .take(60)
        for (stored in favorites) {
            if (System.currentTimeMillis() > deadline) break
            try {
                val d = Engine.details(stored.sourceId, stored.url).toCached(stored.sourceId)
                App.prefs.recordSourceSuccess(stored.sourceId)
                val n = d.chapters.size
                val hasNew = stored.chapterCount > 0 && n > stored.chapterCount
                if (hasNew) {
                    names.add(stored.title)
                    // Notify per title (same notification id replaces the
                    // previous one): if the process is killed mid-run,
                    // already-notified titles keep their pending baseline
                    // until viewed, and the rest retry on the next run.
                    try {
                        postNotification(ctx, names)
                    } catch (_: Throwable) {
                    }
                }
                // Apply + stamp per title so a killed run keeps its
                // progress (rotation advances) instead of losing the day.
                try {
                    App.library.updateMeta(
                        stored.sourceId,
                        stored.url,
                        lastUpdated = d.chapters.maxOfOrNull { it.uploadDate }
                            ?: stored.lastUpdated,
                        chapterCount = if (hasNew) stored.chapterCount else n,
                        state = d.info.state
                    )
                } catch (_: Throwable) {
                }
            } catch (_: Throwable) {
                App.prefs.recordSourceFailure(stored.sourceId)
            }
            stamps[stored.sourceId + "|" + stored.url] = now
            App.prefs.updateCheckedAt = stamps
        }
        App.prefs.lastUpdateCheckAt = now
    }

    private fun postNotification(ctx: Context, names: List<String>) {
        // Guard again cheaply in case permission was revoked mid-run.
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val shown = names.take(3).joinToString(", ")
        val extra = names.size - minOf(names.size, 3)
        val text = if (extra > 0) shown + ctx.getString(R.string.notif_more_suffix, extra) else shown

        val contentIntent = PendingIntent.getActivity(
            ctx,
            REQUEST_CONTENT,
            Intent(ctx, UpdatesActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_updates)
            .setContentTitle(ctx.getString(R.string.notif_new_title))
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .build()
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
            ?.notify(NOTIF_ID, notification)
    }

    companion object {
        const val CHANNEL_ID = "new_chapters"
        const val ACTION_CHECK = "com.mangaflow.app.CHECK_UPDATES"

        /** True while a check is in flight; overlapping alarms are dropped. */
        val RUNNING = AtomicBoolean(false)

        private const val NOTIF_ID = 1001
        private const val REQUEST_ALARM = 1002
        private const val REQUEST_CONTENT = 1003
        private const val THROTTLE_MS = 6L * 60L * 60L * 1000L
        private const val RUN_DEADLINE_MS = 4L * 60L * 1000L

        fun schedule(context: Context) {
            if (context.resources.getBoolean(R.bool.lite_enabled)) return
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            am.setInexactRepeating(
                AlarmManager.RTC_WAKEUP,
                nextNineAmMillis(),
                AlarmManager.INTERVAL_DAY,
                alarmPendingIntent(context)
            )
        }

        fun cancel(context: Context) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pi = alarmPendingIntent(context)
            am.cancel(pi)
            pi.cancel()
        }

        private fun alarmPendingIntent(context: Context): PendingIntent =
            PendingIntent.getBroadcast(
                context.applicationContext,
                REQUEST_ALARM,
                Intent(context, UpdateCheckReceiver::class.java).setAction(ACTION_CHECK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        private fun nextNineAmMillis(): Long {
            val cal = Calendar.getInstance()
            cal.set(Calendar.HOUR_OF_DAY, 9)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            if (cal.timeInMillis <= System.currentTimeMillis()) {
                cal.add(Calendar.DAY_OF_YEAR, 1)
            }
            return cal.timeInMillis
        }
    }
}

/**
 * Re-arms the daily alarm after reboot. Separate exported receiver so the
 * check receiver itself can stay non-exported with no intent-filter.
 */
class BootRescheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        if (context.resources.getBoolean(R.bool.lite_enabled)) return
        if (App.prefs.updateNotifications) UpdateCheckReceiver.schedule(context)
    }
}
