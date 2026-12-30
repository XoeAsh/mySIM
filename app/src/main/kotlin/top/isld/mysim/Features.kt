package top.isld.mysim

import androidx.compose.runtime.*
import top.yukonga.miuix.kmp.preference.SwitchPreference

internal class ModePlan(val initial: WalletState, val state: WalletState, val conflicts: List<String> = emptyList())

internal fun DeviceBook.manual(c: Card): Card {
    if (!managed || c.archived != null) return c.detachDevice()
    val resolved = resolve(c)
    return resolved.detachDevice().copy(
        manualDevice = owner[resolved.deviceKey]?.name.orEmpty(),
        manualMedium = carrier(resolved)?.label.orEmpty(),
    )
}

/** Use identifiers across the entire wallet before choosing any one-to-one links. */
internal fun WalletState.switchManagement(): ModePlan {
    if (devices.managed) {
        val manual = copy(cards = cards.map(devices::manual), devices = devices.copy(managed = false),
            library = library.copy(trash = library.trash.map { it.copy(card = devices.manual(it.card)) }))
        return ModePlan(this, manual)
    }
    val active = cards.filter { it.archived == null }
    val phones = devices.handsets.toMutableMap()
    val media = devices.carriers.toMutableMap()
    val imeis = devices.byImei.toMutableMap()
    val eids = devices.byEid.toMutableMap()
    val selected = mutableMapOf<String, Slot>()
    val carriers = mutableMapOf<String, EsimCarrier>()
    val unnamed = tr("未命名设备")
    val byName = devices.handsets.values.groupBy { it.name }
    val byMedium = devices.carriers.values.groupBy { it.label }
    for (c in active) {
        if (c.imei.isNotBlank() || c.manualDevice.isNotBlank()) {
            val former = if (c.type == ESIM) devices.slots[devices.byEid[c.eid]?.slotKey] else null
            val slot = if (c.imei.isNotBlank()) imeis[c.imei] else
                former?.takeIf { it.imei.isEmpty() && devices.owner[it.key]?.name == c.manualDevice }
                    ?: byName[c.manualDevice]?.singleOrNull()?.slots?.singleOrNull { it.imei.isEmpty() }
            selected[c.id] = slot ?: Slot(c.imei).also { s ->
                val phone = Handset(c.manualDevice.trim().ifBlank { unnamed }, listOf(s))
                phones[phone.key] = phone
                if (c.imei.isNotEmpty()) imeis[c.imei] = s
            }
        }
        if (c.type != ESIM || (c.eid.isBlank() && c.manualMedium.isBlank() && c.id !in selected)) continue
        val known = if (c.eid.isNotBlank()) eids[c.eid] else
            byMedium[c.manualMedium]?.singleOrNull { it.eid.isBlank() }
        carriers[c.id] = known ?: EsimCarrier(c.eid, c.manualMedium.trim().ifBlank { unnamed }).also { e ->
            media[e.key] = e
            if (e.eid.isNotEmpty()) eids[e.eid] = e
        }
    }
    val conflicts = mutableListOf<String>()
    val claims = mutableMapOf<String, String>()
    val occupied = mutableMapOf<String, String>()
    // Prefer an existing exact pair when two active profiles disagree.
    active.sortedByDescending { c -> carriers[c.id]?.slotKey == selected[c.id]?.key }.forEach { c ->
        val e = carriers[c.id] ?: return@forEach
        val s = selected[c.id] ?: return@forEach
        if ((claims[e.key] ?: s.key) != s.key || (occupied[s.key] ?: e.key) != e.key) {
            conflicts += c.listTitle()
        } else {
            claims[e.key] = s.key
            occupied[s.key] = e.key
        }
    }
    val linked = media.mapValues { (key,e) ->
        val slot = claims[key] ?: e.slotKey.takeUnless { it in occupied }.orEmpty()
        e.copy(slotKey = slot)
    }
    val book = DeviceBook(phones, linked)
    val result = cards.map { c ->
        if (c.archived != null) c else {
            val clean = c.detachDevice().copy(manualMedium = "", manualDevice = "")
            if (c.type == ESIM) book.resolve(clean.selectCarrier(linked[carriers[c.id]?.key]))
            else clean.selectSlot(selected[c.id])
        }
    }
    return ModePlan(this, copy(cards = result, devices = book), conflicts)
}

@Composable
internal fun FeaturePage() {
    val ui = LocalUi.current
    val lib = Repo.library
    var pending by remember { mutableStateOf<Library?>(null) }
    var linking by remember { mutableStateOf<ModePlan?>(null) }
    val ready = Repo.canSync && !Repo.writing
    fun done(ok: Boolean) { ui.toast(if (ok) tr("已更新") else tr("保存失败")) }
    fun change(next: Library) {
        val clean = next.fresh(Repo.today)
        if (clean.trash.size < lib.trash.size) pending = clean else Repo.saveLibrary(clean, ::done)
    }
    ListPage(tr("功能开关"), ui::back) {
        item {
            Group {
                SwitchPreference(title = tr("回收站"), checked = lib.recycle, enabled = ready,
                    summary = if (lib.recycle) null else tr("删除卡片后立即永久删除。"),
                    onCheckedChange = { change(lib.copy(recycle = it)) })
                if (lib.recycle) Choice(tr("保留时间"), listOf(tr("7 天"), tr("30 天")),
                    if (lib.days == 7) 0 else 1, enabled = ready) {
                    change(lib.copy(days = if (it == 0) 7 else 30))
                }
            }
            Group {
                SwitchPreference(title = tr("设备管理"), checked = Repo.book.managed, enabled = ready,
                    summary = tr("关闭后保留设备库，将设备信息复制到各卡片，之后可独立编辑。"),
                    onCheckedChange = { linking = Repo.snapshot().switchManagement() })
            }
        }
    }
    pending?.let { next ->
        Confirm(true, if (next.recycle) tr("缩短保留时间？") else tr("关闭并清空回收站？"),
            tr("将永久删除回收站中的 {0} 张卡片及其流水和保密资料，无法恢复。", lib.trash.size - next.trash.size),
            tr("永久删除"), { pending = null }) {
            Repo.saveLibrary(lib.copy(days = next.days, recycle = next.recycle).fresh(Repo.today), ::done)
        }
    }
    linking?.let { plan ->
        val book = plan.state.devices
        val info = if (book.managed) buildList {
            add(tr("重新匹配 IMEI 和 EID，新增 {0} 台设备、{1} 个载体。", book.handsets.size - Repo.book.handsets.size,
                book.carriers.size - Repo.book.carriers.size))
            if (plan.conflicts.isNotEmpty()) add(tr("以下资料的绑定冲突，将按载体统一关联，其他设备保留在库中。可取消并修改编号。"))
            addAll(plan.conflicts)
            cardsChanged(plan).forEach { add(it) }
        } else listOf(tr("关闭后保留设备库，将设备信息复制到各卡片，之后可独立编辑。"))
        Sheet(true, if (book.managed) tr("开启设备管理？") else tr("关闭设备管理？"), { linking = null }) {
            info.forEach { Hint(it) }
            Buttons(tr("取消"), tr("确认"), { linking = null }, ready) {
                Repo.applyDeviceMode(plan) { ok -> linking = null; done(ok) }
            }
        }
    }
}

private fun cardsChanged(plan: ModePlan) = plan.state.cards.mapIndexedNotNull { index, c ->
    val previous = plan.initial.cards[index]
    if (c.archived != null || c.imei == previous.imei && c.eid == previous.eid) null
    else c.listTitle() + " · IMEI " + previous.imei.ifBlank { "—" } + " → " + c.imei.ifBlank { "—" }
}
