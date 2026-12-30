package top.isld.mysim

import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

private fun localKey() = "local:" + UUID.randomUUID()

@Serializable
internal data class Slot(val imei: String = "", val key: String = localKey()) {
    val summary get() = if (imei.isBlank()) tr("未填写 IMEI") else "IMEI $imei"
    override fun toString() = "Slot(redacted)"
}

@Serializable
internal data class Handset(
    val name: String, val slots: List<Slot> = listOf(Slot()),
    val simZero: Boolean = false, val key: String = localKey(),
) {
    init {
        require(name.isNotBlank() && name.length <= 64 && slots.size in 1..8)
        require(slots.distinctBy { it.key }.size == slots.size)
    }

    fun label(slot: Slot): String {
        val i = slots.indexOfFirst { it.key == slot.key }
        require(i >= 0)
        return "$name " + slotTitle(i, simZero)
    }

    override fun toString() = "Handset(redacted)"
}

internal fun slotTitle(i: Int, simZero: Boolean) = if (simZero) "SIM$i" else tr("卡{0}", i + 1)

@Serializable
private data class LegacySlot(val imei: String = "", val name: String = "", val key: String, val group: String = "")

@Serializable
private data class LegacyBook(val slots: Map<String, LegacySlot>, val carriers: Map<String, EsimCarrier> = emptyMap())

// 分组只用于一次性迁移。保留原卡槽键，卡片和载体都无需按名称重新匹配。
internal fun decodeBook(element: kotlinx.serialization.json.JsonElement): DeviceBook {
    if (element !is kotlinx.serialization.json.JsonObject || "slots" !in element)
        return JSON.decodeFromJsonElement(DeviceBook.serializer(), element)
    require("handsets" !in element)
    val old = JSON.decodeFromJsonElement(LegacyBook.serializer(), element)
    require(old.slots.all { (k, s) -> k == s.key })
    val suffix = Regex("""(?i)^(.*?)[ ·（(]*(SIM|卡槽?|slot)\s*([0-9]+)[）)]?$""")
    fun match(s: LegacySlot) = suffix.matchEntire(s.name.trim())
    fun model(s: LegacySlot) = match(s)?.groupValues?.get(1)?.trim().orEmpty()
    val groups = old.slots.values.groupBy { s ->
        when {
            s.group.isNotBlank() -> "group:" + s.group.trim()
            model(s).isNotBlank() -> "model:" + model(s)
            else -> "slot:" + s.key
        }
    }
    val phones = groups.values.flatMap { members ->
        val first = members.first()
        val name = first.group.trim().ifBlank {
            if (match(first) == null) first.name.trim() else model(first)
        }.ifBlank { tr("未命名设备") }
        val zero = members.any { match(it)?.groupValues?.get(2).equals("SIM", true) }
        val sorted = members.sortedBy { match(it)?.groupValues?.get(3)?.toIntOrNull() ?: Int.MAX_VALUE }
        sorted.chunked(8).mapIndexed { n, part ->
            val key = "local:" + UUID.nameUUIDFromBytes(("handset:" + part.first().key).toByteArray())
            val title = if (n == 0) name else name.take(56) + " (${n+1})"
            // 旧库可能只记录了卡2。补出前面的空槽，避免迁移后卡号错位。
            val indexed = mutableMapOf<Int, Slot>()
            val pending = mutableListOf<Slot>()
            for (legacy in part) {
                val index = match(legacy)?.groupValues?.get(3)?.toIntOrNull()?.minus(if (zero) 0 else 1)
                val slot = Slot(legacy.imei, legacy.key)
                if (index != null && index in 0..7 && index !in indexed) indexed[index] = slot
                else pending += slot
            }
            val count = maxOf(part.size, (indexed.keys.maxOrNull() ?: -1) + 1)
            val free = pending.iterator()
            val slots = List(count) { i -> indexed[i] ?: if (free.hasNext()) free.next()
                else Slot(key = "local:" + UUID.nameUUIDFromBytes("$key:$i".toByteArray())) }
            Handset(title, slots, zero, key)
        }
    }
    return DeviceBook(phones.associateBy { it.key }, old.carriers)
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
    val handsets: Map<String, Handset> = emptyMap(),
    val carriers: Map<String, EsimCarrier> = emptyMap(),
    val managed: Boolean = true,
) {
    @Transient val owner = handsets.values.flatMap { h -> h.slots.map { it.key to h } }.toMap()
    @Transient val slots = handsets.values.flatMap { it.slots }.associateBy { it.key }
    @Transient val byImei = slots.values.filter { it.imei.isNotEmpty() }.associateBy { it.imei }
    @Transient val byEid = carriers.values.filter { it.eid.isNotEmpty() }.associateBy { it.eid }
    @Transient val bySlot = carriers.values.filter { it.slotKey.isNotEmpty() }.associateBy { it.slotKey }
    init {
        require(handsets.all { (k, h) -> k == h.key && k.isNotEmpty() })
        require(slots.size == handsets.values.sumOf { it.slots.size })
        require(slots.all { (k, s) -> k == s.key && k.isNotEmpty() &&
            s.imei.length <= 24 })
        require(carriers.all { (k, e) -> k == e.key && k.startsWith("local:") && e.name.length <= 64 &&
            e.eid.length <= 40 && (e.slotKey.isEmpty() || e.slotKey in slots) })
        require(byImei.size == slots.values.count { it.imei.isNotEmpty() })
        require(byEid.size == carriers.values.count { it.eid.isNotEmpty() })
        require(bySlot.size == carriers.values.count { it.slotKey.isNotEmpty() })
    }

    fun carrier(c: Card) = if (managed && c.archived == null && c.type == ESIM)
        carriers[c.esimKey] ?: byEid[c.eid.trim()] else null
    fun device(c: Card) = when {
        !managed || c.archived != null -> null
        c.type == ESIM -> slots[carrier(c)?.slotKey]
        else -> slots[c.deviceKey] ?: byImei[c.imei]
    }
    fun label(s: Slot) = owner.getValue(s.key).label(s)
    fun short(s: Slot) = label(s) + if (s.imei.isEmpty()) "" else " ····" + s.imei.takeLast(4)
    fun name(c: Card) = if (!managed && c.archived == null) c.manualDevice else device(c)?.let(::label).orEmpty()

    // 只匹配当前设备库。恢复历史资料不能建立新绑定或挤掉另一个载体。
    fun restore(c: Card): RestorePlan {
        require(c.archived != null)
        if (!managed) return RestorePlan(c.detachDevice().copy(archived = null), false)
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
        if (!managed || card.archived != null) return card.detachDevice()
        val unchanged = resolve(card)
        if (unchanged == card) return card
        return restore(card.archiveOn(today)).card
    }

    fun resolve(c: Card): Card {
        if (!managed || c.archived != null) return c.detachDevice()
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

    private fun replace(key: String, phone: Handset?): DeviceBook {
        val removed = handsets[key]?.slots.orEmpty().map { it.key }.toSet() - phone?.slots.orEmpty().map { it.key }.toSet()
        val updated = if (phone == null) handsets - key else handsets + (key to phone)
        return copy(handsets = updated, carriers = if (removed.isEmpty()) carriers else carriers.mapValues { (_, e) ->
            if (e.slotKey in removed) e.copy(slotKey = "") else e
        })
    }

    fun put(h: Handset) = replace(h.key, h)
    fun removeDevice(key: String) = replace(key, null)

    fun put(s: Slot): DeviceBook {
        val h = owner[s.key] ?: return put(Handset(tr("未命名设备"), listOf(s)))
        return put(h.copy(slots = h.slots.map { if (it.key == s.key) s else it }))
    }

    fun put(e: EsimCarrier): DeviceBook {
        val displaced = bySlot[e.slotKey]?.takeUnless { it.key == e.key }
        val rows = if (displaced == null) carriers else carriers + (displaced.key to displaced.copy(slotKey = ""))
        return copy(carriers = rows + (e.key to e))
    }
    fun removeCarrier(key: String) = copy(carriers = carriers - key)

    // 仅旧版迁移和导入使用。保留本地已有的绑定（包括主动解绑），有歧义时不猜测。
    fun register(input: List<Card>): DeviceBook {
        if (!managed) return this
        val cards = input.filter { it.archived == null }
        val phones = handsets.toMutableMap()
        val identifiers = byImei.toMutableMap()
        for (card in cards) {
            if (card.deviceKey in slots || card.imei.isBlank() || card.imei in identifiers) continue
            val s = Slot(imei = card.imei)
            val phone = Handset(tr("未命名设备"), listOf(s))
            phones[phone.key] = phone
            identifiers[s.imei] = s
        }
        val next = carriers.toMutableMap()
        val used = bySlot.keys.toMutableSet()
        val missing = cards.filter { it.type == ESIM && it.esimKey !in carriers && it.eid.trim() !in byEid }
        fun slot(c: Card) = slots[c.deviceKey] ?: identifiers[c.imei]
        val groups = missing.filter { it.eid.isNotBlank() }.groupBy { it.eid.trim() }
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
            val e = EsimCarrier(name = owner[s.key]?.name.orEmpty(), slotKey = s.key)
            next[e.key] = e
        }
        return if (next == carriers && phones == handsets) this else DeviceBook(phones, next)
    }

    fun imported(c: Card): Card {
        if (!managed || c.archived != null) return c.detachDevice()
        if (c.type == ESIM && c.eid.isBlank() && c.esimKey !in carriers) {
            val s = slots[c.deviceKey] ?: byImei[c.imei]
            val placeholder = bySlot[s?.key]?.takeIf { it.eid.isBlank() }
            if (placeholder != null) return resolve(c.selectCarrier(placeholder))
        }
        return resolve(c)
    }

    /** 旧设备列表和 CSV 的第三列为可选 EID。批量导入不允许静默换绑。 */
    fun merge(rows: List<Device>, legacy: Boolean = false): DeviceBook {
        require(rows.distinctBy { it.key }.size == rows.size)
        var next = this
        val ids = mutableSetOf<String>()
        val groups = if (legacy) rows.map { listOf(it) } else rows.groupBy { it.name }.values
        for (group in groups) {
            val name = group.first().name.ifBlank { tr("未命名设备") }
            val targets = group.mapNotNull { next.owner[it.key] }.distinct()
            require(targets.size <= 1)
            val target = targets.singleOrNull()
            val additions = group.filter { it.key !in next.slots }.map { Slot(it.imei, it.key) }
            val phone = target?.copy(name = name, slots = target.slots + additions) ?: Handset(name, additions)
            next = next.put(phone)
            for (row in group) {
                require(next.slots.getValue(row.key).imei == row.imei)
                if (row.eid.isEmpty()) continue
                require(ids.add(row.eid))
                val e = next.byEid[row.eid] ?: EsimCarrier(row.eid, row.name)
                require(e.slotKey.isEmpty() || e.slotKey == row.key)
                require(next.bySlot[row.key]?.key.let { it == null || it == e.key })
                next = next.put(e.copy(slotKey = row.key))
            }
        }
        return next
    }
    fun keyFor(imei: String) = byImei[imei]?.key ?: localKey()

    fun candidates(rows: List<SimDetails>, cards: List<Card>, model: String): List<Handset> {
        val active = rows.filter { it.enabled && it.slot in 0..7 && validImei(it.imei) }.distinctBy { it.imei }
        val ids = (active.map { it.imei } + cards.filter { it.archived == null }.map { it.imei }).filter(String::isNotBlank).distinct()
        val known = ids.mapNotNull { owner[byImei[it]?.key] }.distinct()
        val missing = active.filter { it.imei !in byImei }.distinctBy { it.slot }.associateBy { it.slot }
        val device = if (missing.isEmpty()) null else Handset(model.take(64).ifBlank { tr("未命名设备") },
            List(missing.keys.max() + 1) { Slot(missing[it]?.imei.orEmpty()) })
        val other = ids.filter { it !in byImei && it !in missing.values.map { row -> row.imei } }
        return known + listOfNotNull(device) + other.map { Handset(tr("未命名设备"), listOf(Slot(it))) }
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
    fun DeviceBook.location(c: Card) = listOfNotNull(carrier(c)?.short, device(c)?.let(::short))
        .joinToString(" · ").ifBlank { tr("未绑定") }
    return cards.filter { it.archived == null }.mapNotNull { c ->
        val changed = relink(c, next)
        val before = location(c)
        val after = next.location(changed)
        if (changed == c && before == after) null else c.listTitle() + " · " + before + " → " + after
    }
}
