package top.isld.mysim

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.util.Locale

internal object Language {
    // Settings loads the saved option (0 follows the system) at app startup.
    var option by mutableIntStateOf(1)
    val locale: Locale get() = when (option) {
        1 -> Locale.SIMPLIFIED_CHINESE
        2 -> Locale.TRADITIONAL_CHINESE
        3 -> Locale.ENGLISH
        else -> Locale.getDefault()
    }
    fun column(locale: Locale): Int = when {
        locale.language != "zh" -> 2
        locale.script == "Hant" || (locale.script.isEmpty() && locale.country in listOf("TW", "HK", "MO")) -> 1
        else -> 0
    }
    val english get() = column(locale) == 2
    val messages by lazy {
        checkNotNull(Language::class.java.getResourceAsStream("/messages.tsv"))
            .bufferedReader().useLines { lines ->
                lines.associate { line ->
                    val row = line.replace("\\n", "\n").split('\t')
                    row.first() to row
                }
            }
    }
}

private val placeholder = Regex("""\{(\d+)\}""")

internal fun tr(key: String, vararg args: Any?): String {
    val column = Language.column(Language.locale)
    val text = if (column == 0) key else Language.messages[key]?.getOrNull(column) ?: key
    if (args.isEmpty()) return text
    val pattern = if (column == 2) when (key) {
        "持有 {0} 天", "提前 {0} 天" -> if (args[0].toString() == "1") text.replace("days", "day") else text
        "{0} · 已持有 {1} 天" -> if (args[1].toString() == "1") text.replace("days", "day") else text
        else -> text
    } else text
    return placeholder.replace(pattern) { args[it.groupValues[1].toInt()].toString() }
}

internal fun typeName(type: String) = if (type == PHYSICAL) tr(PHYSICAL) else type
