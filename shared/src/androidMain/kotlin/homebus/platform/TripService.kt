package homebus.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.os.Build
import android.os.IBinder

/**
 * Пока человек в пути, программа работает и с погашенным экраном.
 * Уведомление на экране блокировки показывает следующий шаг; на Android 16 — с полоской всей поездки.
 */
class TripService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notice = current
        if (notice == null) { stopSelf(); return START_NOT_STICKY }
        val n = build(this, notice)
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) else startForeground(ID, n)
            running = true
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() { running = false; super.onDestroy() }

    companion object {
        private const val ID = 1
        private const val QUIET = "trip"
        private const val LOUD = "trip-alert"
        private var current: TripNotice? = null
        private var running = false

        fun show(context: Context, notice: TripNotice) {
            val same = current?.copy(urgent = false) == notice.copy(urgent = false)
            current = notice
            val manager = context.getSystemService(NotificationManager::class.java)
            if (!running) runCatching { context.startForegroundService(Intent(context, TripService::class.java)) }
            else if (!same) manager.notify(ID, build(context, notice))
            // «Выходи» — отдельным громким уведомлением поверх экрана
            if (notice.urgent) manager.notify(ID + 1, alert(context, notice))
        }

        fun stop(context: Context) {
            current = null
            context.stopService(Intent(context, TripService::class.java))
            running = false
            context.getSystemService(NotificationManager::class.java).cancelAll()
        }

        private fun channels(context: Context) {
            val m = context.getSystemService(NotificationManager::class.java)
            m.createNotificationChannel(NotificationChannel(QUIET, "Поездка", NotificationManager.IMPORTANCE_LOW).apply { lockscreenVisibility = Notification.VISIBILITY_PUBLIC })
            m.createNotificationChannel(NotificationChannel(LOUD, "Пора выходить", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(false); lockscreenVisibility = Notification.VISIBILITY_PUBLIC })
        }

        private fun open(context: Context) = PendingIntent.getActivity(context, 0,
            context.packageManager.getLaunchIntentForPackage(context.packageName), PendingIntent.FLAG_IMMUTABLE)

        private fun icon(context: Context) = context.resources.getIdentifier("ic_notice", "drawable", context.packageName)

        private fun base(context: Context, channel: String, t: TripNotice): Notification.Builder {
            channels(context)
            return Notification.Builder(context, channel).setSmallIcon(icon(context)).setContentTitle(t.title).setContentText(t.text)
                .setSubText(t.finish).setContentIntent(open(context)).setVisibility(Notification.VISIBILITY_PUBLIC).setColor(Color.rgb(11, 107, 74))
        }

        private fun build(context: Context, t: TripNotice): Notification {
            val b = base(context, QUIET, t).setOngoing(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_NAVIGATION)
            if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            val total = t.segments.sumOf { it.first }
            if (Build.VERSION.SDK_INT >= 36) {
                b.setStyle(Notification.ProgressStyle().setProgress(t.progress)
                    .setProgressSegments(t.segments.map { (len, color) -> Notification.ProgressStyle.Segment(len).setColor(color) }))
            } else b.setProgress(total, t.progress, false)
            return b.build()
        }

        private fun alert(context: Context, t: TripNotice) = base(context, LOUD, t).setAutoCancel(true).setTimeoutAfter(60_000).setCategory(Notification.CATEGORY_ALARM).build()
    }
}
