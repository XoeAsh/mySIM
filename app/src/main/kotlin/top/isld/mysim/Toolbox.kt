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

import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import java.time.LocalDate

private val utilities get() = linkedMapOf(
    "local" to tr("本机 SIM 管理"), "activation" to tr("eSIM 二维码工具"),
    "phone" to tr("号码格式转换"),"iccid" to tr("ICCID 解析"),"imei" to tr("IMEI 校验"),
    "network" to tr("MCC / MNC 查询"),"cycle" to tr("续期日期计算器"))
private val manage get() = linkedMapOf("tree" to tr("设备与卡片总览"),"duplicate" to tr("重复资料检查"),
    "missing" to tr("资料完整性检查"),"operators" to tr("运营商资料库"),"widgets" to tr("小组件设置"))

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
    when (val key=route.name) {
        "local" -> RequireAccess("numbers") { LocalSimPage() }
        "activation" -> RequireAccess("activation") { CodeTool() }
        "tree" -> DeviceTree()
        "duplicate","missing" -> AuditPage(key)
        "operators" -> OperatorPage()
        "trash" -> TrashPage()
        "security" -> SecurityPage()
        "shortcuts" -> ShortcutsPage()
        "notifications" -> NoticePage()
        "widgets" -> WidgetSettings()
        else -> SimpleTool(key)
    }
}

internal fun validCheckDigit(text:String):Boolean = text.length>=2 && text.all { it in '0'..'9' } &&
    text.any { it!='0' } && text.reversed().mapIndexed { i,c ->
        val digit=c-'0'
        if (i%2==0) digit else (digit*2).let { if (it>9) it-9 else it }
    }.sum()%10==0

private fun directory(file: String): Map<String,String> =
    checkNotNull(Dial::class.java.getResourceAsStream("/$file.tsv")).bufferedReader().useLines { lines ->
        lines.filterNot { it.startsWith('#') || it.isBlank() }.associate { it.substringBefore('\t') to it.substringAfter('\t') }
    }

internal val mccRegions by lazy { directory("mcc") }
internal val networkDirectory by lazy { (directory("networks") + directory("carriers")).toSortedMap() }
private val issuerDirectory by lazy { directory("issuers") }
internal fun issuerFor(raw: String): Pair<String,String>? {
    val digits = simKey(raw)
    if (!digits.startsWith("89") || !digits.all { it in '0'..'9' }) return null
    for (length in minOf(10,digits.length) downTo 5) {
        val key = digits.take(length)
        issuerDirectory[key]?.let { return key to it }
    }
    return null
}

internal fun networkMatches(query: String): List<Pair<String,String>> {
    val q = query.filterNot { it.isWhitespace() || it == '/' || it == '-' }
    val regions = mccRegions.mapValues { (_, iso) -> Dial.country(iso) }
    return networkDirectory.mapNotNull { (code, name) ->
        val mcc = code.take(3)
        val country = regions[mcc].orEmpty()
        if (code.startsWith(q) || name.contains(query.trim(),true) || country.contains(query.trim(),true)
            || mccRegions[mcc].equals(q,true)) code to listOf(country,name).filter(String::isNotEmpty).joinToString(" · ")
        else null
    }
}

@Composable
private fun SimpleTool(key:String) {
    val ui=LocalUi.current
    val title=utilities.getValue(key)
    var input by remember { mutableStateOf("") }
    var prefix by remember { mutableStateOf("") }
    var day by remember { mutableStateOf(Repo.today) }
    var unit by remember { mutableIntStateOf(0) }
    var count by remember { mutableStateOf("1") }
    val text=input.filterNot { it.isWhitespace() || it=='-' || it=='(' || it==')' }
    ListPage(title,ui::back) {
        if(key=="cycle") item {
            Group {
                DateRow(tr("起算日"),day) {day=it}
                Choice(tr("单位"),listOf(tr("天"),tr("月"),tr("年")),unit) { unit=it }
            }
            Field(tr("数量"),count,5,type=KeyboardType.Number) {count=it}
            val n=count.toIntOrNull() ?: 0
            val result=runCatching { Cycle.step(day,when(unit){ 0->n;1-> -n;else -> -12*n }) }.getOrNull()
            if(n>0 && result!=null && result.year<=9999) Group { CopyInfo(tr("到期日期"),result.toString()) }
        } else item {
            if(key=="imei") ImeiImport { input=it }
            if(key=="phone") Field(tr("国际区号 · 本地号码适用"),prefix,5,type=KeyboardType.Phone){prefix=it}
            Field(when(key){"phone"->tr("号码");"network"->"MCC / MNC";else->key.uppercase()},input,48,
                type=if(key=="phone") KeyboardType.Phone else KeyboardType.Text) {input=it}
            if(text.isNotBlank()) when(key) {
                "network" -> {
                    val matches=remember(input,Language.option) { networkMatches(input) }
                    val region=mccRegions[text.take(3)]
                    if(region!=null) Group { Info(tr("国家或地区"),Dial.country(region)) }
                    Hint(tr("离线名称来自 Android 运营商与 APN 表，可能包含历史名称和共享网络。"))
                    if(matches.isEmpty()) Hint(tr("没有匹配项"))
                    var limit by remember(input) { mutableIntStateOf(30) }
                    Group { matches.take(limit).forEach { (code,name)-> Info(code.take(3)+" / "+code.drop(3),name) } }
                    if(matches.size>limit) TextButton(tr("显示更多"),{limit+=30},sheetField)
                }
                "imei" -> Group {
                    Info(tr("校验结果"),if(validImei(text)&&validCheckDigit(text)) tr("校验通过") else tr("格式或校验位有误"))
                    if(validImei(text)) {
                        CopyInfo("TAC",text.take(8))
                        Repo.book.byImei[text]?.let { Info(tr("设备卡槽"),it.short) }
                    }
                }
                "iccid" -> Group {
                    val clean=simKey(text)
                    val dial=if(clean.startsWith("89")) Dial.split("+"+clean.drop(2))?.first else null
                    Info(tr("校验结果"),if(clean.startsWith("89") && clean.length in 15..22 && validCheckDigit(clean)) tr("校验通过") else tr("格式或校验位有误"))
                    CopyInfo("ICCID",clean)
                    val issuer = issuerFor(clean)
                    if (issuer!=null) {
                        CopyInfo("IIN",issuer.first)
                        Info(tr("登记发行方"),issuer.second)
                        Hint(tr("发行方为历史登记资料，实际运营商品牌可能不同。"))
                    } else Info(tr("登记发行方"),tr("没有匹配项"))
                    Info(tr("可能的发行地区"),dial?.let { Dial.countries(it).joinToString("、") { iso -> Dial.country(iso) } })
                    Info(tr("已录入运营商"),Repo.cards.filter { simKey(it.iccid)==clean }.joinToString("、") { it.carrier })
                }
                else -> {
                    val value=if(text.startsWith("00")) "+"+text.drop(2) else text
                    val parts=if(value.startsWith("+")) Dial.split(value) else Dial.normalize(prefix) to value
                    if(parts==null || Dial.countries(parts.first).isEmpty() || !parts.second.all(Char::isDigit)) Hint(tr("请检查号码及国际区号"))
                    else Group {
                        CopyInfo(tr("国际号码"),parts.first+parts.second)
                        CopyInfo(tr("本地号码"),parts.second)
                        CopyInfo(tr("区号"),parts.first)
                        Info(tr("国家或地区"),Dial.countries(parts.first).joinToString("、") { Dial.country(it) })
                    }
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

@Composable
private fun CodeTool() {
    val ui=LocalUi.current
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var raw by remember { mutableStateOf("") }
    var results by remember { mutableStateOf(emptyList<Activation>()) }
    var working by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    val camera=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){scanning=it}
    val images=rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if(uris.isNotEmpty()) scope.launch {
            working=true
            results=withContext(Dispatchers.IO) { uris.take(30).flatMap { uri ->
                runCatching { Images.activationList(Images.read(context,uri)) }.getOrDefault(emptyList())
            }.distinct() }
            raw=results.firstOrNull()?.code().orEmpty()
            working=false
            if(results.isEmpty()) ui.toast(tr("没有识别到二维码，请换一张清晰的图片"))
        }
    }
    val code=remember(raw) { runCatching { Activation.parse(raw) }.getOrNull() }
    ListPage(tr("eSIM 二维码工具"),ui::back) {
        item {
            Group {
                ArrowPreference(title=tr("扫描二维码"),onClick={if(scanning) scanning=false else camera.launch(android.Manifest.permission.CAMERA)})
                ArrowPreference(title=tr("批量识别图片"),summary=if(working) tr("处理中…") else tr("支持单图多码，最多 30 张图片"),enabled=!working,onClick={images.launch(arrayOf("image/*"))})
            }
            if(scanning) CameraCode(false) { text ->
                runCatching { raw=Activation.parse(text).code();scanning=false }.isSuccess
            }
            Field(tr("激活码"),raw,700,multiline=true) { raw=it }
            if(code!=null) Group {
                val image=remember(code) { Images.qr(code.code()).asImageBitmap() }
                Image(image,tr("激活二维码"),Modifier.fillMaxWidth().heightIn(max=300.dp))
                CopyInfo("SM-DP+",code.host)
                CopyInfo("LPA",code.code())
                ArrowPreference(title=tr("新建 eSIM 资料"),onClick={ui.toolActivation=code;ui.open(Route.Edit(""))})
            } else if(raw.isNotBlank()) Hint(tr("不是支持的 eSIM 激活码"))
        }
        items(results.size) { i ->
            val a=results[i]
            Group { ArrowPreference(title="${i+1} · "+a.host,summary="••••"+a.token.takeLast(4),onClick={raw=a.code()}) }
        }
    }
}
