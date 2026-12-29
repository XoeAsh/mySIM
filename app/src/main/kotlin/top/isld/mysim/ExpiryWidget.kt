package top.isld.mysim

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import java.time.LocalDate
import java.time.ZoneId

internal fun Iterable<Card>.nextExpiry(today: LocalDate): Card? =
    asSequence().filter { it.archived == null && it.expiry != null && it.expiry >= today }
        .minWithOrNull(Card.displayOrder)

class ExpiryWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = requestUpdate()

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == NEW_DAY) requestUpdate() else super.onReceive(context, intent)
    }

    private fun requestUpdate() {
        val result = goAsync()
        Repo.refreshWhenReady { result.finish() }
    }

    override fun onDisabled(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(dayChange(context))
    }

    companion object {
        private const val NEW_DAY = "top.isld.mysim.widget.NEW_DAY"

        private fun dayChange(context: Context) = PendingIntent.getBroadcast(
            context, 0, Intent(context, ExpiryWidget::class.java).setAction(NEW_DAY), PendingIntent.FLAG_IMMUTABLE
        )

        internal fun refresh(context: Context, cards: List<Card>, today: LocalDate) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, ExpiryWidget::class.java))
            if (ids.isEmpty()) return
            val card = cards.nextExpiry(today)
            manager.updateAppWidget(ids, views(context, card, today))

            // 跨日只重排一次。不唤醒休眠中的手机，也不依赖到期通知权限。
            val alarms = context.getSystemService(AlarmManager::class.java)
            val change = dayChange(context)
            if (card == null) alarms.cancel(change)
            else alarms.set(AlarmManager.RTC, today.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(), change)
        }

        private fun views(context: Context, card: Card?, today: LocalDate) =
            RemoteViews(context.packageName, R.layout.expiry_widget).apply {
                val open = Intent(context, MainActivity::class.java)
                    .setData(Uri.fromParts("mysim", "widget/" + card?.id.orEmpty(), null))
                    .putExtra(EXTRA_CARD, card?.id)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                setOnClickPendingIntent(android.R.id.background, PendingIntent.getActivity(
                    context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                val icon = card?.let { Images.logo(it.logo) }
                if (icon != null) setImageViewBitmap(R.id.widget_logo, icon)
                else setImageViewResource(R.id.widget_logo, R.mipmap.logo)
                setTextViewText(R.id.widget_title, card?.listTitle() ?: "mySIM")
                setTextViewText(R.id.widget_status, card?.compactStatus(today).orEmpty())
                val phone = card?.phone(Settings.showNumbers && !Settings.secure) ?: tr("暂无待到期的卡片")
                setTextViewText(R.id.widget_phone, phone)
                setViewVisibility(R.id.widget_phone, if (phone.isEmpty()) View.GONE else View.VISIBLE)
                setViewVisibility(R.id.widget_bottom, if (card == null) View.GONE else View.VISIBLE)
                setTextViewText(R.id.widget_type, card?.let { typeName(it.type) }.orEmpty())
                setTextViewText(R.id.widget_date, card?.homeExpiry.orEmpty())
            }
    }
}
