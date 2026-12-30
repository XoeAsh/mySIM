package top.isld.mysim

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.preference.ArrowPreference

/** Entire mapping is validated before moving any slot or carrier. */
internal class DeviceMerge(val book: DeviceBook, val moves: Map<String, Slot>) {
    fun relink(c: Card): Card {
        if (c.archived != null) return c
        if (c.type == PHYSICAL) moves[c.deviceKey]?.let { return c.selectSlot(it) }
        return book.resolve(c)
    }
}

internal fun DeviceBook.combine(source: Handset, target: Handset, positions: List<Int>): DeviceMerge {
    require(source.key != target.key && handsets[source.key] == source && handsets[target.key] == target)
    require(positions.size == source.slots.size && positions.distinct().size == positions.size)
    require(positions.all { it in 0..7 })
    val result = target.slots.toMutableList()
    while (result.size <= positions.max()) result.add(Slot())
    val links = mutableMapOf<String, Slot>()
    val media = carriers.toMutableMap()
    for ((index, slot) in source.slots.withIndex()) {
        val pos = positions[index]
        val previous = target.slots.getOrNull(pos)
        val saved = previous?.copy(imei = slot.imei.ifBlank { previous.imei }) ?: slot
        result[pos] = saved
        links[slot.key] = saved
        val incoming = bySlot[slot.key] ?: continue
        previous?.let { bySlot[it.key] }?.let { media[it.key] = it.copy(slotKey = "") }
        media[incoming.key] = incoming.copy(slotKey = saved.key)
    }
    val phone = target.copy(slots = result)
    return DeviceMerge(DeviceBook(handsets - source.key + (phone.key to phone), media), links)
}

@Composable
internal fun MergeSheet(source: Handset, close: () -> Unit) {
    val ui = LocalUi.current
    val book = Devices.book
    var target by remember(source, book) { mutableStateOf<Handset?>(null) }
    var selected by remember(source, book) { mutableStateOf(emptyList<Int>()) }
    var confirm by remember { mutableIntStateOf(-1) }
    val dest = target
    val current = source.slots.getOrNull(selected.size)
    fun back() {
        confirm = -1
        when {
            selected.isNotEmpty() -> selected = selected.dropLast(1)
            dest != null -> target = null
            else -> close()
        }
    }
    fun conflict(i: Int): String {
        val original = dest?.slots?.getOrNull(i) ?: return ""
        if (current == null) return ""
        return buildList {
            if (original.imei.isNotEmpty() && current.imei.isNotEmpty()) {
                add("IMEI " + original.imei + " → " + current.imei)
                add(tr("目标卡槽原有关联资料将使用新的 IMEI。"))
            }
            val previous = book.bySlot[original.key]
            val incoming = book.bySlot[current.key]
            if (previous != null && incoming != null)
                add(tr("将解绑载体「{0}」，改为绑定「{1}」。", previous.short, incoming.short))
        }.joinToString("\n")
    }
    Sheet(true, tr("合并设备"), ::back) {
        when {
            dest == null -> {
                Hint(tr("将「{0}」合并到哪台设备？", source.name))
                book.handsets.values.filter { it.key != source.key }.forEach { h ->
                    ArrowPreference(title = h.name, summary = h.slots.joinToString("\n") { book.short(it) },
                        onClick = { target = h })
                }
            }
            current != null -> {
                Hint(tr("为 {0} 选择目标卡槽", source.label(current)) + "\n" + current.summary)
                repeat(8) { i ->
                    val old = dest.slots.getOrNull(i)
                    ArrowPreference(title = dest.name + " " + slotTitle(i, dest.simZero),
                        summary = when {
                            i in selected -> tr("已分配")
                            old == null -> tr("自动补齐至此卡槽")
                            else -> old.summary + book.bySlot[old.key]?.let { " · " + it.short }.orEmpty()
                        }, enabled = i !in selected, onClick = {
                            if (conflict(i).isNotEmpty()) confirm = i else selected = selected + i
                        })
                }
                TextButton(tr("上一步"), ::back, Modifier.fillMaxWidth())
            }
            else -> {
                val plan = remember(book, source, dest, selected) { book.combine(source, dest, selected) }
                source.slots.forEachIndexed { i, slot ->
                    val saved = plan.moves.getValue(slot.key)
                    Hint(source.label(slot) + " → " + plan.book.label(saved) + "\n" + saved.summary)
                }
                Hint(tr("合并后保留「{0}」，移除「{1}」。归档资料保持不变。", dest.name, source.name))
                Buttons(tr("上一步"), tr("确认合并"), ::back, !Repo.writing) {
                    Repo.mergeDevices(book, plan) { ok ->
                        if (ok) {
                            if (Devices.localKey == source.key)
                                Settings.prefs.edit().putString("local_handset", dest.key).apply()
                            close()
                            ui.toast(tr("已合并"))
                        } else ui.toast(tr("保存失败，请检查资料与存储空间"))
                    }
                }
            }
        }
        TextButton(tr("取消"), close, Modifier.fillMaxWidth())
    }
    val pending = confirm
    if (pending >= 0) Confirm(true, tr("确认覆盖？"), conflict(pending), tr("覆盖"), { confirm = -1 }) {
        selected = selected + pending
    }
}
