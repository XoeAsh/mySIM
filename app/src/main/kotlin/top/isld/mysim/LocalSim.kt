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

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

internal data class Comparison(val row:SimDetails,val hits:List<ProfileMatch>,val blank:Card) {
    val card = hits.singleOrNull()?.card
    val conflict = hits.size>1 || (card!=null && !hits.single().sameIccid && card.iccid.isNotBlank() && row.iccid.isNotBlank())
    val enabled get() = !conflict && card?.archived==null
    val base get() = card ?: blank
    val diffs get() = differences(base,row.applyTo(base)).toMutableList().apply {
        if (base.profileActive != null && base.profileActive != row.enabled)
            add(tr("最近读卡状态") + " → " + if (row.enabled) tr("已启用") else tr("未启用"))
    }
    val status get() = when {
        conflict -> tr("可能重复")
        card==null -> tr("未录入")
        card.archived!=null -> tr("已归档")
        diffs.isNotEmpty() -> tr("资料有差异")
        else -> tr("已录入")
    }
}

internal fun differences(from:Card,to:Card) = listOf(
    Triple(tr("类型"),from.type,to.type),Triple(tr("运营商"),from.carrier,to.carrier),
    Triple(tr("号码"),from.dial+from.number,to.dial+to.number),Triple("ICCID",from.iccid,to.iccid),
    Triple("EID",from.eid,to.eid),Triple("IMEI",from.imei,to.imei),
    Triple("MCC / MNC",from.networkCode,to.networkCode),Triple("Carrier ID",from.carrierId,to.carrierId),
    Triple(tr("地区"),from.iso,to.iso)
).filter { it.second!=it.third && it.third.isNotBlank() }.map { (field,a,b)->"$field  ${a.ifEmpty { "—" }} → $b" }

internal data class SimChanges(val state:WalletState,val lines:List<String>,val count:Int)

internal fun statusUpdates(rows:List<Comparison>):List<Comparison> {
    val counts=rows.flatMap { it.hits }.groupingBy { it.card.id }.eachCount()
    return rows.filter { it.enabled && it.card != null && counts[it.card.id]==1 }
}

internal fun compareSims(selected:List<Comparison>,local:WalletState,flags:Set<Int>):SimChanges {
    var book=local.devices
    val cards=local.cards.associateBy { it.id }.toMutableMap()
    val touched=mutableSetOf<String>()
    val notes=mutableListOf<String>()
    for (item in selected) {
        val row=item.row
        val base=item.base
        require(item.enabled && touched.add(base.id)) { tr("多条记录指向同一资料，请分别核对") }
        if (item.card==null) require(row.matches(cards.values.toList(), base).isEmpty()) { tr("所选资料中有重复号码或 ICCID") }
        val read=row.applyTo(base)
        val all=item.card==null
        val setDevice=all || 4 in flags
        val plan=if (setDevice) book.planRead(base,row) else null
        if(plan?.patch!=null) book=requireNotNull(plan.patch.apply(book))
        val seed=plan?.card ?: base
        val next=seed.copy(
            carrier=if(all || 0 in flags) read.carrier else base.carrier,
            dial=if(all || 1 in flags) read.dial else base.dial,number=if(all || 1 in flags) read.number else base.number,
            iso=if(all || 1 in flags) read.iso else base.iso,
            iccid=if(all || 2 in flags) read.iccid else base.iccid,
            mcc=if(all || 3 in flags) read.mcc else base.mcc,mnc=if(all || 3 in flags) read.mnc else base.mnc,
            carrierId=if(all || 3 in flags) read.carrierId else base.carrierId,
            profileActive=row.enabled,checkedOn=java.time.LocalDate.now(),modified=System.currentTimeMillis())
        val final=if(setDevice && row.type==PHYSICAL && !validImei(row.imei) && base.type==PHYSICAL) next.selectSlot(book.device(base)) else next
        require(item.card!=null || final.carrier.isNotEmpty() || final.number.isNotEmpty() || final.iccid.isNotEmpty()) { tr("资料缺少可识别字段") }
        cards[final.id]=final
        notes += listOf((if (all) tr("新增") else tr("更新"))+" · "+final.listTitle()) + differences(base,final)
        notes += final.lastRead()
        notes += plan?.notes.orEmpty().filterNot { row.type==PHYSICAL && final.deviceKey.isNotEmpty() && row.imei.isEmpty() }
    }
    val resolved=cards.values.map { book.resolve(it) }
    val related=resolved.filter { it.id !in touched && it!=cards[it.id] }
    if(related.isNotEmpty()) notes += tr("同步更新关联卡片：{0}",related.joinToString("、") { it.listTitle() })
    notes += local.devices.impact(book, local.cards)
    return SimChanges(local.copy(cards=resolved,devices=book),notes.distinct(),selected.size)
}

@Composable
internal fun LocalSimPage() {
    val ui=LocalUi.current
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var data by remember { mutableStateOf(emptyList<SimDetails>()) }
    var reading by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf(emptySet<Int>()) }
    var flags by remember { mutableStateOf((0..3).toSet()) }
    var preview by remember(Repo.revision) { mutableStateOf<SimChanges?>(null) }
    val rows=remember(data,Repo.revision) {
        data.map { r ->
            val draft=Card(type=r.type,start=Repo.today)
            Comparison(r,r.matches(Repo.cards,draft),draft)
        }
    }
    fun read() {
        val root=Settings.rootSim
        reading=true
        scope.launch {
            val result=withContext(Dispatchers.IO) { runCatching {
                if(root) SimReader.readRoot(context) else SimReader.slots(context).mapNotNull { SimReader.read(context,it,Card(start=java.time.LocalDate.now(),type=PHYSICAL)) }
            } }
            reading=false
            chosen=emptySet()
            if ((result.exceptionOrNull() as? RootSimReader.Failure)?.denied == true) Settings.rootSim(false)
            data=result.getOrDefault(emptyList()).sortedWith(compareByDescending<SimDetails>{ it.enabled }.thenBy { it.slot })
            if (data.isEmpty()) ui.toast((result.exceptionOrNull() as? RootSimReader.Failure)?.reason ?: tr("未读取到 SIM 资料，请检查权限"))
        }
    }
    val request=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if(it[Manifest.permission.READ_PHONE_STATE]==true) read() else ui.toast(tr("未授权电话权限，可手动填写"))
    }
    val activeCount = data.count { it.enabled }
    val statusRows=remember(rows) { statusUpdates(rows) }
    val systemDuplicates=remember(data) {
        rows.indices.filter { i ->
            val other=rows.filterIndexed { j,_ -> j!=i }.map { it.row.applyTo(it.blank) }
            rows[i].row.matches(other,rows[i].blank).isNotEmpty()
        }.toSet()
    }
    Secure(true)
    ListPage(tr("本机 SIM 管理"),ui::back,bottom={
        if(chosen.isNotEmpty()) TextButton(tr("核对所选资料 · {0}",chosen.size),{
            runCatching { compareSims(rows.filterIndexed { index,_ -> index in chosen },Repo.snapshot(),flags) }
                .onSuccess { preview=it }.onFailure { ui.toast(it.message ?: tr("请检查输入")) }
        },Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp),colors=ButtonDefaults.textButtonColorsPrimary())
    }) {
        item {
            Group {
                ArrowPreference(title=if(reading) tr("正在读取…") else tr("读取系统 SIM 卡"),
                    summary=if(Settings.rootSim) tr("Root 模式 · 停用记录可能包含已移除的卡") else tr("仅列出系统允许访问的启用卡"),
                    enabled=!reading,onClick={
                        if(Settings.rootSim || context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE)==PackageManager.PERMISSION_GRANTED) read()
                        else request.launch(arrayOf(Manifest.permission.READ_PHONE_STATE,Manifest.permission.READ_PHONE_NUMBERS))
                    })
                if(statusRows.isNotEmpty()) ArrowPreference(title=tr("仅同步启用状态（{0}）",statusRows.size),
                    summary=tr("仅更新唯一匹配的未归档资料，不改变号码或设备绑定。"),enabled=!reading,onClick={
                        runCatching { compareSims(statusRows,Repo.snapshot(),emptySet()) }
                            .onSuccess { preview=it }.onFailure { ui.toast(tr("无法核对所选资料")) }
                    })
                if(rows.isNotEmpty()) ArrowPreference(title=tr("选择全部未录入资料"),onClick={chosen=rows.indices.filter { rows[it].hits.isEmpty() && it !in systemDuplicates }.toSet()})
            }
            if(chosen.any { rows.getOrNull(it)?.card!=null }) Group(tr("更新已有资料的字段")) {
                listOf(tr("运营商"),tr("号码与地区"),"ICCID","MCC / MNC · Carrier ID",tr("卡片类型与设备绑定")).forEachIndexed { i,label->
                    SwitchPreference(title=label,checked=i in flags,onCheckedChange={flags=if(it) flags+i else flags-i})
                }
            }
        }
        items(rows.size) { i ->
            val item=rows[i]
            if(i==0 && activeCount>0) Hint(tr("已启用（{0}）",activeCount))
            if(i==activeCount) {
                Hint(tr("未启用的配置（{0}）",rows.size-activeCount))
                Hint(tr("历史记录可能对应已移除的卡，无法确认配置仍在载体内。"))
            }
            Group {
                SwitchPreference(title=item.row.label,summary=item.row.summary+"\n"+item.status+
                    (if(i in systemDuplicates) " · "+tr("系统内有重复记录") else ""),
                    checked=i in chosen,enabled=item.enabled,onCheckedChange={chosen=if(it) chosen+i else chosen-i})
                item.hits.forEach { hit -> ArrowPreference(title=hit.card.listTitle(),summary=listOfNotNull("ICCID".takeIf {hit.sameIccid},tr("号码").takeIf { hit.samePhone }).joinToString(" · "),onClick={ui.open(Route.Detail(hit.card.id))}) }
                if(item.card!=null && item.diffs.isNotEmpty()) Hint(item.diffs.joinToString("\n"))
            }
        }
    }
    preview?.let { result ->
        Sheet(true,tr("确认更新 {0} 张资料？",result.count),{preview=null}) {
            Hint(result.lines.joinToString("\n"))
            Buttons(tr("取消"),tr("保存"),{preview=null},!Repo.writing) {
                Repo.replace(result.state) { ok ->
                    if(ok) { chosen=emptySet();preview=null }
                    ui.toast(if(ok) tr("已保存") else tr("保存失败"))
                }
            }
        }
    }
}
