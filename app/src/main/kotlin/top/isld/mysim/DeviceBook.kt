package top.isld.mysim

import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

private fun localKey() = "local:" + UUID.randomUUID()

@Serializable
internal data class Slot(val imei: String = "", val name: String = "", val key: String = localKey(), val group: String = "") {
    val label get() = name.ifBlank { tr("未命名设备") }
    val summary get() = if (imei.isBlank()) tr("未填写 IMEI") else "IMEI $imei"
    val short get() = (if (group.isBlank()) label else "$group · $label") + if (imei.isEmpty()) "" else " ····" + imei.takeLast(4)
    override fun toString() = "Slot(redacted)"
}

@Serializable
internal data class EsimCarrier(
    val eid: String = "", val name: String = "", val slotKey: String = "", val key: String = localKey(),
) {
    val label get() = name.ifBlank { tr("未命名设备") }
    val summary get() = if (eid.isBlank()) tr("未填写 EID") else "EID $eid"
    val short get() = label + if (eid.isEmpty()) "" else " ····" + eid.takeLast(6)
    override fun toString() = "EsimCarrier(redacted)"
}

internal fun Card.selectSlot(slot: Slot?) = copy(imei = slot?.imei.orEmpty(), deviceKey = slot?.key.orEmpty())

internal fun Card.selectCarrier(carrier: EsimCarrier?) =
    copy(eid = carrier?.eid.orEmpty(), esimKey = carrier?.key.orEmpty(), imei = "", deviceKey = "")

/** 归档时保留已显示的编号。旧版归档或备份中的本机关联也在加载时去掉。 */
internal fun Card.detachDevice(): Card =
    if (deviceKey.isEmpty() && esimKey.isEmpty()) this else copy(deviceKey = "", esimKey = "")

internal fun Card.archiveOn(day: Day) = copy(archived = day, deviceKey = "", esimKey = "")

internal class RestorePlan(val card: Card, val needsSetup: Boolean)

/** 绑定只在载体上存一份。卡片的号码快照用于导出，不能反过来覆盖本机绑定。 */
@Serializable
internal data class DeviceBook(
    val slots: Map<String, Slot> = emptyMap(),
    val carriers: Map<String, EsimCarrier> = emptyMap(),
) {
    @Transient val byImei = slots.values.filter { it.imei.isNotEmpty() }.associateBy { it.imei }
    @Transient val byEid = carriers.values.filter { it.eid.isNotEmpty() }.associateBy { it.eid }
    @Transient val bySlot = carriers.values.filter { it.slotKey.isNotEmpty() }.associateBy { it.slotKey }
    init {
        require(slots.all { (k, s) -> k == s.key && k.isNotEmpty() && s.name.length <= 64 && s.group.length <= 64 &&
            (s.imei.isEmpty() || validImei(s.imei)) })
        require(carriers.all { (k, e) -> k == e.key && k.startsWith("local:") && e.name.length <= 64 &&
            (e.eid.isEmpty() || validEid(e.eid)) && (e.slotKey.isEmpty() || e.slotKey in slots) })
        require(byImei.size == slots.values.count { it.imei.isNotEmpty() })
        require(byEid.size == carriers.values.count { it.eid.isNotEmpty() })
        require(bySlot.size == carriers.values.count { it.slotKey.isNotEmpty() })
    }

    fun carrier(c: Card) = if (c.archived == null && c.type == ESIM)
        carriers[c.esimKey] ?: byEid[c.eid.trim()] else null
    fun device(c: Card) = when {
        c.archived != null -> null
        c.type == ESIM -> slots[carrier(c)?.slotKey]
        else -> slots[c.deviceKey] ?: byImei[c.imei]
    }
    fun name(c: Card) = device(c)?.let { listOf(it.group, it.label).filter(String::isNotBlank).joinToString(" · ") }.orEmpty()

    // 只匹配当前设备库。恢复历史资料不能建立新绑定或挤掉另一个载体。
    fun restore(c: Card): RestorePlan {
        require(c.archived != null)
        val active = c.copy(archived = null, deviceKey = "", esimKey = "", imei = "", eid = "")
        val slot = byImei[c.imei]
        if (c.type == PHYSICAL) return RestorePlan(active.selectSlot(slot), c.imei.isNotBlank() && slot == null)
        if (c.eid.isBlank() && c.imei.isBlank()) return RestorePlan(active, false)
        val e = byEid[c.eid.trim()]
        if (e == null) return RestorePlan(active, true)
        val bound = slots[e.slotKey]
        if (c.imei.isNotBlank() && bound?.imei != c.imei) {
            // 卡槽记录已被移除，但原载体仍在且空闲，可以只恢复载体。
            if (bound != null || slot != null) return RestorePlan(active, true)
        }
        return RestorePlan(resolve(active.selectCarrier(e)), false)
    }

    fun recoverDeleted(card: Card, today: Day): Card {
        if (card.archived != null) return card.detachDevice()
        val unchanged = resolve(card)
        if (unchanged == card) return card
        return restore(card.archiveOn(today)).card
    }

    fun resolve(c: Card): Card {
        if (c.archived != null) return c.detachDevice()
        val e = carrier(c)
        val s = device(c)
        if (c.deviceKey == s?.key.orEmpty() && c.imei == s?.imei.orEmpty() &&
            (c.type != ESIM || (c.esimKey == e?.key.orEmpty() && (e == null || c.eid == e.eid)))) return c
        val selected = when {
            e != null -> c.selectCarrier(e)
            c.type == ESIM && c.esimKey.isNotEmpty() -> c.selectCarrier(null)
            else -> c
        }
        return selected.selectSlot(s)
    }

    fun put(s: Slot) = copy(slots = slots + (s.key to s))
    fun put(e: EsimCarrier): DeviceBook {
        val displaced = bySlot[e.slotKey]?.takeUnless { it.key == e.key }
        val rows = if (displaced == null) carriers else carriers + (displaced.key to displaced.copy(slotKey = ""))
        return copy(carriers = rows + (e.key to e))
    }
    fun removeSlot(key: String) = DeviceBook(slots - key, carriers.mapValues { (_, e) ->
        if (e.slotKey == key) e.copy(slotKey = "") else e
    })
    fun removeCarrier(key: String) = copy(carriers = carriers - key)

    // 仅旧版迁移和导入使用。保留本地已有的绑定（包括主动解绑），有歧义时不猜测。
    fun register(input: List<Card>): DeviceBook {
        val cards = input.filter { it.archived == null }
        val nextSlots = slots.toMutableMap()
        val identifiers = byImei.toMutableMap()
        for (card in cards) {
            if (card.deviceKey in slots || !validImei(card.imei) || card.imei in identifiers) continue
            val s = Slot(imei = card.imei)
            nextSlots[s.key] = s
            identifiers[s.imei] = s
        }
        val next = carriers.toMutableMap()
        val used = bySlot.keys.toMutableSet()
        val missing = cards.filter { it.type == ESIM && it.esimKey !in carriers && it.eid.trim() !in byEid }
        fun slot(c: Card) = slots[c.deviceKey] ?: identifiers[c.imei]
        val groups = missing.filter { validEid(it.eid.trim()) }.groupBy { it.eid.trim() }
        val candidates = groups.mapValues { (_, rows) -> rows.mapNotNull(::slot).distinct().singleOrNull() }
        val counts = candidates.values.filterNotNull().groupingBy { it.key }.eachCount()
        for ((eid, s) in candidates) {
            val target = s?.key?.takeIf { counts[it] == 1 && used.add(it) }.orEmpty()
            val e = EsimCarrier(eid, slotKey = target)
            next[e.key] = e
        }
        // 旧版允许 eSIM 只选设备，无 EID 时为它保留独立的空载体。
        for (c in missing.filter { it.eid.isBlank() }) {
            val s = slot(c) ?: continue
            if (!used.add(s.key)) continue
            val e = EsimCarrier(name = s.name, slotKey = s.key)
            next[e.key] = e
        }
        return if (next == carriers && nextSlots == slots) this else DeviceBook(nextSlots, next)
    }

    fun imported(c: Card): Card {
        if (c.archived != null) return c.detachDevice()
        if (c.type == ESIM && c.eid.isBlank() && c.esimKey !in carriers) {
            val s = slots[c.deviceKey] ?: byImei[c.imei]
            val placeholder = bySlot[s?.key]?.takeIf { it.eid.isBlank() }
            if (placeholder != null) return resolve(c.selectCarrier(placeholder))
        }
        return resolve(c)
    }

    /** 旧设备列表和 CSV 的第三列为可选 EID。批量导入不允许静默换绑。 */
    fun merge(rows: List<Device>): DeviceBook {
        require(rows.distinctBy { it.key }.size == rows.size)
        val nextSlots = slots.toMutableMap()
        val nextCarriers = carriers.toMutableMap()
        val ids = mutableSetOf<String>()
        for (row in rows) {
            val slot = Slot(row.imei, row.name, row.key, slots[row.key]?.group.orEmpty())
            nextSlots[slot.key] = slot
            if (row.eid.isEmpty()) continue
            require(ids.add(row.eid))
            val e = byEid[row.eid] ?: EsimCarrier(row.eid, row.name)
            require(e.slotKey.isEmpty() || e.slotKey == slot.key)
            require(bySlot[slot.key]?.key.let { it == null || it == e.key })
            nextCarriers[e.key] = e.copy(slotKey = slot.key)
        }
        return DeviceBook(nextSlots, nextCarriers)
    }
    fun keyFor(imei: String) = byImei[imei]?.key ?: imei.takeIf { it.isNotEmpty() && it !in slots } ?: localKey()

    fun candidates(rows: List<SimDetails>, cards: List<Card>, model: String): List<Slot> {
        val active = rows.filter { it.enabled && it.slot >= 0 && validImei(it.imei) }
        return (active.map { it.imei } + cards.filter { it.archived == null }.map { it.imei }).filter(::validImei).distinct().map { id ->
            val index = active.filter { it.imei == id }.map { it.slot }.distinct().singleOrNull()
            val s = byImei[id] ?: Slot(id)
            if (s.name.isNotBlank() || index == null) s else s.copy(name = tr("{0}（卡槽{1}）", model.take(48), index + 1))
        }
    }
}

/** 与保存设备库共用映射，确保预览与提交一致，归档保留原始编号。 */
internal fun DeviceBook.relink(card: Card, next: DeviceBook): Card {
    val seed = when {
        card.archived != null -> return card.detachDevice()
        card.esimKey in carriers && card.esimKey !in next.carriers ->
            if (card.type == ESIM) card.selectCarrier(null) else card.copy(eid = "", esimKey = "")
        card.deviceKey in slots && card.deviceKey !in next.slots -> card.selectSlot(null)
        else -> card
    }
    return next.resolve(seed)
}

internal fun DeviceBook.impact(next: DeviceBook, cards: List<Card>): List<String> {
    fun DeviceBook.location(c: Card) = listOfNotNull(carrier(c)?.short, device(c)?.short)
        .joinToString(" · ").ifBlank { tr("未绑定") }
    return cards.filter { it.archived == null }.mapNotNull { c ->
        val changed = relink(c, next)
        val before = location(c)
        val after = next.location(changed)
        if (changed == c && before == after) null else c.listTitle() + " · " + before + " → " + after
    }
}
