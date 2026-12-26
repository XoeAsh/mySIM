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
import java.time.temporal.ChronoUnit

/** 每天约 09:00 检查一次最近的节点；使用非精确闹钟，不申请精确闹钟权限。 */
class Reminder : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Repo.refresh()

    companion object {
        private const val CHANNEL = "due"
        private const val HOUR = 9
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

        fun forget(c: Context, id: String) {
            for (label in listOf("到期", "保号")) { manager(c).cancel("$id:$label", 1); sent(c).edit().remove("$id:$label").apply() }
        }

        fun refresh(c: Context) {
            val allowed = enabled(c)
            val now = ZonedDateTime.now(); val today = now.toLocalDate()
            // 九点前按昨天算，避免凌晨打扰
            val check = if (now.hour < HOUR) today.minusDays(1) else today
            var next: LocalDate? = null
            for (card in Repo.cards) for (due in card.dues()) {
                if (due.label == "保号" && card.expired(today)) continue
                val tag = "${card.id}:${due.label}"
                val mark = sent(c).getString(tag, null)
                // 到期日变了（续期、保号完成），旧通知就没用了
                if (mark != null && !mark.startsWith("${due.date}:")) { manager(c).cancel(tag, 1); sent(c).edit().remove(tag).apply() }
                val at = Milestone.of(due.date, card.lead, check)
                if (allowed && at >= 0 && ChronoUnit.DAYS.between(today, due.date) >= -1 && mark != "${due.date}:$at") {
                    post(c, tag, card.id, "有卡片需要处理", "${Card.describe(due, today)} · 点按查看")
                    sent(c).edit().putString(tag, "${due.date}:$at").apply()
                }
                Milestone.next(due.date, card.lead, check)?.let { d -> if (next == null || d < next!!) next = d }
            }
            val alarms = c.getSystemService(AlarmManager::class.java)
            val pending = PendingIntent.getBroadcast(c, 0, Intent(c, Reminder::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val day = next
            if (day == null) alarms.cancel(pending)
            else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, day.atTime(HOUR, 0).atZone(now.zone).toInstant().toEpochMilli(), pending)
        }
    }
}
