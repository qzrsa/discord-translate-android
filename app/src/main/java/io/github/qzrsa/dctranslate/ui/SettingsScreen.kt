package io.github.qzrsa.dctranslate.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.ExperimentalMaterial3Api
import io.github.qzrsa.dctranslate.core.Config

enum class ServiceState { CONNECTING, CONNECTED, DISCONNECTED }

data class TestOutcome(val ok: Boolean, val title: String, val detail: String?)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    state: SettingsUi,
    onState: (SettingsUi) -> Unit,
    service: ServiceState,
    framework: String?,
    saving: Boolean,
    dirty: Boolean,
    testing: Boolean,
    testOutcome: TestOutcome?,
    snackbar: SnackbarHostState,
    onSave: () -> Unit,
    onTest: (Boolean) -> Unit,
    onStartBubble: () -> Unit,
    onOverlayPermission: () -> Unit,
    onOpenManager: () -> Unit,
) {
    val listState = rememberLazyListState()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { AppHeader(service = service, framework = framework) },
        bottomBar = {
            SaveBar(
                saving = saving,
                dirty = dirty,
                connected = service == ServiceState.CONNECTED,
                onSave = onSave,
            )
        },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                StatusCard(
                    enabled = state.enabled,
                    onEnabledChange = { onState(state.copy(enabled = it)) },
                    service = service,
                    framework = framework,
                    onOpenManager = onOpenManager,
                )
            }

            item {
                ServiceCard(
                    state = state,
                    onState = onState,
                )
            }

            item {
                DisplayCard(state = state, onState = onState)
            }

            item {
                LengthCard(state = state, onState = onState)
            }

            item {
                AdvancedCard(state = state, onState = onState)
            }

            item {
                TestCard(
                    testing = testing,
                    outcome = testOutcome,
                    onTest = onTest,
                    configured = state.apiUrl.isNotBlank() && state.model.isNotBlank(),
                )
            }

            item {
                BubbleCard(
                    enabled = state.bubble,
                    onEnabledChange = { onState(state.copy(bubble = it)) },
                    onStartBubble = onStartBubble,
                    onOverlayPermission = onOverlayPermission,
                )
            }

            item {
                Text(
                    "隐私提示：开启后，消息正文会发送到上面填写的第三方翻译接口。密钥仅保存在本机，" +
                        "不会写入日志；关闭自动翻译或清空接口地址即停止外发。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/** 吸顶标题栏：自己处理状态栏内边距，避免被系统状态栏压住。 */
@Composable
private fun AppHeader(service: ServiceState, framework: String?) {
    val (dotColor, statusLabel) = when (service) {
        ServiceState.CONNECTED -> BrandColors.Green to "已连接"
        ServiceState.CONNECTING -> BrandColors.Amber to "连接中"
        ServiceState.DISCONNECTED -> BrandColors.Red to "未连接"
    }

    Surface(color = MaterialTheme.colorScheme.background) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFF6F7BFF), Color(0xFF4752C4))
                        )
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "译",
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Discord 翻译+",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    "非中文消息就地显示的实时译文",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Surface(
                shape = RoundedCornerShape(50),
                color = dotColor.copy(alpha = 0.12f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = dotColor,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusCard(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    service: ServiceState,
    framework: String?,
    onOpenManager: () -> Unit,
) {
    val statusColor = when (service) {
        ServiceState.CONNECTED -> BrandColors.Green
        ServiceState.CONNECTING -> BrandColors.Amber
        ServiceState.DISCONNECTED -> BrandColors.Red
    }
    val statusText = when (service) {
        ServiceState.CONNECTED -> "LSPosed 已连接"
        ServiceState.CONNECTING -> "正在连接框架…"
        ServiceState.DISCONNECTED -> "未连接 LSPosed"
    }

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.linearGradient(
                            listOf(
                                BrandColors.Blurple.copy(alpha = 0.16f),
                                BrandColors.Blurple.copy(alpha = 0.04f),
                            )
                        )
                    )
                    .padding(horizontal = 18.dp, vertical = 16.dp)
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(statusColor)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(statusText, style = MaterialTheme.typography.labelLarge, color = statusColor)
                        if (framework != null) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                framework,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (enabled) "自动翻译已开启" else "自动翻译已关闭",
                                style = MaterialTheme.typography.headlineSmall,
                            )
                            Text(
                                if (enabled) "非中文消息会在原位置显示译文" else "消息保持原样，随时可再打开",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = enabled, onCheckedChange = onEnabledChange)
                    }
                }
            }
            if (service != ServiceState.CONNECTED) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "在 LSPosed 中启用本模块并勾选 com.discord 后才能真正生效。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onOpenManager) {
                        Text("打开 LSPosed", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServiceCard(state: SettingsUi, onState: (SettingsUi) -> Unit) {
    var keyVisible by remember { mutableStateOf(false) }
    val selectedPreset = remember(state.apiUrl) { presetOf(state.apiUrl, state.protocol) }
    val preset = providerPresets.firstOrNull { it.id == selectedPreset }

    SectionCard(
        title = "翻译服务",
        subtitle = "填 /v1 级基础地址，端点按协议自动补全",
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            providerPresets.forEach { p ->
                FilterChip(
                    selected = selectedPreset == p.id,
                    onClick = {
                        if (p.id == "custom") {
                            onState(state.copy(protocol = state.protocol))
                        } else {
                            onState(
                                state.copy(
                                    apiUrl = p.apiUrl,
                                    model = p.model,
                                    protocol = p.protocol,
                                )
                            )
                        }
                    },
                    label = { Text(p.name, style = MaterialTheme.typography.labelLarge) },
                    shape = RoundedCornerShape(12.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                )
            }
        }
        if (preset != null && preset.id != "custom") {
            Text(
                preset.hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp)
            )
        }

        Spacer(Modifier.height(14.dp))
        OutlinedTextField(
            value = state.apiUrl,
            onValueChange = { onState(state.copy(apiUrl = it.trim())) },
            label = { Text("API 地址") },
            placeholder = { Text("https://api.example.com/v1") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = state.apiKey,
            onValueChange = { onState(state.copy(apiKey = it.trim())) },
            label = { Text("API 密钥") },
            placeholder = { Text("sk-…") },
            singleLine = true,
            visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            trailingIcon = {
                TextButton(onClick = { keyVisible = !keyVisible }) {
                    Text(if (keyVisible) "隐藏" else "显示", style = MaterialTheme.typography.labelLarge)
                }
            },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = state.model,
            onValueChange = { onState(state.copy(model = it.trim())) },
            label = { Text("模型") },
            placeholder = { Text("deepseek-chat / ep-xxxx / gpt-4o-mini") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DisplayCard(state: SettingsUi, onState: (SettingsUi) -> Unit) {
    SectionCard(title = "显示效果", subtitle = "控制译文的样子与生效范围") {
        OutlinedTextField(
            value = state.targetLang,
            onValueChange = { onState(state.copy(targetLang = it)) },
            label = { Text("目标语言") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = state.prefix,
            onValueChange = { onState(state.copy(prefix = it)) },
            label = { Text("译文前缀（可留空）") },
            placeholder = { Text("例如「译：」") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(16.dp))
        Text("行尾标记", style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            chipStyleOptions.forEach { (value, label) ->
                FilterChip(
                    selected = state.chipStyle == value,
                    onClick = { onState(state.copy(chipStyle = value)) },
                    label = { Text(label, style = MaterialTheme.typography.labelLarge) },
                    shape = RoundedCornerShape(12.dp),
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                )
            }
        }
        Text(
            "译文会显示在原文下方：标记 = 前面加「译 ·」；简洁 = 只用一条竖线；关闭 = 不加任何标记。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp),
        )

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Column(Modifier.padding(vertical = 10.dp)) {
            Text("只翻非中文消息", style = MaterialTheme.typography.bodyLarge)
            Text(
                "已含中文的消息、纯表情与代码块会被自动跳过，避免无意义的请求。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LengthCard(state: SettingsUi, onState: (SettingsUi) -> Unit) {
    val maxValue = state.maxChars.toIntOrNull()?.coerceIn(Config.MIN_MAX_CHARS, 8000) ?: Config.DEF_MAX_CHARS
    val skipValue = state.skipChars.toIntOrNull()?.coerceIn(1000, 20000) ?: Config.DEF_SKIP_CHARS

    SectionCard(title = "长消息", subtitle = "多长的消息还值得翻，可以拖动或直接填") {
        // ---- 单条翻译上限 ----
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("单条翻译上限", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "超出长度的部分不送翻译，译文末尾会注明只译了前多少字",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedTextField(
                value = state.maxChars,
                onValueChange = { onState(state.copy(maxChars = it.filter(Char::isDigit).take(5))) },
                singleLine = true,
                suffix = { Text("字", style = MaterialTheme.typography.labelMedium) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.width(132.dp),
            )
        }
        androidx.compose.material3.Slider(
            value = maxValue.toFloat(),
            onValueChange = {
                val v = (it / 100f).toInt() * 100
                onState(state.copy(maxChars = v.coerceAtLeast(Config.MIN_MAX_CHARS).toString()))
            },
            valueRange = 200f..8000f,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("200", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("8000 字", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(12.dp))

        // ---- 跳过阈值 ----
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("超过多少字直接跳过", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "公告、长文这类整段翻译意义不大，直接不翻，省流量也省时间",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedTextField(
                value = state.skipChars,
                onValueChange = { onState(state.copy(skipChars = it.filter(Char::isDigit).take(6))) },
                singleLine = true,
                suffix = { Text("字", style = MaterialTheme.typography.labelMedium) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.width(132.dp),
            )
        }
        androidx.compose.material3.Slider(
            value = skipValue.toFloat(),
            onValueChange = {
                val v = (it / 500f).toInt() * 500
                onState(state.copy(skipChars = v.coerceIn(500, 30000).toString()))
            },
            valueRange = 1000f..20000f,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("1000", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("20000 字", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Text(
            "Discord 单条消息最多 2000 字，默认值（4000 / 8000）实际等于「不限制」。" +
                "跳过阈值会自动保持在翻译上限之上。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

@Composable
private fun AdvancedCard(state: SettingsUi, onState: (SettingsUi) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var promptOpen by remember { mutableStateOf(false) }
    var protocolOpen by remember { mutableStateOf(false) }
    val protocolLabel = protocolOptions.firstOrNull { it.first == state.protocol }?.second ?: state.protocol

    SectionCard(
        title = "高级",
        subtitle = if (expanded) null else "协议、超时、并发、提示词",
        headerAction = {
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "收起" else "展开", style = MaterialTheme.typography.labelLarge)
            }
        },
    ) {
        if (!expanded) return@SectionCard

        Box {
            OutlinedButton(
                onClick = { protocolOpen = true },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(protocolLabel, style = MaterialTheme.typography.bodyMedium)
            }
            androidx.compose.material3.DropdownMenu(
                expanded = protocolOpen,
                onDismissRequest = { protocolOpen = false },
            ) {
                protocolOptions.forEach { (value, label) ->
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text(label) },
                        onClick = {
                            protocolOpen = false
                            onState(state.copy(protocol = value))
                        },
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = state.timeoutMs,
                onValueChange = { onState(state.copy(timeoutMs = it.filter(Char::isDigit))) },
                label = { Text("超时 ms") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
            )
            OutlinedTextField(
                value = state.concurrency,
                onValueChange = { onState(state.copy(concurrency = it.filter(Char::isDigit))) },
                label = { Text("并发") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = state.extraHeaders,
            onValueChange = { onState(state.copy(extraHeaders = it)) },
            label = { Text("额外请求头（每行 Name: Value）") },
            minLines = 2,
            maxLines = 4,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        )

        Spacer(Modifier.height(10.dp))
        OutlinedButton(
            onClick = { promptOpen = true },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("编辑系统提示词")
        }
    }

    if (promptOpen) {
        PromptDialog(
            value = state.systemPrompt,
            onDismiss = { promptOpen = false },
            onConfirm = {
                onState(state.copy(systemPrompt = it))
                promptOpen = false
            },
        )
    }
}

@Composable
private fun PromptDialog(value: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var draft by remember { mutableStateOf(value) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("系统提示词") },
        text = {
            Column {
                Text(
                    "{lang} 会被目标语言替换；不要删除样式标记 <x1>…</x1> 的规则。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    shape = RoundedCornerShape(12.dp),
                    textStyle = MaterialTheme.typography.bodySmall,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 180.dp, max = 360.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(draft) }) { Text("保存") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { draft = Config.DEF_SYSTEM_PROMPT }) { Text("恢复默认") }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        },
    )
}

@Composable
private fun TestCard(
    testing: Boolean,
    outcome: TestOutcome?,
    onTest: (Boolean) -> Unit,
    configured: Boolean,
) {
    SectionCard(title = "验证配置", subtitle = "保存前先确认接口通不通") {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { onTest(true) },
                enabled = !testing && configured,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text(if (testing) "测试中…" else "测试连接")
            }
            OutlinedButton(
                onClick = { onTest(false) },
                enabled = !testing && configured,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text("翻译样例")
            }
        }
        if (!configured) {
            Text(
                "填写 API 地址与模型后即可测试",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        if (outcome != null) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (outcome.ok) {
                    BrandColors.Green.copy(alpha = 0.10f)
                } else {
                    MaterialTheme.colorScheme.errorContainer
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        outcome.title,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (outcome.ok) BrandColors.Green else MaterialTheme.colorScheme.error,
                    )
                    if (outcome.detail != null) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            outcome.detail,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BubbleCard(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onStartBubble: () -> Unit,
    onOverlayPermission: () -> Unit,
) {
    SectionCard(title = "悬浮球", subtitle = "在 Discord 里一键开关自动翻译") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("启用悬浮球", style = MaterialTheme.typography.bodyLarge)
                Text(
                    "长按悬浮球打开设置，轻点切换开关；首次使用需授予悬浮窗权限。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = enabled, onCheckedChange = onEnabledChange)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = onStartBubble,
                enabled = enabled,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
            ) { Text("显示悬浮球") }
            OutlinedButton(
                onClick = onOverlayPermission,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
            ) { Text("悬浮窗权限") }
        }
    }
}

@Composable
private fun SaveBar(saving: Boolean, dirty: Boolean, connected: Boolean, onSave: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                val pendingLocal = dirty && !connected
                Text(
                    when {
                        saving -> "正在保存…"
                        pendingLocal -> "将暂存到本机，启用模块后自动同步"
                        dirty -> "有未保存的修改"
                        connected -> "配置已同步"
                        else -> "尚未启用模块"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (pendingLocal) BrandColors.Amber
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Button(
                onClick = onSave,
                enabled = !saving && dirty,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = BrandColors.Blurple,
                    contentColor = Color.White,
                ),
            ) {
                Text(
                    when {
                        saving -> "保存中"
                        connected -> "保存并应用"
                        else -> "暂存配置"
                    },
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SectionCard(
    title: String,
    subtitle: String? = null,
    headerAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {    Card(
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    if (subtitle != null) {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                headerAction?.invoke()
            }
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}
