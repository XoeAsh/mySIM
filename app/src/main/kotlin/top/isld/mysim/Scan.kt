package top.isld.mysim

import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.PlanarYUVLuminanceSource
import java.util.concurrent.Executors
import top.yukonga.miuix.kmp.basic.Card as MiuixCard

@Composable
fun ScanPage() {
    val ui = LocalUi.current
    ListPage(tr("扫描激活码"), ui::back) {
        item { CameraCode(false) { text ->
            runCatching { Activation.parse(text) }.onSuccess { ui.scanned = it; ui.back() }.isSuccess
        } }
    }
}

@Composable
internal fun CameraCode(imei: Boolean, onRead: (String) -> Boolean) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var hint by remember { mutableStateOf(if (imei) tr("将 IMEI 条形码置于画面中央") else tr("将 eSIM 激活二维码置于画面中央")) }
    val receive by androidx.compose.runtime.rememberUpdatedState(onRead)
    var finished by remember { mutableStateOf(false) }
    val view = remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    Secure(true)
    DisposableEffect(owner) {
        val worker = Executors.newSingleThreadExecutor()
        val controller = LifecycleCameraController(context)
        controller.cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
        controller.setEnabledUseCases(LifecycleCameraController.IMAGE_ANALYSIS)
        controller.imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
        controller.setImageAnalysisAnalyzer(worker) { frame ->
            val text = frame.use { runCatching { it.code(imei) }.getOrNull() }
            if (text != null) view.post {
                if (finished) return@post
                if (receive(text)) finished = true
                else hint = tr("这不是支持的 eSIM 激活码，请换一个二维码")
            }
        }
        controller.initializationFuture.addListener({
            if (!runCatching { controller.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) }.getOrDefault(false)) hint = tr("相机不可用，请返回后从图片识别")
        }, androidx.core.content.ContextCompat.getMainExecutor(context))
        runCatching { controller.bindToLifecycle(owner); view.controller = controller }.onFailure { hint = tr("相机不可用，请返回后从图片识别") }
        onDispose { finished = true; view.controller = null; controller.unbind(); worker.shutdown() }
    }
    MiuixCard(Modifier.fillMaxWidth().padding(12.dp)) { AndroidView({ view }, Modifier.fillMaxWidth().height(360.dp)) }
    Hint(hint)
}

private fun ImageProxy.code(imei: Boolean): String? {
    val plane = planes[0]
    val data = ByteArray(plane.buffer.remaining()).also { plane.buffer.get(it) }
    val source = PlanarYUVLuminanceSource(data, plane.rowStride, height, 0, 0, width, height, false)
    return if (imei) Images.imei(source) else Images.scan(source)
}
