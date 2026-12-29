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
        if (intent.action == SNOOZE) {
            val tag = intent.getStringExtra("tag") ?: return
            val mark = sent(context).getString(tag,null) ?: return
            sent(context).edit().putString(tag,mark.substringBefore("|")+"|"+LocalDate.now().plusDays(1)).apply()
            manager(context).cancel(tag,1)
        } else if (intent.action !in ACTIONS) return
        val result = goAsync()
        Repo.refreshWhenReady { result.finish() }
    }

    companion object {
        private const val SNOOZE = "mysim.SNOOZE"
        private const val CHANNEL = "due"
        private const val CHECK = "top.isld.mysim.CHECK"
        private val ACTIONS = setOf(CHECK, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
            "android.app.action.NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED", "android.app.action.APP_BLOCK_STATE_CHANGED")
        private fun manager(c: Context) = c.getSystemService(NotificationManager::class.java)
        private fun sent(c: Context) = c.getSharedPreferences("sent", 0)

        fun enabled(c: Context): Boolean {
            val m = manager(c)
            if (m.getNotificationChannel(CHANNEL)?.name?.toString() != tr("到期提醒")) {
                m.createNotificationChannel(NotificationChannel(CHANNEL, tr("到期提醒"), NotificationManager.IMPORTANCE_DEFAULT).apply {
                    lockscreenVisibility = Notification.VISIBILITY_SECRET
                })
            }
            return m.areNotificationsEnabled() && m.getNotificationChannel(CHANNEL).importance != NotificationManager.IMPORTANCE_NONE
        }

        internal fun last(c:Context, tag:String) = sent(c).getString(tag,null)
        fun scheduled(c:Context) = sent(c).getString("!next",null)

        fun test(c: Context) = post(c, "test", null, tr("mySIM · 测试提醒"), tr("这是一条测试通知"))

        private fun post(c: Context, tag: String, card: String?, title: String, text: String) {
            val open = Intent(c, MainActivity::class.java).setData(Uri.parse("mysim:card/$tag")).putExtra(EXTRA_CARD, card)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val view = PendingIntent.getActivity(c, 0, open, flags)
            val builder = Notification.Builder(c,CHANNEL).setSmallIcon(R.drawable.notice).setContentTitle(title).setContentText(text)
                .setVisibility(Notification.VISIBILITY_SECRET).setAutoCancel(true).setContentIntent(view)
            if (card != null) {
                val later = Intent(c,Reminder::class.java).setAction(SNOOZE).setData(Uri.fromParts("mysim",tag,null)).putExtra("tag",tag)
                builder.addAction(Notification.Action.Builder(null,tr("明天提醒"),PendingIntent.getBroadcast(c,0,later,flags)).build())
                builder.addAction(Notification.Action.Builder(null,tr("查看详情"),view).build())
            }
            manager(c).notify(tag,1,builder.build())
        }

        fun refresh(c: Context) {
            val allowed = enabled(c)
            val now = ZonedDateTime.now()
            val today = now.toLocalDate()
            val lead = Settings.lead
            val hour = Settings.hour
            val before = now.hour < hour
            val prefs = sent(c)
            val stale = prefs.all.keys.filterNot { it=="!next" }.toMutableSet()
            var next: LocalDate? = null
            fun schedule(date: LocalDate) { if (next == null || date < next!!) next = date }
            if (allowed && lead >= 0) for (card in Repo.cards) {
                for (notice in card.notices(today)) {
                    val tag = "${card.id}:${notice.key}"
                    val action = notice.dispatch(today, before, last(c,tag))
                    action.date?.let(::schedule)
                    if (action.keep) stale.remove(tag)
                    if (!action.send) continue
                    val title = if ("app" in Protection.rules) tr("有卡片需要处理") else card.listTitle()
                    post(c,tag,card.id,title,notice.text)
                    prefs.edit().putString(tag,action.mark).apply()
                    stale.remove(tag)
                }
            }
            for (tag in stale) {
                manager(c).cancel(tag, 1)
                prefs.edit().remove(tag).apply()
            }
            val alarms = c.getSystemService(AlarmManager::class.java)
            val pending = PendingIntent.getBroadcast(c, 0, Intent(c, Reminder::class.java).setAction(CHECK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val day = next
            if (prefs.getString("!next",null)!=day?.toString()) prefs.edit().putString("!next",day?.toString()).apply()
            val cleanup = Repo.library.trash.minOfOrNull { it.day.plusDays(30) }?.takeIf { it > today }
            val wake = listOfNotNull(day,cleanup).minOrNull()
            if (wake == null) alarms.cancel(pending)
            else if (wake == day) alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP,
                wake.atTime(hour, 0).atZone(now.zone).toInstant().toEpochMilli(), pending)
            else alarms.set(AlarmManager.RTC,wake.atStartOfDay(now.zone).toInstant().toEpochMilli(),pending)
        }
    }
}
