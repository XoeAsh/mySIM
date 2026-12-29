package top.isld.mysim

import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun RecordsPage(id: String) {
    val ui = LocalUi.current
    val card = Repo.find(id) ?: return
    val editable = card.archived == null
    var selected by remember(id) { mutableStateOf<String?>(null) }
    var removing by remember(id) { mutableStateOf(false) }
    val records = remember(card.records) {
        // 同一天的记录按录入顺序倒排，补记的记录仍归到操作当天。
        card.records.asReversed().sortedByDescending { it.date }
    }
    ListPage(tr("流水记录"), ui::back, gap = 0.dp) {
        item {
            SmallTitle(tr("{0} · {1} 条", card.title, records.size))
            if (records.isEmpty()) Hint(tr("这张卡还没有流水记录"))
            else if (!editable) Hint(tr("已归档，恢复卡片后可编辑流水。"))
        }
        items(records, key = { it.id }) { r ->
            Group {
                BasicComponent(
                    title = r.title + if (r.deposit) tr(" · 存入余额") else "",
                    summary = listOfNotNull(r.date.toString(), r.after?.let { tr("续至 {0}", it) },
                        r.adjustment.ifBlank { null }, r.note.ifBlank { null }).joinToString(" · "),
                    endActions = {
                        val amount = r.balanceChange ?: r.amount.takeUnless { it == "0" }
                        if (amount != null) Text("$amount ${card.currency}", style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantActions)
                    },
                    onClick = if (editable) ({ selected = r.id }) else null,
                )
            }
        }
    }
    if (!editable) return
    val record = card.records.firstOrNull { it.id == selected } ?: return
    fun close() { selected = null; removing = false }
    fun save(updated: Card, message: String) {
        if (Repo.writing) return
        Repo.save(updated) { ok ->
            if (ok) close()
            ui.toast(if (ok) message else tr("保存失败，请检查存储空间"))
        }
    }
    if (removing) {
        val result = runCatching { card.without(record) }
        val next = result.getOrNull()
        if (next == null) {
            OverlayDialog(show = true, title = tr("无法删除流水"),
                summary = result.exceptionOrNull()?.message, onDismissRequest = ::close) {
                TextButton(tr("知道了"), ::close, sheetField)
            }
            return
        }
        val message = buildList {
            if (next.expiry != card.expiry) add(tr("到期日将恢复为 {0}。", next.expiry ?: tr("长期有效")))
            else if (record.kind == Kind.RENEW) add(tr("当前到期日不变。"))
            if (next.balance != card.balance) {
                add(if (next.balance.isEmpty()) tr("余额将恢复为未填写。") else tr("余额将变为 {0} {1}。", next.balance, card.currency))
            } else if (record.debit != "0") add(tr("余额已校准，删除记录不会改变余额。"))
        }.joinToString("").ifEmpty { tr("删除后无法恢复这条记录。") }
        Confirm(true, tr("删除这条流水？"), message, tr("删除"), ::close) { save(next, tr("已删除")) }
        return
    }
    Sheet(true, tr("编辑{0}流水", record.title), ::close) {
        var date by remember(record) { mutableStateOf(record.date) }
        var note by remember(record) { mutableStateOf(record.note) }
        Group {
            DateRow(tr("日期"), date) { date = it }
            if (record.amount != "0") Info(tr("历史金额"), "${record.amount} ${card.currency}")
            Info(tr("原到期日"), record.before?.toString())
            Info(tr("续期后到期日"), record.after?.toString())
            Info(tr("余额校准"),record.adjustment)
            record.balanceChange?.let { Info(tr("余额变动"), "$it ${card.currency}") }
        }
        Field(tr("备注"), note, 500, sheetField) { note = it }
        val valid = date in card.start..Repo.today
        if (!valid) Hint(tr("流水日期应在 {0} 至今天之间。", card.start))
        else if (record.kind == Kind.RENEW) Hint(tr("修改记录日期不会改变到期日或余额。"))
        TextButton(tr("删除这条流水"), { removing = true }, sheetField,
            colors = ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error))
        Buttons(tr("取消"), tr("保存"), ::close, enabled = valid && !Repo.writing) {
            val next = record.copy(date = date, note = note.trim())
            save(card.copy(records = card.records.map { if (it.id == record.id) next else it }), tr("流水已更新"))
        }
    }
}
