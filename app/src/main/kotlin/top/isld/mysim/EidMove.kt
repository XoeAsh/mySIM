package top.isld.mysim

import androidx.compose.runtime.*
import java.util.UUID
import top.yukonga.miuix.kmp.preference.ArrowPreference

/** 选择设备不会反填 EID。仅本机创建的无号设备需要额外的关联键。 */
internal fun Card.selectDevice(device: Device?) = copy(
    imei = device?.imei.orEmpty(),
    deviceKey = device?.key?.takeIf { it.startsWith("local:") }.orEmpty(),
)

internal class EidMove(val eid: String, val imei: String, val token: String = UUID.randomUUID().toString()) {
    init { require(validEid(eid) && validImei(imei)) }
    fun applies(card: Card) = card.type == ESIM && card.eid.trim() == eid
    fun applyTo(cards: List<Card>) = cards.map { if (applies(it)) it.copy(imei = imei, deviceKey = "") else it }
}

@Composable
internal fun MigrateEid(initial: String? = null) {
    val ui = LocalUi.current
    val book = Devices.book
    val cards = Repo.cards
    val sources = remember(book, cards) {
        (book.entries.values.map { it.eid } + cards.filter { it.type == ESIM }.map { it.eid.trim() })
            .filter(::validEid).distinct()
    }
    var chooseSource by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<String?>(null) }
    var confirmation by remember { mutableStateOf<EidMove?>(null) }
    ArrowPreference(title = tr("迁移 EID"), enabled = !Repo.writing, onClick = {
        when {
            !Repo.canSync -> ui.toast(tr("请先检查卡片数据再同步"))
            sources.isEmpty() -> ui.toast(tr("暂无可迁移的 EID"))
            initial != null -> selected = initial
            else -> chooseSource = true
        }
    })
    Sheet(chooseSource, tr("选择要迁移的 EID"), { chooseSource = false }) {
        sources.forEach { eid ->
            val source = book.source(eid)
            ArrowPreference(title = source?.label ?: tr("未绑定设备"), summary = eid, onClick = {
                chooseSource = false
                selected = eid
            })
        }
    }
    Sheet(selected != null, tr("选择目标设备"), { selected = null }) {
        val eid = selected.orEmpty()
        val targets = book.entries.values.filter { validImei(it.imei) && it.eid.isEmpty() }
        Hint(tr("仅可迁移到已填写 IMEI 且未绑定其他 EID 的设备。"))
        if (targets.isEmpty()) ArrowPreference(title = tr("请先添加可用设备"),
            onClick = { selected = null; ui.open(Route.Devices) })
        targets.forEach { target ->
            ArrowPreference(title = target.label, summary = "IMEI ${target.imei}", onClick = {
                if (validEid(eid)) confirmation = EidMove(eid, target.imei)
                selected = null
            })
        }
    }
    val move = confirmation
    if (move != null) {
        val source = book.source(move.eid)
        val from = source?.let { it.label + if (it.imei.isEmpty()) "" else " ····${it.imei.takeLast(4)}" }
            ?: tr("未绑定设备")
        val target = book.byImei[move.imei]
        val to = target?.let { "${it.label} ····${it.imei.takeLast(4)}" }.orEmpty()
        val affected = cards.filter(move::applies)
        val summary = "EID ····${move.eid.takeLast(8)}\n$from → $to\n\n" +
            tr("将更新 {0} 条 eSIM 资料的设备和 IMEI，其中 {1} 条已归档。实体卡不变。此操作只修改 mySIM 记录。", affected.size, affected.count { it.archived != null })
        Confirm(true, tr("确认迁移 EID？"), summary, tr("迁移"), { confirmation = null }) {
            Repo.migrate(move) { ok ->
                ui.toast(if (ok) tr("已迁移 EID，更新了 {0} 条资料", affected.size) else tr("迁移失败，请检查设备绑定和存储空间"))
            }
        }
    }
}
