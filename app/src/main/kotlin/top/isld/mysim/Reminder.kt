package top.isld.mysim

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.time.LocalDate
import java.time.ZonedDateTime


/** 每天按设定时间检查一次最近的节点；使用非精确闹钟，不申请精确闹钟权限。 */
class Reminder : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in ACTIONS) return
        val result = goAsync()
        Repo.refreshWhenReady { result.finish() }
    }

    companion object {
        private const val CHANNEL = "due"
        private const val CHECK = "top.isld.mysim.CHECK"
        private val ACTIONS = setOf(CHECK, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            "android.app.action.NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED", "android.app.action.APP_BLOCK_STATE_CHANGED")
        private fun manager(c: Context) = c.getSystemService(NotificationManager::class.java)
        private fun sent(c: Context) = c.getSharedPreferences("sent", 0)

        fun enabled(c: Context): Boolean {
            val m = manager(c)
            if (m.getNotificationChannel(CHANNEL) == null) {
                m.createNotificationChannel(NotificationChannel(CHANNEL, "到期与保号", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    lockscreenVisibility = Notification.VISIBILITY_SECRET
                })
            }
            return m.areNotificationsEnabled() && m.getNotificationChannel(CHANNEL).importance != NotificationManager.IMPORTANCE_NONE
        }

        fun test(c: Context) = post(c, "test", null, "mySIM · 测试提醒", "这是一条测试通知")

        private fun post(c: Context, tag: String, card: String?, title: String, text: String) {
            val open = Intent(c, MainActivity::class.java).setData(Uri.parse("mysim:card/$tag")).putExtra(EXTRA_CARD, card)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            manager(c).notify(tag, 1, Notification.Builder(c, CHANNEL).setSmallIcon(R.drawable.notice).setContentTitle(title).setContentText(text)
                .setVisibility(Notification.VISIBILITY_SECRET).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
        }

        fun refresh(c: Context) {
            val allowed = enabled(c)
            val now = ZonedDateTime.now()
            val today = now.toLocalDate()
            val hour = Settings.hour
            val before = now.hour < hour
            val check = if (before) today.minusDays(1) else today
            val prefs = sent(c)
            val stale = prefs.all.keys.toMutableSet()
            var next: LocalDate? = null
            fun schedule(date: LocalDate) { if (next == null || date < next!!) next = date }
            if (allowed) for (card in Repo.cards) for (due in card.dues()) {
                if (due.label == "保号" && card.expired(today)) continue
                val lead = card.leadFor(due.label)
                if (lead < 0 || due.date < today.minusDays(1)) continue
                val tag = "${card.id}:${due.label}"
                val mark = prefs.getString(tag, null)
                val at = Milestone.of(due.date, lead, today)
                if (at >= 0 && mark?.startsWith("${due.date}:") == true) stale.remove(tag)
                if (at >= 0 && mark != "${due.date}:$at") {
                    if (before) schedule(today) else {
                        post(c, tag, card.id, "有卡片需要处理", "${Card.describe(due, today)} · 点按查看")
                        prefs.edit().putString(tag, "${due.date}:$at").apply()
                        stale.remove(tag)
                    }
                }
                Milestone.next(due.date, lead, check)?.let(::schedule)
            }
            for (tag in stale) {
                manager(c).cancel(tag, 1)
                prefs.edit().remove(tag).apply()
            }
            val alarms = c.getSystemService(AlarmManager::class.java)
            val pending = PendingIntent.getBroadcast(c, 0, Intent(c, Reminder::class.java).setAction(CHECK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val day = next
            if (day == null) alarms.cancel(pending)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, day.atTime(hour, 0).atZone(now.zone).toInstant().toEpochMilli(), pending)
        }
    }
}
