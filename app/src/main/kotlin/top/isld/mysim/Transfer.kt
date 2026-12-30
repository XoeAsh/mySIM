package top.isld.mysim

import android.content.SharedPreferences
import androidx.compose.runtime.*
import kotlinx.serialization.Serializable

@Serializable
internal data class Preferences(
    val sort: Int = 0, val menu: List<Int> = listOf(0,1,3,4,5),
    val milestones: List<Int> = emptyList(), val repeatDays: Int = 0,
    val language: Int = 0, val hour: Int = 9, val lead: Int = 7,
    val appearance: Map<String,String> = emptyMap(),
    val widget: WidgetConfig? = null,
) {
    fun checked(): Preferences {
        require(sort in 0..5 && menu.isNotEmpty() && menu.distinct().size == menu.size && menu.all { it in 0..5 } && repeatDays in listOf(0,1,3,7))
        require(milestones.size <= 20 && milestones.all { it in 0..365 })
        widget?.let { require(it.valid()) }
        require(language in 0..3 && hour in 0..23 && lead in Milestone.leads)
        return copy(sort = if (sort == 5) 0 else sort, menu = (menu - 2).ifEmpty { listOf(3) })
    }
}

internal object Options {
    private val appearanceKeys = setOf("mode","accent","scale","pureBlack","blur","floating","monet","palette","spec")
    var value by mutableStateOf(Preferences())
        private set
    fun init(prefs: SharedPreferences) {
        value = runCatching { JSON.decodeFromString<Preferences>(prefs.getString("options","{}")!!).checked() }.getOrDefault(Preferences())
    }
    fun set(next: Preferences) {
        value = next.checked()
        Settings.prefs.edit().putString("options", JSON.encodeToString(Preferences.serializer(), next)).apply()
        Settings.changed()
        Repo.refresh()
    }
    fun snapshot() = value.copy(widget = WidgetConfig.get(0).copy(visibility=1), language = Language.option, hour = Settings.hour, lead = Settings.lead,
        appearance = Settings.prefs.all.filterKeys { it in appearanceKeys }.mapValues { it.value.toString() })
    fun restore(config: Preferences) {
        val prefs = Settings.prefs
        val edit = prefs.edit()
        for (k in appearanceKeys) {
            val s = config.appearance[k]
            when {
                s == null -> edit.remove(k)
                k in listOf("mode","accent","scale") -> s.toIntOrNull()?.let { edit.putInt(k,it) }
                k in listOf("palette","spec") -> edit.putString(k,s)
                else -> edit.putBoolean(k,s.toBoolean())
            }
        }
        config.widget?.let { edit.putString("widget.0", JSON.encodeToString(WidgetConfig.serializer(),it)) }
        edit.putInt("language",config.language).putInt("hour",config.hour).putInt("lead",config.lead)
            .putString("options", JSON.encodeToString(Preferences.serializer(),config)).apply()
        Settings.init(Repo.context)
        Settings.migrateLead(Repo.cards)
        Settings.changed()
        Repo.updateWidgets()
        Repo.refresh()
    }
}

internal data class Transfer(val cards: List<Card>, val devices: DeviceBook? = null,
    val prefs: Preferences? = null, val secrets: Boolean = true, val portable: Portable? = null)
internal fun currentTransfer(secrets: Boolean) =
    Transfer(Repo.cards, Repo.book, Options.snapshot(), secrets)

internal data class Changes(val state: WalletState, val added: Int, val updated: Int, val skipped: Int,
    val removed: Int, val affected: List<Card>, val prefs: Preferences? = null)

internal fun Transfer.compare(local: WalletState, mode: Int): Changes {
    require(mode in 0..2)
    devices?.let { book ->
        require(cards.all { c -> c.archived!=null || book.resolve(c)==c })
    }
    if (mode != 2 && devices?.managed == false && local.devices.managed) {
        val rebuilt = WalletState(cards,devices).switchManagement().state
        return copy(cards = rebuilt.cards, devices = rebuilt.devices).compare(local, mode)
    }
    val saved = local.cards.associateBy { it.id }
    val existing = saved.toMutableMap()
    val used = local.cards.groupBy { simKey(it.iccid) }.filterKeys { it.isNotEmpty() }
        .mapValues { (_,v) -> v.map { it.id }.toMutableSet() }.toMutableMap()
    val affected = mutableListOf<Card>()
    var updated = 0
    var added = 0
    var skipped = 0
    for (card in cards) {
        val key = simKey(card.iccid)
        val old = saved[card.id]
        if (mode != 2 && ((old != null && mode == 0) || used[key].orEmpty().any { it != card.id })) {
            skipped++
            continue
        }
        // 合并只使用稳定 ID 更新。不同 ID 共用 ICCID 时不猜测，不覆盖。
        val candidate = if (!secrets && old != null && mode != 2)
            card.copy(host=old.host, token=old.token, oid=old.oid, required=old.required, confirmation=old.confirmation)
        else card
        if (old == null) added++ else updated++
        if (key.isNotEmpty()) used.getOrPut(key) { mutableSetOf() }.add(card.id)
        affected += candidate
    }
    if (mode == 2) {
        val book = devices ?: DeviceBook(managed = local.devices.managed).register(cards)
        val list = cards.map { if (devices == null) book.imported(it) else book.resolve(it) }
        val ids = cards.map(Card::id).toSet()
        val discarded = local.cards.filterNot { it.id in ids }
        val base = portable?.library ?: local.library
        val trash = base.trash.filterNot { it.card.id in ids || (portable == null && it.card.id in saved) }
        val present = trash.mapTo(hashSetOf()) { it.card.id }
        val today = java.time.LocalDate.now()
        val library = base.copy(trash = trash + discarded.filterNot { it.id in present }.map { Removed(it, today) }).fresh(today)
        return Changes(WalletState(list, book, library),
            added, updated, skipped, discarded.size, affected, prefs)
    }
    if (!local.devices.managed) {
        val manual = affected.map { devices?.manual(it) ?: it.detachDevice() }
        manual.forEach { existing[it.id] = it }
        return Changes(local.copy(cards = existing.values.toList(),
            library = local.library.copy(trash = local.library.trash.filterNot { it.card.id in existing })),
            added, updated, skipped, 0, manual)
    }
    var next = local.devices
    val links = mutableMapOf<String,String>()
    for (phone in devices?.handsets?.values.orEmpty()) {
        val targets = mutableSetOf<String>()
        val additions = mutableListOf<Slot>()
        for (slot in phone.slots) {
            val hit = next.byImei[slot.imei] ?: next.slots[slot.key]
            require(hit == null || slot.imei.isEmpty() || hit.imei == slot.imei || hit.imei.isEmpty())
            if (hit == null) additions += slot else {
                targets += next.owner.getValue(hit.key).key
                if (hit.imei.isEmpty() && slot.imei.isNotEmpty()) next = next.put(hit.copy(imei = slot.imei))
            }
            links[slot.key] = hit?.key ?: slot.key
        }
        val target = next.handsets[phone.key] ?: next.handsets[targets.singleOrNull()]
        if (target != null) {
            next = next.put(target.copy(slots = target.slots + additions,
                name = if (mode == 1) phone.name else target.name,
                simZero = if (mode == 1) phone.simZero else target.simZero))
        } else if (additions.isNotEmpty()) next = next.put(phone.copy(slots = additions))
    }
    val media = mutableMapOf<String,String>()
    for (e in devices?.carriers?.values.orEmpty()) {
        val hit = next.byEid[e.eid] ?: next.carriers[e.key]
        require(hit == null || e.eid.isEmpty() || hit.eid == e.eid)
        if (hit == null) {
            val slot = links[e.slotKey].orEmpty().takeUnless { it in next.bySlot }.orEmpty()
            next = next.put(e.copy(slotKey = slot))
        }
        if (mode==1 && hit!=null) next = next.put(hit.copy(name=e.name))
        media[e.key] = hit?.key ?: e.key
    }
    val incoming = affected.map { it.copy(deviceKey = links[it.deviceKey] ?: it.deviceKey, esimKey = media[it.esimKey] ?: it.esimKey) }
    next = next.register(incoming)
    incoming.forEach {
        val old=saved[it.id]
        val keep=old!=null && old.archived==null && it.archived==null && old.type==it.type
        existing[it.id]=when {
            keep && it.type==ESIM && old.esimKey in local.devices.carriers ->
                next.resolve(it.selectCarrier(next.carrier(old)))
            keep && it.type==PHYSICAL && old.deviceKey in local.devices.slots ->
                it.selectSlot(next.device(old))
            else -> next.imported(it)
        }
    }
    val lib = local.library.copy(trash = local.library.trash.filterNot { it.card.id in existing })
    return Changes(WalletState(existing.values.toList(), next, lib), added, updated, skipped, 0, affected)
}
