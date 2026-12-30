package top.isld.mysim

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import kotlinx.coroutines.*

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import kotlinx.serialization.Serializable

@Serializable
internal data class WidgetConfig(val mode:Int=0,val cardId:String="",val count:Int=3,val theme:Int=0,
    val visibility:Int=0,val size:Int=100,val opacity:Int=100,val radius:Int=18) {
    fun valid() = mode in 0..3 && count in 3..5 && theme in 0..2 && visibility in 0..2 &&
        size in listOf(85,100,115,130) && opacity in listOf(0,30,60,80,100) && radius in listOf(0,10,18,26,36)
    companion object {
        fun get(id:Int) = runCatching {
            JSON.decodeFromString<WidgetConfig>(Settings.prefs.getString("widget.$id",null) ?: Settings.prefs.getString("widget.0","{}")!!)
        }.getOrNull()?.takeIf { it.valid() } ?: WidgetConfig()
    }
}

@Composable
internal fun WidgetSettings() {
    val context=LocalContext.current
    val ui=LocalUi.current
    val mgr=AppWidgetManager.getInstance(context)
    val ids=listOf(0)+mgr.getAppWidgetIds(ComponentName(context,ExpiryWidget::class.java)).toList()
    var index by remember { mutableIntStateOf(0) }
    val id=ids.getOrElse(index){0}
    var config by remember(id) { mutableStateOf(WidgetConfig.get(id)) }
    val cards=Repo.cards.filter { it.archived==null }
    ListPage(tr("小组件设置"),ui::back) {
        item {
            Group {
                val presets = remember { widgetPresets() }
                if (presets.isNotEmpty()) Choice(tr("套用换机前的小组件样式"),
                    listOf(tr("未选择")) + presets.indices.map { "mySIM #" + (it + 1) }, 0) { i ->
                    presets.getOrNull(i - 1)?.let { config = it }
                }
                Choice(tr("选择小组件"),ids.map { if(it==0) tr("默认设置") else "mySIM #$it" },index){index=it}
                Choice(tr("显示内容"),listOf(tr("最近到期"),tr("指定卡片"),tr("多卡列表"),tr("卡包概览")),config.mode){config=config.copy(mode=it)}
                if(config.mode==1) Choice(tr("指定卡片"),listOf(tr("未选择"))+cards.map{it.listTitle()+" "+it.number.takeLast(4)},cards.indexOfFirst{it.id==config.cardId}+1) {
                    config=config.copy(cardId=cards.getOrNull(it-1)?.id.orEmpty())
                }
                if(config.mode==2) Choice(tr("卡片数量"),listOf("3","4","5"),config.count-3){config=config.copy(count=it+3)}
                Choice(tr("号码显示"),listOf(tr("跟随首页"),tr("隐藏号码"),tr("显示号码")),config.visibility){config=config.copy(visibility=it)}
                Choice(tr("主题"),listOf(tr("跟随系统"),tr("浅色"),tr("深色")),config.theme){config=config.copy(theme=it)}
                val sizes=listOf(85,100,115,130)
                val opacity=listOf(0,30,60,80,100)
                val corners=listOf(0,10,18,26,36)
                Choice(tr("字号"),sizes.map { "$it%" },sizes.indexOf(config.size)){config=config.copy(size=sizes[it])}
                Choice(tr("背景不透明度"),opacity.map { "$it%" },opacity.indexOf(config.opacity)){config=config.copy(opacity=opacity[it])}
                Choice(tr("圆角"),corners.map { "$it dp" },corners.indexOf(config.radius)){config=config.copy(radius=corners[it])}
            }
            Hint(tr("默认设置用于未单独配置的组件。多卡列表请拉高组件，点击列表行打开对应卡片。"))
            TextButton(tr("立即刷新全部小组件"),{
                Repo.updateWidgets()
                ui.toast(tr("已刷新"))
            },sheetField.padding(horizontal=12.dp))
            TextButton(tr("保存并刷新"),{
                Settings.prefs.edit().putString("widget.$id",JSON.encodeToString(WidgetConfig.serializer(),config)).apply()
                Settings.changed()
                Repo.updateWidgets()
                ui.toast(tr("已刷新"))
            },sheetField.padding(horizontal=12.dp),enabled=config.mode!=1||cards.any{it.id==config.cardId},colors=ButtonDefaults.textButtonColorsPrimary())
            if(id!=0) TextButton(tr("恢复默认"),{
                Settings.prefs.edit().remove("widget.$id").apply()
                config=WidgetConfig.get(0)
                Repo.updateWidgets()
            },sheetField.padding(horizontal=12.dp))
        }
    }
}
