package io.github.qzrsa.dctranslate.ui

import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import io.github.qzrsa.dctranslate.core.Config
import io.github.qzrsa.dctranslate.translate.ApiTester
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 界面上的全部可编辑字段。 */
data class SettingsUi(
    val enabled: Boolean = true,
    val apiUrl: String = "",
    val apiKey: String = "",
    val model: String = "",
    val protocol: String = Config.PROTOCOL_OPENAI,
    val targetLang: String = Config.DEF_TARGET_LANG,
    val prefix: String = "",
    val chipStyle: String = Config.CHIP_PILL,
    val replies: Boolean = true,
    val embeds: Boolean = true,
    val polls: Boolean = true,
    val bubble: Boolean = false,
    val timeoutMs: String = "30000",
    val concurrency: String = "4",
    val extraHeaders: String = "",
    val systemPrompt: String = Config.DEF_SYSTEM_PROMPT,
    val maxChars: String = Config.DEF_MAX_CHARS.toString(),
    val skipChars: String = Config.DEF_SKIP_CHARS.toString(),
) {
    fun toSnapshot(): Config.Snapshot = Config.Snapshot(
        enabled, apiUrl, apiKey, model, protocol, targetLang, systemPrompt, extraHeaders, prefix,
        chipStyle,
        timeoutMs.toIntOrNull() ?: Config.DEF_TIMEOUT_MS,
        concurrency.toIntOrNull() ?: Config.DEF_CONCURRENCY,
        replies, embeds, polls, bubble,
        maxChars.toIntOrNull() ?: Config.DEF_MAX_CHARS,
        skipChars.toIntOrNull() ?: Config.DEF_SKIP_CHARS,
    )
}

class SettingsActivity : ComponentActivity(), XposedServiceHelper.OnServiceListener {

    private var ui by mutableStateOf(SettingsUi())
    private var loaded by mutableStateOf<SettingsUi?>(null)
    private var serviceState by mutableStateOf(ServiceState.CONNECTING)
    private var framework by mutableStateOf<String?>(null)
    private var saving by mutableStateOf(false)
    private var testing by mutableStateOf(false)
    private var outcome by mutableStateOf<TestOutcome?>(null)

    private var service: XposedService? = null
    private var prefs: SharedPreferences? = null

    /** 未连接框架时的本地暂存（启用模块后自动同步到框架）。 */
    private val draft: SharedPreferences by lazy {
        getSharedPreferences("dct_draft", MODE_PRIVATE)
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    /** 框架绑定是异步的；若短暂等待后仍无回调，就按未连接处理，避免一直显示「连接中」。 */
    private val connectTimeout = Runnable {
        if (serviceState == ServiceState.CONNECTING) {
            serviceState = ServiceState.DISCONNECTED
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        FrameworkClient.add(this)
        mainHandler.postDelayed(connectTimeout, 2500L)

        if (draft.getBoolean(KEY_DRAFT_SAVED, false)) {
            val value = readUi(draft)
            ui = value
            loaded = value
        }

        setContent {
            DCTranslateTheme {
                val snackbar = remember { SnackbarHostState() }
                SettingsScreen(
                    state = ui,
                    onState = { ui = it },
                    service = serviceState,
                    framework = framework,
                    saving = saving,
                    dirty = loaded != null && loaded != ui,
                    testing = testing,
                    testOutcome = outcome,
                    snackbar = snackbar,
                    onSave = { save(snackbar) },
                    onTest = { connection -> runTest(connection) },
                    onStartBubble = { startBubble() },
                    onOverlayPermission = { openOverlaySettings() },
                    onOpenManager = { openLsposedManager() },
                )
            }
        }
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(connectTimeout)
        FrameworkClient.remove(this)
        super.onDestroy()
    }

    override fun onServiceBind(service: XposedService) {
        mainHandler.removeCallbacks(connectTimeout)
        runOnUiThread {
            this.service = service
            serviceState = ServiceState.CONNECTED
            framework = buildString {
                append(service.frameworkName.ifBlank { "LSPosed" })
                append(' ')
                append(service.frameworkVersion)
                append(" · API ")
                append(service.apiVersion)
            }
            try {
                prefs = service.getRemotePreferences(Config.GROUP)
                val pendingDraft = draft.getBoolean(KEY_DRAFT_SAVED, false)
                if (pendingDraft) {
                    // 之前在本机暂存过配置：推到框架并保留界面上的编辑内容
                    writeRemote(prefs!!, ui)
                    draft.edit().putBoolean(KEY_DRAFT_SAVED, false).apply()
                    loaded = ui
                } else {
                    val value = readUi(prefs!!)
                    ui = value
                    loaded = value
                }
            } catch (t: Throwable) {
                serviceState = ServiceState.DISCONNECTED
                framework = "读取配置失败：${t.javaClass.simpleName}"
            }
        }
    }

    override fun onServiceDied(service: XposedService) {
        runOnUiThread {
            if (this.service !== service) return@runOnUiThread
            this.service = null
            prefs = null
            serviceState = ServiceState.DISCONNECTED
            framework = null
        }
    }

    private fun readUi(p: SharedPreferences): SettingsUi {
        fun s(key: String, def: String): String = p.getString(key, def) ?: def
        fun b(key: String, def: Boolean): Boolean = p.getBoolean(key, def)
        fun i(key: String, def: Int): Int = p.getInt(key, def)
        return SettingsUi(
            enabled = b(Config.KEY_ENABLED, true),
            apiUrl = s(Config.KEY_API_URL, Config.DEF_API_URL),
            apiKey = s(Config.KEY_API_KEY, Config.DEF_API_KEY),
            model = s(Config.KEY_MODEL, Config.DEF_MODEL),
            protocol = s(Config.KEY_PROTOCOL, Config.DEF_PROTOCOL),
            targetLang = s(Config.KEY_TARGET_LANG, Config.DEF_TARGET_LANG),
            prefix = s(Config.KEY_PREFIX, Config.DEF_PREFIX),
            chipStyle = s(Config.KEY_CHIP_STYLE, Config.DEF_CHIP_STYLE),
            replies = b(Config.KEY_REPLIES, true),
            embeds = b(Config.KEY_EMBEDS, true),
            polls = b(Config.KEY_POLLS, true),
            bubble = b(Config.KEY_BUBBLE, false),
            timeoutMs = i(Config.KEY_TIMEOUT_MS, Config.DEF_TIMEOUT_MS).toString(),
            concurrency = i(Config.KEY_CONCURRENCY, Config.DEF_CONCURRENCY).toString(),
            extraHeaders = s(Config.KEY_EXTRA_HEADERS, Config.DEF_EXTRA_HEADERS),
            systemPrompt = s(Config.KEY_SYSTEM_PROMPT, Config.DEF_SYSTEM_PROMPT),
            maxChars = i(Config.KEY_MAX_CHARS, Config.DEF_MAX_CHARS).toString(),
            skipChars = i(Config.KEY_SKIP_CHARS, Config.DEF_SKIP_CHARS).toString(),
        )
    }

    private fun save(snackbar: SnackbarHostState) {
        val value = ui
        saving = true
        lifecycleScope.launch {
            val applied = withContext(Dispatchers.IO) {
                // 无论是否连上框架，都先在本机留一份草稿
                writeLocalDraft(value)
                val currentService = service ?: return@withContext -2
                val p = prefs ?: return@withContext -2
                if (!writeRemote(p, value)) return@withContext -1
                draft.edit().putBoolean(KEY_DRAFT_SAVED, false).apply()
                hotReload(currentService)
            }
            saving = false
            when {
                applied >= 0 -> {
                    loaded = value
                    snackbar.showSnackbar(
                        if (applied > 0) "已保存并热应用到 $applied 个 Discord 进程"
                        else "已保存；启动 Discord 后生效"
                    )
                }
                applied == -2 -> {
                    loaded = value
                    snackbar.showSnackbar("已暂存到本机；在 LSPosed 启用模块后会自动同步")
                }
                else -> snackbar.showSnackbar("保存失败，请检查框架连接")
            }
        }
    }

    private fun writeLocalDraft(value: SettingsUi) {
        try {
            writeInto(draft, value).putBoolean(KEY_DRAFT_SAVED, true).commit()
        } catch (t: Throwable) {
            // 忽略
        }
    }

    private fun writeRemote(p: SharedPreferences, value: SettingsUi): Boolean = try {
        writeInto(p, value).commit()
    } catch (t: Throwable) {
        false
    }

    private fun writeInto(p: SharedPreferences, value: SettingsUi): SharedPreferences.Editor =
        p.edit()
            .putBoolean(Config.KEY_ENABLED, value.enabled)
            .putString(Config.KEY_API_URL, value.apiUrl.trim())
            .putString(Config.KEY_API_KEY, value.apiKey.trim())
            .putString(Config.KEY_MODEL, value.model.trim())
            .putString(Config.KEY_PROTOCOL, value.protocol)
            .putString(Config.KEY_TARGET_LANG, value.targetLang.trim())
            .putString(Config.KEY_PREFIX, value.prefix)
            .putString(Config.KEY_CHIP_STYLE, value.chipStyle)
            .putBoolean(Config.KEY_REPLIES, value.replies)
            .putBoolean(Config.KEY_EMBEDS, value.embeds)
            .putBoolean(Config.KEY_POLLS, value.polls)
            .putBoolean(Config.KEY_BUBBLE, value.bubble)
            .putInt(Config.KEY_TIMEOUT_MS, value.timeoutMs.toIntOrNull() ?: Config.DEF_TIMEOUT_MS)
            .putInt(Config.KEY_CONCURRENCY, value.concurrency.toIntOrNull() ?: Config.DEF_CONCURRENCY)
            .putString(Config.KEY_EXTRA_HEADERS, value.extraHeaders)
            .putString(Config.KEY_SYSTEM_PROMPT, value.systemPrompt)
            .putInt(Config.KEY_MAX_CHARS, value.maxChars.toIntOrNull() ?: Config.DEF_MAX_CHARS)
            .putInt(Config.KEY_SKIP_CHARS, value.skipChars.toIntOrNull() ?: Config.DEF_SKIP_CHARS)

    private fun hotReload(currentService: XposedService): Int {
        val targets = try {
            currentService.runningTargets.orEmpty()
        } catch (t: Throwable) {
            emptyList()
        }
        var count = 0
        for (target in targets) {
            val processName = try {
                target.processName
            } catch (t: Throwable) {
                null
            } ?: continue
            if (!processName.startsWith("com.discord")) continue
            try {
                currentService.hotReloadModule(target, Bundle()) { _, _ -> }
                count++
            } catch (t: Throwable) {
                // 忽略单个进程失败
            }
        }
        return count
    }

    private fun runTest(connection: Boolean) {
        if (testing) return
        testing = true
        outcome = null
        val snapshot = ui.toSnapshot()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                if (connection) ApiTester.testConnection(snapshot)
                else ApiTester.translate(snapshot, ApiTester.DEFAULT_TEST_TEXT)
            }
            testing = false
            outcome = TestOutcome(
                ok = result.ok,
                title = if (result.ok) "成功 · ${result.elapsedMs} ms" else result.message,
                detail = result.translated,
            )
        }
    }

    private fun startBubble() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_SHORT).show()
            openOverlaySettings()
            return
        }
        val intent = Intent(this, BubbleService::class.java)
        startForegroundService(intent)
        Toast.makeText(this, "悬浮球已开启", Toast.LENGTH_SHORT).show()
    }

    private fun openOverlaySettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName"),
                )
            )
        } catch (t: Throwable) {
            Toast.makeText(this, "无法打开悬浮窗设置", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openLsposedManager() {
        val pkg = "org.lsposed.manager"
        for (cls in listOf(
            "$pkg.ui.activity.MainActivity",
            "$pkg.ui.activity.SplashActivity",
        )) {
            try {
                startActivity(Intent().setClassName(pkg, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (t: Throwable) {
                // 试下一个
            }
        }
        try {
            val launch = packageManager.getLaunchIntentForPackage(pkg)
            if (launch != null) {
                startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            }
        } catch (t: Throwable) {
            // 落到下面的提示
        }
        Toast.makeText(this, "未找到 LSPosed 管理器，请从桌面或通知打开", Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val KEY_DRAFT_SAVED = "draft_saved"
    }
}
