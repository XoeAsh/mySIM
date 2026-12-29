package top.isld.mysim

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal fun batchChanges(cards: List<Card>, ids: Set<String>, archive: Boolean, day: LocalDate) =
    cards.mapNotNull {
        when {
            it.archived != null || it.id !in ids -> it
            archive -> it.archiveOn(day)
            else -> null
        }
    }

@Composable
fun BatchPage(first: String) {
    val ui = LocalUi.current
    val cards = remember(Repo.cards) { Repo.cards.filter { it.archived == null }.sortedWith(Card.displayOrder) }
    var selection by rememberSaveable { mutableStateOf(listOf(first)) }
    val ids = selection.toSet()
    val selected = cards.filter { it.id in ids }
    var action by remember { mutableStateOf<Boolean?>(null) }
    val all = selected.size == cards.size
    val enabled = selected.isNotEmpty() && !Repo.writing
    ListPage(tr("已选 {0} 张", selected.size), ui::back, bottom = {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp), Arrangement.spacedBy(8.dp)) {
            val button = Modifier.weight(1f)
            TextButton(if (all) tr("取消全选") else tr("全选"), {
                selection = if (all) emptyList() else cards.map { it.id }
            }, button, enabled = !Repo.writing)
            TextButton(tr("归档"), { action = true }, button, enabled = enabled)
            TextButton(tr("删除"), { action = false }, button, enabled = enabled,
                colors = ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error))
        }
    }) {
        items(cards, key = { it.id }) { card ->
            val checked = card.id in ids
            Group {
                BasicComponent(title = card.listTitle(), startAction = { Logo(card.logo) },
                    summary = card.phone(Settings.showNumbers && Protection.allowed("numbers")).ifEmpty { card.homeStatus(Repo.today) },
                    onClick = {
                        selection = if (checked) selection - card.id else selection + card.id
                    }, endActions = { Checkbox(ToggleableState(checked), onClick = null) })
            }
        }
    }
    val archive = action == true
    val count = selected.size
    val preview = selected.joinToString("\n") { c ->
        c.listTitle() + if (c.accounts.isNotBlank()) " · "+c.services.joinToString("、") { it.first } else ""
    }
    if (action != null) Sheet(true,if (archive) tr("归档 {0} 张卡？",count) else tr("删除 {0} 张卡？",count),{action=null}) {
        if (selected.any { it.accounts.isNotBlank() }) Hint(tr("部分卡片有关联账户，请先核对。"))
        Hint(preview)
        Hint(if (archive) tr("将暂停到期提醒，固定保存当前 EID 和 IMEI。可在设置中恢复。") else tr("卡片及流水将移入回收站，保留 30 天。"))
        Buttons(tr("取消"),if (archive) tr("归档") else tr("移入回收站"),{action=null},!Repo.writing) {
            action=null
            Repo.batch(ids, archive) { ok ->
                if (ok) ui.back() else ui.toast(tr("未能完成批量操作，请重试"))
            }
        }
    }
}
