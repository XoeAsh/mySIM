package top.isld.mysim

import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import top.yukonga.miuix.kmp.preference.ArrowPreference

@Composable
fun ArchivePage() {
    val ui = LocalUi.current
    val cards = Repo.cards.filter { it.archived != null }.sortedByDescending { it.archived }
    ListPage(tr("已归档"), ui::back) {
        if (cards.isEmpty()) item { Hint(tr("暂无归档卡片。在详情页可将不再使用的卡归档。")) }
        items(cards, key = { it.id }) { c ->
            Group { ArrowPreference(title = c.title, summary = tr("{0} 归档", c.archived), onClick = { ui.open(Route.Detail(c.id)) }) }
        }
    }
}
