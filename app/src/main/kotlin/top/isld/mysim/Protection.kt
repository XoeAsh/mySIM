package top.isld.mysim

import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.activity.compose.LocalActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.KeyboardType
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal object LocalSecrets {
    private const val ALIAS = "mysim-private-v1"
    @Synchronized private fun key(): SecretKey {
        val vault = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (vault.getKey(ALIAS,null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance("AES","AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    fun seal(label: String, value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        cipher.updateAAD(label.toByteArray())
        return Base64.encodeToString(cipher.iv + cipher.doFinal(value.toByteArray()),Base64.NO_WRAP)
    }
    fun read(label: String, encoded: String): String {
        val bytes = Base64.decode(encoded,Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes,0,12))
        cipher.updateAAD(label.toByteArray())
        return cipher.doFinal(bytes,12,bytes.size-12).decodeToString()
    }
}

internal object Protection {
    var rules by mutableStateOf(setOf<String>())
    var passed by mutableStateOf(setOf<String>())
    fun init() { rules = Settings.prefs.getStringSet("locks",emptySet()).orEmpty().toSet() }
    fun allowed(key: String) = key !in rules || key in passed
    fun change(key: String, enabled: Boolean) {
        rules = if (enabled) rules + key else rules - key
        passed = passed - key
        Settings.prefs.edit().putStringSet("locks",rules).apply()
        Settings.changed()
        if (key == "numbers" || key == "app") Settings.showNumbers(false)
        Repo.updateWidgets()
    }
}

internal class Verification(private val activity: MainActivity) {
    private var pending: (() -> Unit)? = null
    private var signal: CancellationSignal? = null
    private val launcher = activity.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        finish(it.resultCode == android.app.Activity.RESULT_OK)
    }
    private fun finish(ok: Boolean) {
        val action = pending
        pending = null
        signal = null
        if (ok && !activity.isDestroyed && !activity.isFinishing) {
            if ("app" in Protection.rules) Protection.passed = Protection.passed + "app"
            action?.invoke()
        }
    }
    fun cancel() { pending = null; signal?.cancel(); signal = null }
    @Suppress("DEPRECATION")
    fun ask(action: () -> Unit) {
        if (pending != null) return
        val km = activity.getSystemService(KeyguardManager::class.java)
        val title = tr("验证身份")
        pending = action
        val launched = runCatching {
            check(km.isDeviceSecure)
            if (Build.VERSION.SDK_INT >= 30) {
                val token = CancellationSignal()
                signal = token
                BiometricPrompt.Builder(activity).setTitle("mySIM · $title")
                    .setAllowedAuthenticators(Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL)
                    .build().authenticate(token,activity.mainExecutor,object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { finish(true) }
                        override fun onAuthenticationError(code: Int, message: CharSequence) { finish(false) }
                    })
            } else launcher.launch(requireNotNull(km.createConfirmDeviceCredentialIntent(title,"mySIM")))
        }
        if (launched.isFailure) {
            finish(false)
            android.widget.Toast.makeText(activity,tr("请先设置系统锁屏密码"),android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
internal fun RequireAccess(vararg scopes: String, content: @Composable () -> Unit) {
    val activity = LocalActivity.current as MainActivity
    val missing = scopes.filterNot(Protection::allowed)
    // 切到系统文件选择器后需再次验证，保留草稿和 ActivityResult 的注册键。
    val state = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    if (missing.isEmpty()) state.SaveableStateProvider("verified") { content() }
    else {
        Secure(true)
        val ui = LocalUi.current
        fun verify() = activity.verification.ask { Protection.passed = Protection.passed + missing }
        if ("app" in missing) LaunchedEffect(Unit) { verify() }
        ListPage("mySIM",if ("app" in missing) null else ui::back) {
            item { Group { ArrowPreference(title = tr("验证身份"), summary = tr("使用指纹或系统锁屏密码"),onClick = ::verify) } }
        }
    }
}

@Composable
internal fun SecurityPage() {
    val activity = LocalActivity.current as MainActivity
    val ui = LocalUi.current
    ListPage(tr("应用锁与验证"),ui::back) {
        item {
            Group {
                listOf("app" to tr("打开应用"),"numbers" to tr("查看完整号码"),"activation" to tr("激活信息"),"export" to tr("备份与恢复")).forEach { (key,label) ->
                    SwitchPreference(title=label,checked=key in Protection.rules,onCheckedChange={ on ->
                        activity.verification.ask { Protection.change(key,on) }
                    })
                }
            }
            Hint(tr("切到后台后重新验证。启用应用锁或号码验证时，桌面小组件始终遮挡号码。"))
        }
    }
}

internal fun decodePrivateFields(raw: String): List<String> {
    val values = if (raw.startsWith("[")) JSON.decodeFromString<List<String>>(raw)
        else raw.split('|') + listOf("", "")
    require(values.size == 6)
    return values
}

internal fun validPrivateFields(values: List<String>): Boolean = values.size == 6 &&
    values.take(4).withIndex().all { (i, s) ->
        s.isEmpty() || s.all { it in '0'..'9' } && (if (i < 2) s.length in 4..8 else s.length == 8)
    } && values[4].length <= 80 && values[5].length <= 1000

@Composable
internal fun CodesEntry(card: Card) {
    val ui = LocalUi.current
    val activity = LocalActivity.current as MainActivity
    var values by remember(card.id) { mutableStateOf<List<String>?>(null) }
    val label = "codes." + card.id
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { values = null }
    ArrowPreference(title=tr("PIN / PUK 与保密资料"),summary=tr("仅完整加密备份包含保密资料"),onClick={
        activity.verification.ask {
            runCatching {
                Settings.prefs.getString(label,null)?.let { decodePrivateFields(LocalSecrets.read(label,it)) } ?: List(6) { "" }
            }.onSuccess { values = it }.onFailure { ui.toast(tr("无法解密本机资料")) }
        }
    })
    val list = values ?: return
    Secure(true)
    Sheet(true,tr("PIN / PUK 与保密资料"),{values=null}) {
        listOf("PIN 1","PIN 2","PUK 1","PUK 2").forEachIndexed { i, name ->
            Field(name,list[i],8,sheetField,KeyboardType.Number) { input ->
                values = list.toMutableList().apply { this[i] = input.filter(Char::isDigit) }
            }
        }
        Field(tr("SIM 卡序列号"),list[4],80,sheetField) { text ->
            values = list.toMutableList().apply { this[4] = text }
        }
        Field(tr("运营商账户备注"),list[5],1000,sheetField,multiline=true) { text ->
            values = list.toMutableList().apply { this[5] = text }
        }
        if (card.archived!=null) Hint(tr("已归档，恢复卡片后可修改。"))
        Hint(tr("可留空。PIN 为 4 至 8 位数字，PUK 为 8 位数字。完整导出时需再次验证身份。"))
        Buttons(tr("取消"),tr("保存"),{values=null},validPrivateFields(list) && card.archived==null) {
            runCatching {
                check(Repo.find(card.id)?.let { it.archived==null } == true)
                val edit = Settings.prefs.edit()
                if (list.all(String::isBlank)) edit.remove(label) else edit.putString(label,LocalSecrets.seal(label,JSON.encodeToString(list)))
                check(edit.commit())
            }.onSuccess { Settings.changed(); values=null; ui.toast(tr("已保存")) }.onFailure { ui.toast(tr("保存失败")) }
        }
    }
}
