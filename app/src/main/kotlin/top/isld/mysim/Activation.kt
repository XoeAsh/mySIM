package top.isld.mysim

/** GSMA SGP.22 §4.1 激活码。末尾的 1 只表示需要确认码，不是确认码本身。 */
data class Activation(val host: String, val token: String, val oid: String, val required: Boolean) {
    fun code(): String {
        require(
            host.length <= 253 && '.' in host && token.length <= 255 && oid.length <= 128 &&
                Regex("[A-Za-z0-9_-]*").matches(token) && (oid.isEmpty() || Regex("[0-9]+([.][0-9]+)+").matches(oid)),
        ) { tr("请检查 SM-DP+ 地址、激活码或 OID") }
        require(host.split(".").all { Regex("[A-Za-z0-9]([A-Za-z0-9-]{0,61}[A-Za-z0-9])?").matches(it) }) { tr("SM-DP+ 请填域名，不含 https://") }
        return "LPA:1$" + host + "$" + token + (if (oid.isEmpty() && !required) "" else "$$oid") + if (required) "$1" else ""
    }

    companion object {
        fun parse(raw: String): Activation {
            val p = raw.trim().split("$")
            require(raw.length <= 700 && p.size in 3..5 && (p[0] == "1" || p[0].equals("LPA:1", true)) && (p.size < 5 || p[4] == "1")) { tr("不是支持的 eSIM 激活码") }
            return Activation(p[1], p[2], p.getOrElse(3) { "" }, p.size == 5).also { it.code() }
        }
    }
}

fun Card.activation() = Activation(host, token, oid, required || confirmation.isNotEmpty())
