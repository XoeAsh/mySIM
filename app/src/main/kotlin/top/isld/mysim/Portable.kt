package top.isld.mysim

import android.content.SharedPreferences
import kotlinx.serialization.Serializable

/** Only included in a password-encrypted full export. Never export system grants or keystore keys. */
@Serializable
internal data class Portable(
    val library: Library,
    val privateFields: Map<String, List<String>> = emptyMap(),
    val locks: Set<String> = emptySet(),
    val secure: Boolean = false,
    val numbers: Boolean = false,
    val requestRoot: Boolean = false,
    val calendar: String = "",
    val autoPeriod: Int = 0,
    val autoKeep: Int = 5,
    val autoChanges: Boolean = true,
    val autoPassword: String? = null,
    val widgets: List<WidgetConfig> = emptyList(),
) {
    override fun toString() = "Portable(redacted)"

    fun check(cards: List<Card>) {
        library.check()
        val ids = cards.mapTo(mutableSetOf()) { it.id }
        require(library.recycle || library.trash.isEmpty())
        require(library.trash.all { ids.add(it.card.id) })
        require(privateFields.all { (id, values) -> id in ids && validPrivateFields(values) })
        require(locks.all { it in setOf("app", "numbers", "activation", "export") })
        require(autoPeriod in 0..3 && autoKeep in listOf(3,5,10,20))
        require(autoPassword == null || autoPassword.length in 8..4096)
        require(widgets.all { it.valid() })
    }

    // Prepare encrypted values before committing the new wallet.
    fun prepare(state: WalletState, prefs: SharedPreferences): SharedPreferences.Editor {
        val edit = prefs.edit()
        val restored = state.cards.map { it.id } + library.trash.map { it.card.id }
        val retained = (state.cards + state.library.trash.map { it.card }).mapTo(hashSetOf()) { it.id }
        for (id in restored) {
            val key = "codes." + id
            val values = privateFields[id]
            if (values == null || id !in retained) edit.remove(key)
            else edit.putString(key, LocalSecrets.seal(key, JSON.encodeToString(values)))
        }
        if (autoPassword != null) edit.putString("auto-secret", LocalSecrets.seal("auto-secret", autoPassword))
        else edit.remove("auto-secret")
        edit.putBoolean("numbers", numbers).putBoolean("secure", secure).putStringSet("locks", locks)
            .putInt("auto-period",autoPeriod).putInt("auto-keep",autoKeep).putBoolean("auto-changes",autoChanges)
            .remove("auto-next").remove("auto-dir").remove("auto-success").remove("auto-status")
            .putString("widget-presets", JSON.encodeToString(widgets))
        return edit
    }
}

internal fun widgetPresets(): List<WidgetConfig> = runCatching {
    JSON.decodeFromString<List<WidgetConfig>>(Settings.prefs.getString("widget-presets","[]")!!).filter { it.valid() }
}.getOrDefault(emptyList())

internal fun fullTransfer(data: Transfer, library: Library): Transfer {
    val prefs = Settings.prefs
    val ids = data.cards.map { it.id } + library.trash.map { it.card.id }
    val fields = ids.mapNotNull { id ->
        val key = "codes." + id
        prefs.getString(key,null)?.let { id to decodePrivateFields(LocalSecrets.read(key,it)) }
    }.toMap()
    val styles = prefs.all.keys.filter { it.startsWith("widget.") }.mapNotNull { it.substringAfter('.').toIntOrNull() }
        .filter { it > 0 }.sorted().map { WidgetConfig.get(it) }
    val full = Portable(library, fields, Protection.rules, Settings.secure, Settings.showNumbers,
        Settings.rootSim, CalendarSync.label, AutoBackup.interval(), prefs.getInt("auto-keep",5),
        prefs.getBoolean("auto-changes",true),
        prefs.getString("auto-secret",null)?.let { LocalSecrets.read("auto-secret",it) },
        (styles + widgetPresets()).distinct())
    return data.copy(prefs = data.prefs!!.copy(widget = WidgetConfig.get(0)), portable = full)
}
