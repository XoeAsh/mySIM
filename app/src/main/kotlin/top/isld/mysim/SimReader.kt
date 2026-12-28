package top.isld.mysim

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import android.telephony.euicc.EuiccManager

internal class SimSlot(val id: Int, val slot: Int, val label: String, val details: SimDetails? = null)

/** 默认使用系统电话接口。仅在已启用 Root 读卡时调用 readRoot。 */
@SuppressLint("MissingPermission", "HardwareIds")
internal object SimReader {
    private fun CharSequence?.clean() = this?.toString()?.trim().orEmpty()
    private fun manager(c: Context) = c.getSystemService(SubscriptionManager::class.java)

    /** 只对启用中的订阅查询 SIM，不能用当前卡槽的网络名称去覆盖历史配置。 */
    fun enrich(c: Context, row: SimDetails): SimDetails {
        val id = row.subId?.takeIf { row.enabled && it >= 0 } ?: return row
        val tm = runCatching { c.getSystemService(TelephonyManager::class.java).createForSubscriptionId(id) }.getOrNull() ?: return row
        val operator = attempt { tm.simOperator.clean() }.takeIf { it.matches(Regex("[0-9]{5,6}")) }
        val spn = attempt { tm.simOperatorName.clean() }
        val carrier = if (Build.VERSION.SDK_INT >= 28) attempt { tm.simCarrierIdName.clean() } else ""
        val cid = if (Build.VERSION.SDK_INT >= 28) runCatching { tm.simCarrierId }.getOrNull() else null
        val imei = attempt { tm.getImei(row.slot).clean() }.takeIf(::validImei).orEmpty()
        return row.copy(imei = imei, carrier = SimInfoRows.operator(spn, carrier, row.carrier),
            carrierId = cid?.takeIf { it >= 0 }?.toString() ?: row.carrierId,
            mcc = operator?.take(3) ?: row.mcc, mnc = operator?.drop(3) ?: row.mnc)
    }

    fun readRoot(c: Context): List<SimDetails> {
        val rows = RootSimReader.read(c).map { enrich(c, it) }
        val slots = rows.filter { it.enabled && it.slot in 0..7 && it.imei.isEmpty() }.map { it.slot }.distinct()
        val imeis = if (slots.isEmpty()) emptyMap() else RootSimReader.imeis(slots)
        return matchSlots(rows, imeis)
    }

    fun slots(c: Context): List<SimSlot> = manager(c).activeSubscriptionInfoList.orEmpty().map {
        val spn = attempt { c.getSystemService(TelephonyManager::class.java).createForSubscriptionId(it.subscriptionId).simOperatorName.clean() }
        val name = SimInfoRows.operator(spn, it.displayName.clean(), it.carrierName.clean())
        val label = if (it.simSlotIndex < 0) tr("已启用的卡") else tr("卡 {0}", it.simSlotIndex + 1)
        SimSlot(it.subscriptionId, it.simSlotIndex, "$label  $name")
    }

    fun read(c: Context, slot: SimSlot, into: Card): SimDetails? {
        val info = manager(c).getActiveSubscriptionInfo(slot.id)?.takeIf { it.simSlotIndex == slot.slot } ?: return null
        val type = if (Build.VERSION.SDK_INT < 28) into.type else if (info.isEmbedded) ESIM else PHYSICAL
        @Suppress("DEPRECATION")
        val iccid = attempt { info.iccId.clean() }.takeIf { Regex("[0-9]{15,22}[Ff]?").matches(it) }.orEmpty()
        val eid = if (type == ESIM) eid(c, info) else ""
        @Suppress("DEPRECATION")
        val raw = attempt { (if (Build.VERSION.SDK_INT >= 33) manager(c).getPhoneNumber(slot.id) else info.number).clean() }
            .takeIf { Regex("[+]?[0-9 ()-]{3,32}").matches(it) }.orEmpty()
        val fallback = SimInfoRows.operator(info.displayName.clean(), info.carrierName.clean())
        val row = SimDetails(slot.slot, type, fallback, info.countryIso.clean(), iccid, eid, raw, subId = slot.id,
            carrierId = if (Build.VERSION.SDK_INT >= 29 && info.carrierId >= 0) info.carrierId.toString() else "",
            mcc = if (Build.VERSION.SDK_INT >= 29) info.mccString.orEmpty() else "",
            mnc = if (Build.VERSION.SDK_INT >= 29) info.mncString.orEmpty() else "")
        return enrich(c, row)
    }

    private fun eid(c: Context, info: SubscriptionInfo): String {
        if (Build.VERSION.SDK_INT < 29 || info.cardId < 0) return ""
        return attempt { c.getSystemService(EuiccManager::class.java).createForCardId(info.cardId).takeIf { it.isEnabled }?.eid.clean() }
            .takeIf { Regex("[0-9]{32}").matches(it) }.orEmpty()
    }

    private inline fun attempt(block: () -> String): String = try { block() } catch (_: RuntimeException) { "" }
}
