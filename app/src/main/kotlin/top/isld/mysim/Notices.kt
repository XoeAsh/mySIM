package top.isld.mysim

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import kotlinx.coroutines.*

import java.time.LocalDate
import java.time.temporal.ChronoUnit

internal data class Schedule(val current: LocalDate?, val next: LocalDate?)
internal data class Alert(val key:String,val identity:String,val text:String,val current:LocalDate?,val next:LocalDate?)

internal fun scheduleFor(due:LocalDate, day:LocalDate, offsets:List<Int>, repeatDays:Int): Schedule {
    if (day > due) {
        val late=ChronoUnit.DAYS.between(due,day)
        if (repeatDays<=0) return Schedule(due.takeIf { late==1L },null)
        val node=due.plusDays(late/repeatDays*repeatDays)
        return Schedule(node,node.plusDays(repeatDays.toLong()))
    }
    val dates=(offsets+0).map { due.minusDays(it.toLong()) }
    return Schedule(dates.filter { it<=day }.maxOrNull(),dates.filter { it>day }.minOrNull()
        ?: if (repeatDays > 0) due.plusDays(repeatDays.toLong()) else null)
}

internal data class Dispatch(val date: LocalDate?, val send: Boolean, val keep: Boolean, val mark: String)

// 通知、卡片详情和全局提醒页共用同一套“下一次”判定。
internal fun Alert.dispatch(today: LocalDate, beforeHour: Boolean, saved: String?): Dispatch {
    val same = saved?.substringBefore(":") == identity
    val snooze = if (same) saved.substringAfter("|","").takeIf { it.isNotEmpty() }?.let(LocalDate::parse) else null
    val mark = "$identity:$current"
    val keep = same && (current != null || snooze != null)
    if (snooze != null && snooze > today) return Dispatch(snooze, false, true, mark)
    if ((current == null || mark == saved) && snooze == null) return Dispatch(next, false, keep, mark)
    return if (beforeHour) Dispatch(today, false, keep, mark) else Dispatch(next, true, true, mark)
}

internal fun Card.notices(day:LocalDate): List<Alert> {
    if(archived!=null || Settings.lead<0) return emptyList()
    val opts=Options.value
    val offsets=opts.milestones.ifEmpty { listOf(Settings.lead,minOf(1,Settings.lead)) }
    return buildList {
        fun addDate(d:LocalDate,key:String,title:String) {
            val s=scheduleFor(d,day,offsets,opts.repeatDays)
            add(Alert(key,d.toString(),title+" · "+Card.describe(Due(key,d),day),s.current,s.next))
        }
        if(remind) expiry?.let { addDate(it,"到期",tr("号码")) }
        if(planRemind) planExpiry?.let { addDate(it,"plan",tr("套餐")) }
        if(lowBalance && remind) add(Alert("balance","low",tr("余额不足以支付下一期费用"),LocalDate.MIN,null))
    }
}

internal fun Card.nextNotice(today:LocalDate): String? {
    if (!Reminder.enabled(Repo.context)) return null
    val before = java.time.LocalTime.now().hour < Settings.hour
    val day = notices(today).mapNotNull {
        it.dispatch(today, before, Reminder.last(Repo.context, "$id:${it.key}")).date
    }.minOrNull() ?: return null
    return "$day · %02d:00".format(Settings.hour)
}

@Composable
internal fun NoticePage() {
    val ui=LocalUi.current
    val context=LocalContext.current
    val opts=Options.value
    var raw by remember { mutableStateOf(opts.milestones.joinToString(", ")) }
    var repeat by remember { mutableIntStateOf(opts.repeatDays) }
    val counts=listOf(0,1,3,7)
    var refresh by remember { mutableIntStateOf(0) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { refresh++ }
    ListPage(tr("提醒节点与运行状态"),ui::back) {
        item {
            Group(tr("运行状态")) {
                val enabled=remember(refresh) { Reminder.enabled(context) }
                Info(tr("通知权限"),if (enabled) tr("已开启") else tr("关闭"))
                Info(tr("下次提醒"),Reminder.scheduled(context)?.let { it+" · %02d:00".format(Settings.hour) } ?: tr("暂无"))
                val ignored=remember(refresh) { context.getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName) }
                ArrowPreference(title=tr("电池优化"), summary=if (ignored) tr("已豁免") else tr("提醒可能延迟，点按查看系统设置"),onClick={
                    runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                })
            }
            Hint(tr("用逗号分隔提前天数，最多 20 项，始终包含当天。留空沿用全局提前天数；全局关闭时不提醒。"))
            Field(tr("自定义提前天数"),raw,120) { raw=it }
            Group {
                Choice(tr("过期后重复提醒"),listOf(tr("关闭"),tr("每天"),tr("每 3 天"),tr("每周")),counts.indexOf(repeat)) {repeat=counts[it]}
            }
            TextButton(tr("保存"),{
                val values=raw.tokens().mapNotNull { it.toIntOrNull()?.takeIf { n -> n in 0..365 } }
                if(values.size!=raw.tokens().size || values.size>20) ui.toast(tr("请填写 0 至 365 的整数"))
                else { Options.set(opts.copy(milestones=values.distinct().sortedDescending(),repeatDays=repeat)); ui.back() }
            },Modifier.fillMaxWidth().padding(horizontal=12.dp),colors=ButtonDefaults.textButtonColorsPrimary())
        }
    }
}
