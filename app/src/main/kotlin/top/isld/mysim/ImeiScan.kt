package top.isld.mysim

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.preference.ArrowPreference

internal fun parseImei(text: String): String? {
    val value = text.trim().replace(Regex("(?i)^IMEI(?:[12]|\\s+[12])?\\s*[:：=]?\\s*"), "")
        .replace(" ", "").replace("-", "")
    return value.takeIf(::validImei)
}

@Composable
internal fun ImeiImport(onRead: (String) -> Unit) {
    val context = LocalContext.current
    val ui = LocalUi.current
    val scope = rememberCoroutineScope()
    var scanning by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) scanning = true else ui.toast(tr("未授权相机，可从图片识别"))
    }
    val image = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val value = withContext(Dispatchers.IO) { runCatching { Images.imei(Images.read(context, uri)) }.getOrNull() }
            if (value == null) ui.toast(tr("未识别到有效 IMEI")) else onRead(value)
        }
    }
    ArrowPreference(title = tr("扫描 IMEI 条形码"), onClick = {
        if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) scanning = true
        else permission.launch(Manifest.permission.CAMERA)
    })
    ArrowPreference(title = tr("从图片识别 IMEI"), onClick = { image.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
    Sheet(scanning, tr("扫描 IMEI 条形码"), { scanning = false }) {
        if (scanning) {
            Column {
                CameraCode(true) { value -> scanning = false; onRead(value); true }
            }
        }
    }
}
