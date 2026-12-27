package top.isld.mysim

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun SchedulePage(padding: PaddingValues) {
    val ui = LocalUi.current
    val today = Repo.today
    val events = remember(Repo.cards, today) { agenda(Repo.cards, today) }
    var filter by rememberSaveable { mutableIntStateOf(0) }
    val shown = remember(events, filter) {
        events.filter { when (filter) {
            1 -> it.due.label == "到期"
            2 -> it.due.label == "延时"
            3 -> it.fee != null
            else -> true
        } }.groupBy { it.section(today) }
    }
    val forecast = remember(events) {
        events.filter { it.fee != null }.groupBy { it.card.currency }.toSortedMap()
            .map { (unit, list) -> "$unit ${Card.money(list.sumOf { it.fee!! })}" }.joinToString("   ·   ")
    }
    ListPage("日程", outer = padding) {
        item {
            Group {
                ArrowPreference(title = "未来 30 天预计扣费", summary = forecast.ifBlank { "暂无自动扣费" },
                    onClick = { ui.open(Route.Costs) })
            }
            TabRow(listOf("全部", "到期", "延时", "扣费"), filter, { filter = it },
                Modifier.fillMaxWidth().padding(horizontal = 12.dp))
        }
        if (shown.isEmpty()) item { Hint("未来 30 天没有这类日程") }
        shown.forEach { (title, rows) ->
            item { SmallTitle("$title  ·  ${rows.size}") }
            items(rows, key = { "${it.card.id}:${it.due.label}:${it.due.date}" }) { event ->
                val c = event.card
                val d = event.due.date
                val action = when (event.due.label) {
                    "扣费" -> "预计扣费"
                    "延时" -> c.keepMethod.ifBlank { "记录延时" }
                    else -> if (d < today) "已到期" else "到期日"
                }
                Group {
                    BasicComponent(title = c.title, summary = "${d.monthValue} 月 ${d.dayOfMonth} 日 · $action",
                        onClick = { ui.open(Route.Detail(c.id)) }, endActions = {
                            Text(event.fee?.let { "${c.currency} ${Card.money(it)}" } ?: event.due.label,
                                color = if (d < today) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.primary,
                                style = MiuixTheme.textStyles.body2)
                        })
                }
            }
        }
    }
}

@Composable
fun ArchivePage() {
    val ui = LocalUi.current
    val cards = Repo.cards.filter { it.archived != null }.sortedByDescending { it.archived }
    ListPage("已归档", ui::back) {
        if (cards.isEmpty()) item { Hint("暂无归档卡片。在详情页可将不再使用的卡归档。") }
        items(cards, key = { it.id }) { c ->
            Group { ArrowPreference(title = c.title, summary = "${c.archived} 归档", onClick = { ui.open(Route.Detail(c.id)) }) }
        }
    }
}
