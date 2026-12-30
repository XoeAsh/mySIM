package top.isld.mysim

import kotlinx.serialization.Serializable

/** 草稿只保存本次读卡涉及的记录。保存前若同一记录已被修改，要求重新核对。 */
@Serializable
internal data class DevicePatch(
    val oldHandsets: List<Handset>, val oldCarriers: List<EsimCarrier>,
    val handsets: List<Handset>, val carriers: List<EsimCarrier>,
) {
    fun apply(book: DeviceBook): DeviceBook? {
        if (handsets.any { h -> book.handsets[h.key] != oldHandsets.find { it.key == h.key } } ||
            carriers.any { e -> book.carriers[e.key] != oldCarriers.find { it.key == e.key } }) return null
        return runCatching {
            DeviceBook(book.handsets + handsets.associateBy { it.key }, book.carriers + carriers.associateBy { it.key })
        }.getOrNull()
    }

    companion object {
        fun between(a: DeviceBook, b: DeviceBook): DevicePatch? {
            val changed = b.carriers.values.filter { a.carriers[it.key] != it }
            val keys = changed.flatMap { listOf(it.slotKey, a.carriers[it.key]?.slotKey) }.toSet()
            val phones = b.handsets.values.filter { h -> a.handsets[h.key] != h || h.slots.any { it.key in keys } }
            val carriers = (changed + phones.flatMap { h -> h.slots.mapNotNull { b.bySlot[it.key] } }).distinctBy { it.key }
            if (phones.isEmpty() && carriers.isEmpty()) return null
            return DevicePatch(phones.mapNotNull { a.handsets[it.key] }, carriers.mapNotNull { a.carriers[it.key] }, phones, carriers)
        }
    }
}

internal class ReadPlan(val card: Card, val patch: DevicePatch?, val notes: List<String>)

internal fun DeviceBook.planRead(c: Card, row: SimDetails, localKey: String? = null): ReadPlan {
    if (!managed) {
        val read = row.applyTo(c).detachDevice()
        return ReadPlan(read.copy(imei = row.imei.ifBlank { c.imei }), null, emptyList())
    }
    var next = this
    val notes = mutableListOf<String>()
    // 再次读卡以已保存设备库为准，不能沿用上一次尚未保存的临时载体。
    val source = if (c.esimKey.isNotEmpty() && c.esimKey !in carriers) c.copy(eid = "", esimKey = "") else c
    val raw = row.applyTo(source)
    if (row.eid.isNotBlank() && !validEidChecksum(row.eid)) notes += tr("系统返回的 EID 校验未通过，请核对。")
    val current = carrier(source)
    val eid = row.eid.takeIf { row.type == ESIM && it.isNotBlank() && (it in byEid || validEid(it)) }
    val imei = row.imei.takeIf { row.enabled && it.isNotBlank() && (it in byImei || validImei(it)) }
    var e = if (row.type == ESIM) current else null
    if (eid != null) {
        val known = byEid[eid]
        e = when {
            known != null -> known.also { notes += tr("匹配 eSIM 载体「{0}」", it.short) }
            current != null && current.eid.isEmpty() -> current.copy(eid = eid).also {
                notes += tr("为 eSIM 载体「{0}」补填 EID {1}", it.label, eid)
            }
            else -> EsimCarrier(eid).also { notes += tr("新增 eSIM 载体「{0}」，EID {1}", it.label, eid) }
        }
        next = next.put(e)
    }
    val emptySlot = listOfNotNull(device(source), slots[e?.slotKey]).firstOrNull { it.imei.isEmpty() }
    val s = if (imei == null) null else {
        val known = byImei[imei]
        val local = handsets[localKey]
        val indexed = local?.slots?.getOrNull(row.slot)
        val blank = emptySlot ?: indexed?.takeIf { it.imei.isEmpty() }
        when {
            known != null -> known.also { notes += tr("匹配设备卡槽「{0}」", short(it)) }
            blank != null -> blank.copy(imei = imei).also {
                next = next.put(it)
                notes += tr("为设备卡槽「{0}」补填 IMEI {1}", label(it), imei)
            }
            else -> Slot(imei).also { added ->
                // 仅为本机自动创建的设备扩展槽位，不能用系统槽号猜测其他设备。
                next = if (localKey != null && row.slot in 0..7 && indexed == null) {
                    val all = List(row.slot + 1) { i ->
                        if (i == row.slot) added else local?.slots?.getOrNull(i) ?: Slot()
                    }
                    next.put(local?.copy(slots = all) ?: Handset(tr("未命名设备"), all, key = localKey))
                } else next.put(added)
                notes += tr("新增设备卡槽「{0}」，IMEI {1}", next.label(added), imei)
            }
        }
    }
    if (eid != null && e != null && s != null) {
        if (e.slotKey == s.key) notes += tr("绑定一致，无需换绑")
        else {
            val old = slots[e.slotKey]
            if (old != null) notes += tr("解除「{0}」与卡槽「{1}」的绑定", e.short, short(old))
            val displaced = bySlot[s.key]
            if (displaced != null) notes += tr("解除「{0}」与卡槽「{1}」的绑定", displaced.short, next.short(s))
            notes += tr("绑定「{0}」到卡槽「{1}」", e.short, next.short(s))
            next = next.put(e.copy(slotKey = s.key))
        }
    } else if (row.type == ESIM) {
        notes += tr("未同时读到 EID 和 IMEI，保留已有绑定，不自动换绑。")
    }
    val card = if (row.type == ESIM) next.resolve(if (e == null) raw else raw.selectCarrier(e))
        else raw.selectSlot(s)
    if (row.type == PHYSICAL && s == null && device(c) != null) notes += tr("未读到 IMEI，此卡将不关联卡槽。")
    return ReadPlan(card, DevicePatch.between(this, next), notes)
}
