package top.isld.mysim

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun SchedulePage(padding: PaddingValues) {
    val ui = LocalUi.current
    val today = Repo.today
    val shown = remember(Repo.cards, today) { agenda(Repo.cards, today).groupBy { it.section(today) } }
    ListPage("日程", outer = padding) {
        if (shown.isEmpty()) item { Hint("没有逾期或未来 30 天到期的卡片") }
        shown.forEach { (title, rows) ->
            item { SmallTitle("$title  ·  ${rows.size}") }
            items(rows, key = { "${it.card.id}:${it.due.label}:${it.due.date}" }) { event ->
                val c = event.card
                val d = event.due.date
                val action = c.keepMethod.ifBlank { c.renewalMode.label }
                Group {
                    BasicComponent(title = c.title, summary = "${d.monthValue} 月 ${d.dayOfMonth} 日 · $action",
                        onClick = { ui.open(Route.Detail(c.id)) }, endActions = {
                            Text(c.status(today),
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
