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

internal val shortcuts get() = listOf(tr("复制号码"),tr("快速续期"),tr("更新余额"),tr("编辑"),tr("置顶"),tr("批量管理"))
internal val sorts get() = listOf(tr("到期日期"),tr("持有日期"),tr("运营商"),tr("国家或地区"),tr("最近更新"),tr("自定义排序"))

@Composable
internal fun FilterSheet(value: HomeFilter, close: () -> Unit, apply: (HomeFilter) -> Unit) {
    var f by remember { mutableStateOf(value) }
    var sort by remember { mutableIntStateOf(Options.value.sort) }
    val cards=Repo.cards.filter { it.archived==null }
    val book=Devices.book
    Sheet(true,tr("筛选与排序"),close) {
        Choice(tr("排序"),sorts,sort) { sort=it }
        if(sort==5) Hint(tr("可在编辑卡片中填写排序编号。"))
        fun entries(values: List<String>)=values.filter(String::isNotBlank).distinct().sorted().associateWith { it }
        FilterChoice(tr("国家或地区"),entries(cards.map { it.iso }).mapValues { Dial.country(it.key) },f.region) { f=f.copy(region=it) }
        FilterChoice(tr("运营商"),entries(cards.map { it.carrier }),f.carrier) { f=f.copy(carrier=it) }
        FilterChoice(tr("所属设备"),entries(book.slots.values.map { it.group }),f.group) {
            f=f.copy(group=it,device="",unbound=false)
        }
        val slots=book.slots.filterValues { f.group.isEmpty() || it.group==f.group }
        FilterChoice(tr("设备卡槽"),slots.mapValues { it.value.short },f.device) { f=f.copy(device=it,unbound=false) }
        FilterChoice(tr("绑定服务"),entries(cards.flatMap { it.services.map { pair -> pair.first } }),f.service) { f=f.copy(service=it) }
        FilterChoice(tr("eSIM 载体"),book.carriers.mapValues { it.value.short },f.medium) { f=f.copy(medium=it) }
        FilterChoice(tr("标签"),entries(cards.flatMap { it.tags.tokens() }),f.tag) { f=f.copy(tag=it) }
        SwitchPreference(checked=f.unbound,onCheckedChange={f=f.copy(unbound=it,device="",group="")},title=tr("未关联设备"))
        SwitchPreference(checked=f.insufficient,onCheckedChange={f=f.copy(insufficient=it)},title=tr("余额不足"))
        Buttons(tr("重置"),tr("应用"),{ f=HomeFilter(); sort=0 }) {
            if (sort!=Options.value.sort) Options.set(Options.value.copy(sort=sort))
            apply(f)
        }
    }
}

@Composable
private fun FilterChoice(title: String, items: Map<String,String>, value: String, onPick:(String)->Unit) {
    val keys=listOf("") + items.keys
    Choice(title,listOf(tr("全部"))+items.values,keys.indexOf(value).coerceAtLeast(0)) { onPick(keys[it]) }
}

@Composable
internal fun ShortcutsPage() {
    val ui=LocalUi.current
    ListPage(tr("长按快捷操作"),ui::back) {
        item { Group {
            shortcuts.forEachIndexed { i,s ->
                val opts=Options.value
                SwitchPreference(title=s,checked=i in opts.menu,enabled=opts.menu.size>1 || i !in opts.menu,
                    onCheckedChange={ on -> Options.set(opts.copy(menu=if(on) opts.menu+i else opts.menu-i)) })
            }
        } }
    }
}

@Composable
internal fun CardMenu(target: Card, close: () -> Unit) {
    val ui=LocalUi.current
    val activity=androidx.activity.compose.LocalActivity.current as MainActivity
    var balance by remember { mutableStateOf(false) }
    fun save(c:Card) = Repo.save(c) { if(it) close() else ui.toast(tr("保存失败")) }
    if (balance) { UsageSheet(true,target,close,::save); return }
    Sheet(true,target.listTitle(),close) {
        val menu=Options.value.menu
        if (0 in menu && target.number.isNotBlank()) ArrowPreference(title=tr("复制号码"),onClick={
            fun copy() {
                val clip=android.content.ClipData.newPlainText("mySIM",target.dial+target.number)
                clip.description.extras=android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE",true) }
                activity.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(clip)
                close()
                ui.toast(tr("已复制"))
            }
            if(Protection.allowed("numbers")) copy() else activity.verification.ask(::copy)
        })
        if (1 in menu && target.expiry!=null) QuickRenew(target,target.expiry,::save)
        if (2 in menu) ArrowPreference(title=tr("更新余额"),onClick={ balance=true })
        if (3 in menu) ArrowPreference(title=tr("编辑"),onClick={ close(); ui.open(Route.Edit(target.id)) })
        if (4 in menu) ArrowPreference(title=if(target.pinned) tr("取消置顶") else tr("置顶"),onClick={ save(target.copy(pinned=!target.pinned)) })
        if (5 in menu) ArrowPreference(title=tr("批量管理"),onClick={ close(); ui.open(Route.Batch(target.id)) })
        if (menu.none { it>=2 || it==0 && target.number.isNotEmpty() || it==1 && target.expiry!=null })
            ArrowPreference(title=tr("编辑"),onClick={close(); ui.open(Route.Edit(target.id))})
    }
}

@Composable
internal fun TrashPage() {
    val ui=LocalUi.current
    var selected by remember { mutableStateOf<Removed?>(null) }
    val bin=Repo.library.trash
    ListPage(tr("回收站"),ui::back) {
        item { Hint(if(bin.isEmpty()) tr("回收站为空") else tr("保留 30 天，点按可恢复或永久删除。")) }
        items(bin.sortedByDescending { it.day },key={it.card.id}) { item ->
            Group { ArrowPreference(title=item.card.listTitle(),summary=tr("清理日期 {0}",item.day.plusDays(30)),onClick={selected=item}) }
        }
    }
    selected?.let { item ->
        var purge by remember { mutableStateOf(false) }
        val done:(Boolean)->Unit={ ok -> if(ok) selected=null else ui.toast(tr("保存失败")) }
        if (purge) Confirm(true,tr("永久删除"),item.card.serviceWarning+tr("此操作无法撤销"),tr("永久删除"),{purge=false}) {
            Repo.saveLibrary(Repo.library.copy(trash=bin-item),done)
        } else Sheet(true,item.card.listTitle(),{selected=null}) {
            if(item.card.archived==null && Repo.book.restore(item.card.archiveOn(Repo.today)).needsSetup) Hint(tr("设备已变化，恢复后请重新选择。"))
            if (item.card.accounts.isNotBlank()) Hint(item.card.serviceWarning)
            ArrowPreference(title=tr("恢复"),onClick={Repo.restoreRemoved(item,done)})
            ArrowPreference(title=tr("永久删除"),onClick={purge=true})
        }
    }
}

@Composable
internal fun LinkedCards(key:String, medium:Boolean, close:()->Unit) {
    val ui=LocalUi.current
    val linked=Repo.cards.filter { it.archived==null && (if(medium) it.esimKey else it.deviceKey)==key }
    if (linked.isNotEmpty()) {
        val enabled = linked.count { it.profileActive == true }
        Hint(tr("已记录 {0} 张 · 最近读卡已启用 {1} 张",linked.size,enabled))
        linked.sortedByDescending { it.profileActive == true }.forEach { c -> ArrowPreference(title=c.listTitle(),summary=c.lastRead().ifBlank { tr("未核实启用状态") },onClick={ close();ui.open(Route.Detail(c.id)) }) }
    }
}

@Composable
internal fun DeviceTree() {
    val ui=LocalUi.current
    val book=Repo.book
    ListPage(tr("设备与卡片总览"),ui::back) {
        item { Hint(tr("启用状态来自最近一次读卡，不代表当前实时状态。")) }
        book.slots.values.groupBy { it.group.ifBlank { tr("未分组") } }.forEach { (label,slots) ->
            item { Group(label) {
                slots.forEach { slot ->
                    ArrowPreference(title=slot.label,summary=slot.summary,onClick={ui.open(Route.DeviceSettings(slot.key))})
                    val medium=book.bySlot[slot.key]
                    val physical=Repo.cards.filter { it.archived==null && it.deviceKey==slot.key && it.type==PHYSICAL }
                    if (medium==null && physical.isEmpty()) Hint(tr("未关联设备"))
                    Column(Modifier.padding(start=16.dp)) {
                        physical.forEach { c -> ArrowPreference(title=c.listTitle(),summary=c.lastRead().ifBlank { typeName(PHYSICAL) },
                            onClick={ui.open(Route.Detail(c.id))}) }
                        medium?.let { e ->
                            ArrowPreference(title=e.label,summary=tr("eSIM 载体"),onClick={ui.open(Route.DeviceSettings(e.key))})
                            Column(Modifier.padding(start=16.dp)) { LinkedCards(e.key,true){} }
                        }
                    }
                }
            } }
        }
        book.carriers.values.filter { it.slotKey.isEmpty() }.forEach { e ->
            item { Group {
                ArrowPreference(title=e.label,summary=tr("未绑定"),onClick={ui.open(Route.DeviceSettings(e.key))})
                LinkedCards(e.key,true){}
            } }
        }
        items(Repo.cards.filter { it.archived==null && it.deviceKey.isBlank() && it.esimKey.isBlank() }) { c ->
            Group { ArrowPreference(title=c.title,summary=c.storage.ifBlank { tr("未关联设备") },onClick={ui.open(Route.Detail(c.id))}) }
        }
    }
}
