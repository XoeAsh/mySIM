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

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts

@Composable
internal fun OperatorPage() {
    val ui=LocalUi.current
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var editor by remember { mutableStateOf<Operator?>(null) }
    val presets=Repo.library.operators
    val index by rememberLogoIndex(context.assets)
    val builtIn=remember(index,query) { LogoIndex.search(index.orEmpty(),query,"","") }
    ListPage(tr("运营商资料库"),ui::back) {
        item {
            Field(tr("搜索名称、别名或地区"),query,100) {query=it}
            Group { ArrowPreference(title=tr("新建运营商预设"),onClick={editor=Operator(name=query.take(80))}) }
        }
        items(presets.filter { listOf(it.name,it.alias,it.network,it.region).any { s->s.contains(query,true) } }) { op ->
            Group { ArrowPreference(title=op.name,summary=listOf(Dial.country(op.region),op.network,op.method,op.updated).filter(String::isNotBlank).joinToString(" · "),
                startAction={Logo(op.logo)},onClick={editor=op}) }
        }
        item { Hint(tr("内置图标库 · 点按创建可编辑预设")) }
        items(builtIn,key={it.file}) { preset ->
            val logo by produceState("",preset.file) { value=withContext(Dispatchers.IO) {context.assets.encodedLogo(preset).orEmpty()} }
            Group { ArrowPreference(title=preset.name,summary=preset.regionLabel,startAction={Logo(logo)},onClick={
                editor=Operator(name=preset.name.take(80),region=preset.regions.singleOrNull().orEmpty(),alias=preset.brands.joinToString(", ").take(160),logo=logo)
            }) }
        }
    }
    val image=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri->
        if(uri!=null) scope.launch {
            val result=withContext(Dispatchers.IO) {runCatching { Images.thumbnail(Images.read(context,uri)) }}
            result.onSuccess {editor=editor?.copy(logo=it)}.onFailure {ui.toast(tr("图标读取失败"))}
        }
    }
    val seed=editor ?: return
    var delete by remember { mutableStateOf(false) }
    fun store(remove:Boolean) {
        val op=seed.copy(updated=Repo.today.toString(),name=seed.name.trim())
        val list=presets.filterNot { it.key==seed.key } + if(remove) emptyList() else listOf(op)
        Repo.saveLibrary(Repo.library.copy(operators=list)) { if(it) editor=null else ui.toast(tr("请检查地区、MCC / MNC 和名称")) }
    }
    Sheet(true,tr("运营商预设"),{editor=null}) {
        ArrowPreference(title=tr("从相册选择 Logo"),startAction={Logo(seed.logo)},onClick={image.launch(arrayOf("image/*"))})
        Info(tr("资料更新时间"),seed.updated)
        Field(tr("运营商"),seed.name,80) {editor=seed.copy(name=it)}
        Field(tr("别名"),seed.alias,160) {editor=seed.copy(alias=it)}
        Field(tr("地区代码 · 如 HK"),seed.region,2) {editor=seed.copy(region=it.uppercase())}
        Field("MCC / MNC",seed.network,6,type=KeyboardType.Number) {editor=seed.copy(network=it.filter(Char::isDigit))}
        Field(tr("官方网站"),seed.website,256) {editor=seed.copy(website=it)}
        Field(tr("查询余额方式"),seed.query,120) {editor=seed.copy(query=it)}
        Field(tr("续期方式"),seed.method,120) {editor=seed.copy(method=it)}
        Field(tr("充值地址"),seed.recharge,256) {editor=seed.copy(recharge=it)}
        Field(tr("官方应用包名"),seed.appId,160) {editor=seed.copy(appId=it)}
        Field(tr("客服电话"),seed.support,60) {editor=seed.copy(support=it)}
        if(presets.any { it.key==seed.key }) TextButton(tr("删除"),{delete=true},sheetField)
        Buttons(tr("取消"),tr("保存"),{editor=null},seed.name.isNotBlank()&&!Repo.writing) {store(false)}
    }
    Confirm(delete,tr("删除预设？"),tr("已填写的卡片保持不变。"),tr("删除"),{delete=false}) {store(true)}
}
