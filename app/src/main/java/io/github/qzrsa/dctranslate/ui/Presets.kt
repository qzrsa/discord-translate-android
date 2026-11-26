package io.github.qzrsa.dctranslate.ui

import io.github.qzrsa.dctranslate.core.Config

/** 常见中转/官方平台的预置参数，选中后只改 URL、模型与协议，不动用户的密钥。 */
data class ProviderPreset(
    val id: String,
    val name: String,
    val apiUrl: String,
    val model: String,
    val protocol: String,
    val hint: String,
)

val providerPresets = listOf(
    ProviderPreset(
        id = "siliconflow",
        name = "硅基流动",
        apiUrl = "https://api.siliconflow.cn/v1",
        model = "deepseek-ai/DeepSeek-V3",
        protocol = Config.PROTOCOL_OPENAI,
        hint = "国内直连，免费额度可用来试水",
    ),
    ProviderPreset(
        id = "volcengine",
        name = "火山方舟",
        apiUrl = "https://ark.cn-beijing.volces.com/api/v3",
        model = "ep-20250101000000-xxxxx",
        protocol = Config.PROTOCOL_OPENAI,
        hint = "模型名填控制台的接入点 ID（ep- 开头）",
    ),
    ProviderPreset(
        id = "deepseek",
        name = "DeepSeek",
        apiUrl = "https://api.deepseek.com/v1",
        model = "deepseek-chat",
        protocol = Config.PROTOCOL_OPENAI,
        hint = "官方接口，便宜且稳定",
    ),
    ProviderPreset(
        id = "openai",
        name = "OpenAI",
        apiUrl = "https://api.openai.com/v1",
        model = "gpt-4o-mini",
        protocol = Config.PROTOCOL_OPENAI,
        hint = "需要可用的网络环境",
    ),
    ProviderPreset(
        id = "anthropic",
        name = "Anthropic",
        apiUrl = "https://api.anthropic.com/v1",
        model = "claude-3-5-haiku-latest",
        protocol = Config.PROTOCOL_ANTHROPIC,
        hint = "走 Messages 协议，密钥放在 x-api-key",
    ),
    ProviderPreset(
        id = "custom",
        name = "自定义",
        apiUrl = "",
        model = "",
        protocol = Config.PROTOCOL_OPENAI,
        hint = "任意 OpenAI 兼容网关均可",
    ),
)

val protocolOptions = listOf(
    Config.PROTOCOL_OPENAI to "OpenAI 兼容（/chat/completions）",
    Config.PROTOCOL_RESPONSES to "OpenAI Responses（/responses）",
    Config.PROTOCOL_ANTHROPIC to "Anthropic Messages（/messages）",
)

val chipStyleOptions = listOf(
    Config.CHIP_PILL to "标记",
    Config.CHIP_ICON to "简洁",
    Config.CHIP_OFF to "关闭",
)

fun presetOf(apiUrl: String, protocol: String): String {
    val exact = providerPresets.firstOrNull { it.apiUrl.isNotEmpty() && it.apiUrl == apiUrl }
    if (exact != null) return exact.id
    return if (apiUrl.isEmpty()) "custom" else "custom"
}
