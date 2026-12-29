package top.isld.mysim

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.TextPaint
import android.text.TextUtils
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

internal fun Iterable<Card>.nextExpiry(today: LocalDate): Card? =
    asSequence().filter { it.archived == null && it.expiry != null && it.expiry >= today }
        .minWithOrNull(Card.displayOrder)

internal class WidgetGeometry(width: Float, height: Float) {
    val wide = width >= 204
    val extraRow = !wide && height >= 96
    val inset = (width * .055f).coerceIn(6f, 18f)
    val vertical = (height * .06f).coerceIn(2f, 14f)
    // 字号由整张卡片决定。同一行的两列、三行之间都不再分别缩放。
    val text = minOf(width / 13.5f, 10f + (width - 145f) * .032f, height / 4.9f, 20f).coerceAtLeast(8f)
    val logo = minOf(text * 1.85f, (height - 2 * vertical) * .37f, 38f)
}

class ExpiryWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = requestUpdate(ids)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        requestUpdate(intArrayOf(id))

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            PINNED -> android.widget.Toast.makeText(context, tr("小组件已添加"), android.widget.Toast.LENGTH_SHORT).show()
            NEW_DAY -> requestUpdate()
            else -> super.onReceive(context, intent)
        }
    }

    private fun requestUpdate(ids: IntArray? = null) {
        val result = goAsync()
        Repo.refreshWhenReady(widgetsOnly = true, ids = ids) { result.finish() }
    }

    override fun onDeleted(context: Context, ids: IntArray) {
        val edit = Settings.prefs.edit()
        ids.forEach { edit.remove("widget.$it") }
        edit.apply()
    }

    override fun onDisabled(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(dayChange(context))
    }

    companion object {
        internal const val PINNED = "top.isld.mysim.widget.PINNED"
        private const val NEW_DAY = "top.isld.mysim.widget.NEW_DAY"

        private fun dayChange(context: Context) = PendingIntent.getBroadcast(
            context, 0, Intent(context, ExpiryWidget::class.java).setAction(NEW_DAY), PendingIntent.FLAG_IMMUTABLE
        )

        internal fun refresh(context: Context, cards: List<Card>, today: LocalDate, requested: IntArray? = null) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, ExpiryWidget::class.java))
            if (ids.isEmpty()) return
            val card = cards.nextExpiry(today)
            val active = cards.filter { it.archived==null }
            for (id in ids) {
                if (requested != null && id !in requested) continue
                val options = manager.getAppWidgetOptions(id)
                val config = WidgetConfig.get(id)
                val chosen = when(config.mode) {
                    1 -> cards.firstOrNull { it.id==config.cardId && it.archived==null }
                    2,3 -> null
                    else -> card
                }
                val content = WidgetContent(context,chosen,today,config,active)
                manager.updateAppWidget(id, content.layouts(options))
            }

            // 跨日只重排一次。不唤醒休眠中的手机，也不依赖到期通知权限。
            val alarms = context.getSystemService(AlarmManager::class.java)
            val change = dayChange(context)
            if (cards.none { it.archived==null }) alarms.cancel(change)
            else alarms.set(AlarmManager.RTC, today.plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(), change)
        }
    }
}

private class WidgetContent(
    private val context: Context, private val card: Card?, private val today: LocalDate,
    private val config:WidgetConfig, private val active:List<Card>,
) {
    private val pxPerDp = context.resources.displayMetrics.density
    private val show = config.visibility==2 || (config.visibility==0 && Settings.showNumbers)
    private val phone = card?.phone(show && !Settings.secure && "numbers" !in Protection.rules && "app" !in Protection.rules) ?: tr("暂无待到期的卡片")
    private val device = card?.let { Devices.book.name(it) }.orEmpty()
    private val held = card?.let { tr("持有 {0} 天", it.held(today)) }.orEmpty()
    private val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java)
        .setData(Uri.fromParts("mysim", "widget/" + card?.id.orEmpty(), null))
        .putExtra(EXTRA_CARD, card?.id)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private val logo = roundedLogo(context, card?.let { Images.logo(it.logo) })

    @Suppress("DEPRECATION")
    fun layouts(options: Bundle): RemoteViews {
        if (Build.VERSION.SDK_INT >= 31) {
            val sizes = options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
                .orEmpty().filter { it.width > 0 && it.height > 0 }.distinct()
            // 有的桌面只给出格数，未上报实际宽高。让宿主按当前可用空间选择最接近的布局。
            val available = sizes.takeIf { it.size in 1..16 } ?: listOf(
                SizeF(110f, 40f), SizeF(132f, 54f), SizeF(152f, 62f), SizeF(174f, 70f),
                SizeF(128f, 96f), SizeF(154f, 110f), SizeF(180f, 120f),
                SizeF(204f, 44f), SizeF(204f, 64f), SizeF(232f, 72f), SizeF(260f, 82f),
                SizeF(286f, 90f), SizeF(320f, 112f)
            )
            return RemoteViews(available.associateWith { views(it.width, it.height) })
        }
        val minW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
        val minH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)
        val maxW = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH)
        val maxH = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
        val portrait = views((if (minW > 0) minW else 150).toFloat(), (if (maxH > 0) maxH else 64).toFloat())
        return if (maxW > 0 && minH > 0) RemoteViews(views(maxW.toFloat(), minH.toFloat()), portrait) else portrait
    }

    private fun views(width: Float, height: Float): RemoteViews {
        val g = WidgetGeometry(width, height)
        val x = (g.inset * pxPerDp).roundToInt()
        val y = (g.vertical * pxPerDp).roundToInt()
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = minOf(height/4.3f, g.text * config.size/100f) * pxPerDp }
        val start = if (g.wide) card?.homeExpiry else card?.let { typeName(it.type) }
        val end = if (g.wide) held else card?.homeExpiry
        val available = (width - 6f) * pxPerDp - 2 * x
        // 如果日期很长，整张卡一起缩小，不让左右两栏各自改字号。
        val footer = paint.measureText(start.orEmpty()) + paint.measureText(end.orEmpty())
        if (footer > available && available > 0) paint.textSize *= available / footer
        val deviceSpace = (available - paint.measureText(phone)).coerceIn(width * pxPerDp * .18f, width * pxPerDp * .45f)
        val shortDevice = if (g.wide) TextUtils.ellipsize(device, paint, deviceSpace, TextUtils.TruncateAt.END) else ""
        val dark = when(config.theme) {
            1 -> false
            2 -> true
            else -> context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
        }
        val fg=if(dark) 0xfffafafa.toInt() else 0xff181818.toInt()
        val muted=if(dark) 0xffbdbdc3.toInt() else 0xff727272.toInt()
        val accent=if(dark) 0xff75a9ff.toInt() else 0xff2473eb.toInt()
        return RemoteViews(context.packageName, R.layout.expiry_widget).apply {
            fun line(id: Int, text: CharSequence?) {
                setTextViewText(id, text ?: "")
                setTextColor(id,when(id) {
                    R.id.widget_title,R.id.widget_phone->fg
                    R.id.widget_status->accent
                    else->muted
                })
                setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_PX, paint.textSize)
            }
            fun show(id: Int, visible: Boolean) = setViewVisibility(id, if (visible) View.VISIBLE else View.GONE)
            setOnClickPendingIntent(android.R.id.background, open)
            if(config.theme!=0 || config.opacity!=100 || config.radius!=18) {
                val ratio = minOf(1f,180f/maxOf(width,height))
                val w = (width*ratio).roundToInt().coerceAtLeast(1)
                val h = (height*ratio).roundToInt().coerceAtLeast(1)
                val canvas = Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
                val r = config.radius * ratio
                Canvas(canvas).drawRoundRect(0f,0f,w.toFloat(),h.toFloat(),r,r,Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (dark) 0xff242426.toInt() else 0xffffffff.toInt()
                    alpha=255*config.opacity/100
                })
                setImageViewBitmap(R.id.widget_back,canvas)
            } else setImageViewResource(R.id.widget_back,R.drawable.widget_surface)
            val rows=config.mode>=2
            show(R.id.widget_rows,rows)
            show(R.id.widget_content,!rows)
            setViewPadding(if(rows) R.id.widget_rows else R.id.widget_content,x,y,x,y)
            removeAllViews(R.id.widget_rows)
            if(rows) {
                val summary = config.mode==3
                val entries=if(summary) listOf(
                    Triple(tr("持有"),active.size.toString(),""),
                    Triple(tr("30 天内待办"),active.count{it.dueWithin(today,30)}.toString(),""),
                    Triple(tr("已过期"),active.count{it.expired(today)}.toString(),"")
                ) else active.filter { it.due!=null && !it.expired(today) }.sortedWith(Card.displayOrder)
                    .take(minOf(config.count, ((height - 2*g.vertical)/12f).toInt().coerceAtLeast(3))).map { Triple(it.listTitle(),it.compactStatus(today),it.id) }
                    .ifEmpty { listOf(Triple(tr("暂无待到期的卡片"),"","")) }
                val rowSize = minOf(paint.textSize, (height*pxPerDp-2*y)/entries.size/1.45f).coerceAtLeast(8f*pxPerDp)
                entries.forEach { (name,status,key) ->
                    val row=RemoteViews(context.packageName,R.layout.widget_row)
                    row.setTextViewText(R.id.summary_name,name)
                    row.setTextViewText(R.id.summary_status,status)
                    row.setTextColor(R.id.summary_name,fg)
                    row.setTextColor(R.id.summary_status,accent)
                    listOf(R.id.summary_name,R.id.summary_status).forEach { row.setTextViewTextSize(it,TypedValue.COMPLEX_UNIT_PX,rowSize) }
                    if(key.isNotBlank()) row.setOnClickPendingIntent(R.id.summary_row,PendingIntent.getActivity(context,0,
                        Intent(context,MainActivity::class.java).setData(Uri.fromParts("mysim","row/$key",null)).putExtra(EXTRA_CARD,key),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                    addView(R.id.widget_rows,row)
                }
                return@apply
            }
            val side = (g.logo * pxPerDp).roundToInt().coerceAtLeast(1)
            if (Build.VERSION.SDK_INT >= 31) {
                setViewLayoutWidth(R.id.widget_logo, g.logo, TypedValue.COMPLEX_UNIT_DIP)
                setImageViewBitmap(R.id.widget_logo, logo)
            } else {
                setImageViewBitmap(R.id.widget_logo, Bitmap.createScaledBitmap(logo, side, side, true))
            }
            line(R.id.widget_title, card?.listTitle() ?: "mySIM")
            line(R.id.widget_status, if (g.wide) card?.homeStatus(today) else card?.compactStatus(today))
            line(R.id.widget_phone, phone)
            line(R.id.widget_device, shortDevice)
            show(R.id.widget_device, shortDevice.isNotEmpty())
            show(R.id.widget_middle, phone.isNotEmpty() || shortDevice.isNotEmpty())
            show(R.id.widget_extra, card != null && g.extraRow)
            line(R.id.widget_extra_device, if (g.extraRow) device else "")
            line(R.id.widget_extra_held, if (g.extraRow) held else "")
            show(R.id.widget_bottom, card != null)
            line(R.id.widget_start, start)
            line(R.id.widget_end, end)
        }
    }
}

// RemoteViews 无法使用 Compose 的 squircleClip，发送到桌面之前直接裁好圆角。
private fun roundedLogo(context: Context, image: Bitmap?): Bitmap {
    val side = 144
    val source = image ?: Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888).also {
        val canvas = Canvas(it)
        canvas.drawColor(context.getColor(R.color.brand))
        context.getDrawable(R.drawable.logo_front)?.apply {
            val inset = side / 4
            setBounds(-inset, -inset, side + inset, side + inset)
            draw(canvas)
        }
    }
    val output = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    val scale = side.toFloat() / maxOf(source.width, source.height)
    val w = source.width * scale
    val h = source.height * scale
    val matrix = Matrix().apply {
        setScale(scale, scale)
        postTranslate((side - w) / 2, (side - h) / 2)
    }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(matrix) }
    }
    val radius = minOf(w, h) * .23f
    Canvas(output).drawRoundRect((side - w) / 2, (side - h) / 2, (side + w) / 2, (side + h) / 2, radius, radius, paint)
    return output
}
