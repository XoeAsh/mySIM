package top.isld.mysim

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.euicc.EuiccManager

data class SimSlot(val id: Int, val slot: Int, val label: String)

/** 只读取系统允许普通应用访问的字段，拿不到的留空。 */
@SuppressLint("MissingPermission", "HardwareIds")
object SimReader {
    private fun CharSequence?.clean() = this?.toString()?.trim().orEmpty()
    private fun manager(c: Context) = c.getSystemService(SubscriptionManager::class.java)

    fun slots(c: Context): List<SimSlot> = manager(c).activeSubscriptionInfoList.orEmpty().map {
        SimSlot(it.subscriptionId, it.simSlotIndex, "${if (it.simSlotIndex < 0) "已启用的卡" else "卡 ${it.simSlotIndex + 1}"}  ${it.displayName.clean()}")
    }

    /** 把能读到的资料填进 [into]，返回新卡片和缺失字段。 */
    fun read(c: Context, slot: SimSlot, into: Card): Pair<Card, List<String>>? {
        val info = manager(c).getActiveSubscriptionInfo(slot.id)?.takeIf { it.simSlotIndex == slot.slot } ?: return null
        val type = if (Build.VERSION.SDK_INT < 28) into.type else if (info.isEmbedded) ESIM else PHYSICAL
        @Suppress("DEPRECATION")
        val iccid = attempt { info.iccId.clean() }.takeIf { Regex("[0-9]{15,22}[Ff]?").matches(it) }.orEmpty()
        val eid = if (type == ESIM) eid(c, info) else ""
        @Suppress("DEPRECATION")
        val raw = attempt { (if (Build.VERSION.SDK_INT >= 33) manager(c).getPhoneNumber(slot.id) else info.number).clean() }
            .takeIf { Regex("[+]?[0-9 ()-]{3,32}").matches(it) }.orEmpty()
        val region = info.countryIso.clean().uppercase()
        val split = Dial.split(raw, region)
        val number = split?.second ?: raw.removePrefix("+")
        val zones = split?.let { Dial.countries(it.first) }.orEmpty()
        val regionDial = Dial.codeForCountry(region)
        val card = into.copy(
            type = type, carrier = info.carrierName.clean().take(80).ifEmpty { into.carrier },
            iccid = iccid.ifEmpty { into.iccid }, eid = eid.ifEmpty { into.eid }, number = number.ifEmpty { into.number },
            dial = split?.first ?: regionDial ?: into.dial,
            iso = if (split == null) region.takeIf { regionDial != null } ?: into.iso
                else if (region in zones) region else zones.singleOrNull() ?: into.iso,
        )
        return card to listOfNotNull("号码".takeIf { number.isEmpty() }, "ICCID".takeIf { iccid.isEmpty() }, "EID".takeIf { type == ESIM && eid.isEmpty() })
    }

    private fun eid(c: Context, info: SubscriptionInfo): String {
        if (Build.VERSION.SDK_INT < 29 || info.cardId < 0) return ""
        return attempt { c.getSystemService(EuiccManager::class.java).createForCardId(info.cardId).takeIf { it.isEnabled }?.eid.clean() }
            .takeIf { Regex("[0-9]{32}").matches(it) }.orEmpty()
    }

    private inline fun attempt(block: () -> String): String = try { block() } catch (_: RuntimeException) { "" }
}
