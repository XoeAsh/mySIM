package top.isld.mysim

import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.KeyboardType
import top.yukonga.miuix.kmp.preference.ArrowPreference
import java.time.LocalDate
import java.time.temporal.ChronoUnit

private val utilities get() = linkedMapOf(
    "local" to tr("本机 SIM 管理"), "imei" to tr("IMEI 校验"), "cycle" to tr("日期计算器"))
private val manage get() = linkedMapOf("tree" to tr("设备与卡片总览"),"duplicate" to tr("重复资料检查"),
    "missing" to tr("资料完整性检查"))

@Composable
internal fun Toolbox() {
    val ui=LocalUi.current
    Group(tr("卡片工具")) {
        utilities.forEach { (route,title) -> ArrowPreference(title=title,onClick={ui.open(Route.Panel(route))}) }
    }
    Group(tr("资料管理")) {
        manage.forEach { (route,title) -> ArrowPreference(title=title,onClick={ui.open(Route.Panel(route))}) }
    }
}

@Composable
internal fun WalletPanel(route:Route.Panel) {
    val ui = LocalUi.current
    when (val key=route.name) {
        "local" -> RequireAccess("numbers") { LocalSimPage() }
        "tree" -> DeviceTree()
        "duplicate","missing" -> AuditPage(key)
        "trash" -> TrashPage()
        "security" -> SecurityPage()
        "shortcuts" -> ShortcutsPage()
        "notifications" -> NoticePage()
        "widgets" -> WidgetSettings()
        "cycle" -> DateCalculator()
        "imei" -> ImeiTool()
        else -> LaunchedEffect(Unit) { ui.back() }
    }
}

internal fun validCheckDigit(text:String):Boolean = text.length>=2 && text.all { it in '0'..'9' } &&
    text.any { it!='0' } && text.reversed().mapIndexed { i,c ->
        val digit=c-'0'
        if (i%2==0) digit else (digit*2).let { if (it>9) it-9 else it }
    }.sum()%10==0

internal fun daysApart(a: LocalDate, b: LocalDate) = kotlin.math.abs(ChronoUnit.DAYS.between(a,b))

@Composable
private fun DateCalculator() {
    val ui=LocalUi.current
    var start by remember { mutableStateOf(Repo.today) }
    var end by remember { mutableStateOf(Repo.today.plusDays(1)) }
    var unit by remember { mutableIntStateOf(0) }
    var count by remember { mutableStateOf("1") }
    var mode by remember { mutableIntStateOf(0) }
    ListPage(tr("日期计算器"),ui::back) {
        item {
            Group {
                Choice(tr("计算方式"),listOf(tr("推算日期"),tr("相隔天数")),mode) { mode=it }
                DateRow(tr("起算日"),start) { start=it }
                if (mode==0) Choice(tr("单位"),listOf(tr("天"),tr("月"),tr("年")),unit) { unit=it }
                else DateRow(tr("结束日期"),end) { end=it }
            }
            if (mode==0) {
                Field(tr("数量"),count,5,type=KeyboardType.Number) {count=it.filter { c -> c in '0'..'9' }}
                val n=count.toIntOrNull() ?: 0
                val result=Cycle.step(start,when(unit){ 0->n;1-> -n;else -> -12*n })
                if(n>0 && result.year<=9999) Group { CopyInfo(tr("计算结果"),result.toString()) }
            } else {
                Group { CopyInfo(tr("相隔天数"),tr("{0} 天",daysApart(start,end))) }
                Hint(tr("不含起算日，同一天相隔 0 天。"))
            }
        }
    }
}

@Composable
private fun ImeiTool() {
    val ui=LocalUi.current
    var input by remember { mutableStateOf("") }
    ListPage(tr("IMEI 校验"),ui::back) {
        item {
            ImeiImport { input=it }
            Field("IMEI",input,48,type=KeyboardType.Number) { input=it }
            val text=input.filterNot { it.isWhitespace() || it=='-' }
            if(text.isNotBlank()) Group {
                Info(tr("校验结果"),if(validImei(text)&&validCheckDigit(text)) tr("校验通过") else tr("格式或校验位有误"))
                if(validImei(text)) {
                    CopyInfo("TAC",text.take(8))
                    Repo.book.byImei[text]?.let { Info(tr("设备卡槽"),Repo.book.label(it)) }
                }
            }
        }
    }
}

@Composable
private fun AuditPage(key:String) {
    val ui=LocalUi.current
    val pairs=remember(Repo.cards,key) {
        val all=Repo.cards
        val iccids=all.groupingBy { simKey(it.iccid) }.eachCount()
        val numbers=all.groupBy { it.phoneKey()?.second }
        all.mapNotNull { c ->
            val hints=buildList {
                if(key=="duplicate") {
                    if(c.iccid.isNotBlank() && iccids.getValue(simKey(c.iccid))>1) add("ICCID")
                    val phone=c.phoneKey()
                    if(phone!=null && numbers[phone.second].orEmpty().any { other ->
                        other.id!=c.id && (other.phoneKey()?.first.isNullOrEmpty() || phone.first.isEmpty() || other.phoneKey()?.first==phone.first)
                    }) add(tr("号码"))
                } else if(c.archived==null) {
                    if(c.carrier.isBlank()) add(tr("运营商"))
                    if(c.number.isBlank()) add(tr("号码"))
                    if(c.iccid.isBlank()) add("ICCID")
                    if(c.expiry==null) add(tr("未设到期日，长期有效可忽略"))
                    if(c.type==ESIM && c.eid.isBlank()) add("EID")
                    if(c.deviceKey.isBlank() && c.storage.isBlank()) add(tr("设备卡槽"))
                }
            }
            if(hints.isEmpty()) null else c to hints.joinToString(" · ")
        }
    }
    ListPage(manage.getValue(key),ui::back) {
        item { Hint(tr("共 {0} 条",pairs.size)) }
        items(pairs) { (c,desc)-> Group {
            ArrowPreference(title=c.listTitle(),summary=desc+" · "+c.status(Repo.today),onClick={ui.open(Route.Detail(c.id))})
        } }
    }
}
