package top.isld.mysim

import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.time.LocalDate
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true }

class PasswordRequired : Exception(tr("此备份已加密，请输入密码"))

@Serializable
private data class Plain(val format: String, val version: Int, val cards: List<Card>)

@Serializable
private data class Sealed(val format: String, val version: Int, val iterations: Int, val salt: String, val iv: String, val data: String)

/** 导入预览：只新增，不覆盖。 */
data class ImportPlan(val fresh: List<Card>, val sameId: Int, val sameIccid: Int)

object Backup {
    const val VERSION = 6

    // 没有充值保号流水时仍写第 5 版，方便与 2.2.0 互导。
    fun versionFor(cards: List<Card>) = if (cards.any { card -> card.records.any { it.isRecharge } }) VERSION else 5

    const val MAX = 16 * 1024 * 1024
    private const val FORMAT = "mySIM"
    private const val SEALED = "mySIM-encrypted"
    private const val ROUNDS = 600_000

    /** [password] 为空时导出明文；[secrets] 为 false 时去掉激活信息。 */
    fun export(cards: List<Card>, password: String?, secrets: Boolean = true): String {
        val list = if (secrets) cards else cards.map { it.copy(host = "", token = "", oid = "", required = false, confirmation = "") }
        val plain = JSON.encodeToString(Plain.serializer(), Plain(FORMAT, versionFor(list), list))
        val text = if (password == null) plain else seal(plain, password)
        require(text.toByteArray().size <= MAX) { tr("备份超过 16 MiB") }
        return text
    }

    /** 加密意图独立于密码，在文件选择期间丢失密码必须中止。 */
    fun exportChecked(cards: List<Card>, encrypt: Boolean, password: String?, secrets: Boolean): String {
        require(if (encrypt) !password.isNullOrEmpty() else password == null) { tr("导出状态已失效，请重新选择导出") }
        return export(cards, password, secrets)
    }

    fun parse(text: String, password: String? = null): List<Card> {
        val root = runCatching { JSON.parseToJsonElement(text).jsonObject }.getOrNull() ?: bad()
        val version = root["version"]?.jsonPrimitive?.intOrNull
        when (root["format"]?.jsonPrimitive?.contentOrNull) {
            SEALED -> return parse(open(JSON.decodeFromString(Sealed.serializer(), text), password ?: throw PasswordRequired()))
            FORMAT -> Unit
            else -> bad()
        }
        if (version == null || version !in 1..VERSION) bad()
        val cards = try {
            root["cards"]!!.jsonArray.map { decodeCard(it.jsonObject, version) }
        } catch (e: BadBackup) { throw e } catch (_: Exception) { bad() }
        cards.forEach(::check)
        if (cards.distinctBy { it.id }.size != cards.size) bad()
        return cards
    }

    /** 本地与导入共用迁移规则，旧版编辑页最后保存的资费作为当前设置。 */
    fun decodeCard(item: JsonObject, version: Int): Card {
        if (version in 1..2) return legacy(item)
        if ("id" !in item) bad()
        if (version in 5..VERSION) {
            if (!item.keys.containsAll(listOf("renew", "fee", "renewalMode", "records"))) bad()
            return JSON.decodeFromJsonElement(Card.serializer(), item)
        }
        if (version !in 3..4) bad()
        if (version == 4 && !item.keys.containsAll(listOf("tariffs", "records", "changes"))) bad()
        val tariffs = item["tariffs"]?.jsonArray
        val latest = tariffs?.lastOrNull()?.jsonObject
        if (tariffs != null && latest == null) bad()
        if (version == 4 && (latest == null || "cycle" !in latest || "fee" !in latest)) bad()
        val fee = latest?.get("fee") ?: JsonPrimitive("0")
        val billing = latest?.get("cycle")
        // 旧版免费卡常只填写续期周期，计费周期仍是默认的每月。
        val keepRenew = fee.jsonPrimitive.content == "0" && billing?.jsonPrimitive?.intOrNull == -1
        val cycle = if (billing == null || keepRenew) item["renew"] ?: JsonPrimitive(-1) else billing
        val migrated = JsonObject(item + mapOf("renew" to cycle, "fee" to fee))
        return JSON.decodeFromJsonElement(Card.serializer(), migrated)
    }

    fun plan(incoming: List<Card>, local: List<Card>): ImportPlan {
        val ids = local.map { it.id }.toSet()
        val iccids = local.map { iccidKey(it.iccid) }.filter { it.isNotEmpty() }.toMutableSet()
        val (same, rest) = incoming.partition { it.id in ids }
        val (dup, fresh) = rest.partition {
            val key = iccidKey(it.iccid)
            key.isNotEmpty() && !iccids.add(key)
        }
        return ImportPlan(fresh, same.size, dup.size)
    }

    fun iccidKey(raw: String) = raw.filterNot { it.isWhitespace() }.uppercase()

    class BadBackup : IllegalArgumentException(tr("不是有效的 mySIM 备份，或文件已损坏"))
    private fun bad(): Nothing = throw BadBackup()

    /** 存储与导入共用的完整性检查。 */
    fun check(c: Card) {
        fun ok(b: Boolean) { if (!b) bad() }
        ok(runCatching { UUID.fromString(c.id).toString() == c.id }.getOrDefault(false))
        ok(c.type == ESIM || c.type == PHYSICAL)
        ok(c.deviceKey.isEmpty() || validImei(c.deviceKey) || (c.deviceKey.startsWith("local:") &&
            runCatching { "local:" + UUID.fromString(c.deviceKey.removePrefix("local:")) == c.deviceKey }.getOrDefault(false)))
        ok(c.esimKey.isEmpty() || (c.esimKey.startsWith("local:") &&
            runCatching { "local:" + UUID.fromString(c.esimKey.removePrefix("local:")) == c.esimKey }.getOrDefault(false)))
        ok(c.validNetworkIds() && (c.imei.isEmpty() || validImei(c.imei)))
        ok(Regex("[A-Z]{3}").matches(c.currency) && c.lead in Milestone.leads)
        val years = 1..9999
        ok(c.start.year in years && (c.expiry == null || (c.expiry >= c.start && c.expiry.year in years)))
        ok(c.renew != 0 && c.renew in -1200..36500 && c.keepMethod.length <= 120)
        ok(c.archived == null || c.archived >= c.start && c.archived.year in years)
        ok(canonical(c.fee) && (c.balance.isEmpty() || canonical(c.balance)))
        c.records.forEach {
            ok(listOfNotNull(it.before, it.after).all { date -> date.year in years })
            ok(canonical(it.amount) && it.note.length <= 500 && it.date.year in years && (!it.deposit || it.kind == Kind.TOPUP))
            ok(!it.initializedBalance || it.isRecharge)
            ok(runCatching { Card.renewalAmount(it.debit) == it.debit }.getOrDefault(false) && (it.debit == "0" || it.kind == Kind.RENEW && it.amount == "0"))
        }
        val applied = c.records.filter { it.debitApplied }
        if (applied.isNotEmpty()) {
            ok(c.balance.isNotEmpty() && applied.all { it.debit != "0" })
            val before = c.balance.toBigDecimal() + applied.sumOf { it.debit.toBigDecimal() }
            ok(canonical(before.stripTrailingZeros().toPlainString()))
        }
        ok(c.records.distinctBy { it.id }.size == c.records.size)
        ok(c.name.length <= 60 && c.carrier.length <= 80 && c.note.length <= 4000 && c.number.length <= 32 && c.data.length <= 40 && c.plan.length <= 500)
        ok(c.iccid.length <= 32 && c.eid.length <= 40 && c.emoji.length <= 64 && c.logo.length <= 80_000)
        ok(c.host.length <= 253 && c.token.length <= 255 && c.oid.length <= 128 && c.confirmation.length <= 64)
    }

    private fun canonical(s: String) = runCatching { Card.amount(s) == s }.getOrDefault(false)

    /** 1.x 备份：沿用旧计费周期。 */
    private fun legacy(o: JsonObject): Card {
        fun s(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val start = LocalDate.parse(s("start"))
        val cycle = o["interval"]!!.jsonPrimitive.intOrNull!!
        val old = listOf("原地区" to s("region"), "原套餐" to s("plan").takeIf { it.length > 500 }.orEmpty()).filter { it.second.isNotBlank() }.joinToString("\n") { "${it.first}：${it.second}" }
        return Card(
            id = s("id"), name = s("name"), type = s("type"), carrier = s("carrier"), logo = s("logo"),
            dial = s("dial"), iso = s("iso"), number = s("number"), emoji = s("emoji"), iccid = s("iccid"), eid = s("eid"),
            plan = s("plan").takeIf { it.length <= 500 }.orEmpty(),
            note = listOf(s("note"), old).filter { it.isNotBlank() }.joinToString("\n"),
            host = s("host"), token = s("token"), oid = s("oid"), confirmation = s("confirmation"),
            required = o["required"]?.jsonPrimitive?.booleanOrNull ?: false,
            start = start, expiry = s("expiry").ifEmpty { null }?.let(LocalDate::parse),
            renew = cycle, lead = o["lead"]?.jsonPrimitive?.intOrNull ?: Milestone.DEFAULT_LEAD,
            currency = s("currency"), fee = Card.amount(s("fee")),
        )
    }

    // ---- AES-256-GCM，密钥由 PBKDF2-HMAC-SHA256 派生 ----
    private fun key(password: String, salt: ByteArray, rounds: Int): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, rounds, 256)
        return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
    }

    private fun seal(plain: String, password: String): String {
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(password, salt, ROUNDS), GCMParameterSpec(128, iv)) }
        val b64 = Base64.getEncoder()
        return JSON.encodeToString(
            Sealed.serializer(),
            Sealed(SEALED, 1, ROUNDS, b64.encodeToString(salt), b64.encodeToString(iv), b64.encodeToString(cipher.doFinal(plain.toByteArray()))),
        )
    }

    private fun open(box: Sealed, password: String): String {
        if (box.version != 1 || box.iterations !in 100_000..5_000_000) bad()
        try {
            val b64 = Base64.getDecoder()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(password, b64.decode(box.salt), box.iterations), GCMParameterSpec(128, b64.decode(box.iv)))
            return String(cipher.doFinal(b64.decode(box.data)))
        } catch (_: GeneralSecurityException) {
            throw IllegalArgumentException(tr("密码不正确，或文件已损坏"))
        }
    }
}
