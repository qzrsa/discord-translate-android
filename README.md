# Discord 翻译+（安卓 Xposed 模块）

在 Discord 安卓版里给英文（以及俄语、日语、韩语等非中文）消息**就地追加一行中文译文**，不改变原有排版，也不需要复制粘贴。

基于 [libxposed](https://github.com/LSPosed/LibXposed) API 102 开发，需要 **LSPosed 2.1.x** 与 root 环境。

---

## 功能

- **就地译文**：译文显示在原消息下方，颜色略淡、字号略小，跟随消息滚动与复用
- **自动跳过**：已经含中文的消息、纯表情、纯链接、纯代码块不会发请求
- **多协议支持**：OpenAI 兼容（`/chat/completions`）、OpenAI Responses（`/responses`）、Anthropic Messages（`/messages`）
- **内置平台预设**：硅基流动、火山方舟、DeepSeek、OpenAI、Anthropic、自定义
- **设置页即时生效**：改完配置不用重启手机，模块做热重载，可滚动到旧消息自动补翻
- **长消息阈值可调**：单条翻译上限、超长跳过阈值都能拖动滑块或手填（默认 4000 / 8000 字）
- **悬浮球开关**：在 Discord 里一键开关自动翻译，不用来回切应用
- **失败自愈**：网络抖动导致的失败会在冷却后自动重试，不会永久卡在「翻译中…」

## 环境要求

| 项目 | 要求 |
|---|---|
| 系统 | Android 8.0+（minSdk 26） |
| Root | Magisk / KernelSU / APatch 任一 |
| 框架 | **LSPosed 2.1.x**（必须支持 libxposed API 102；老版 EdXposed 不可用） |
| Discord | 已验证 356.9 版本；更早版本未测，方法名可能不同 |
| 编译 | JDK 17、compileSdk 37（`io.github.libxposed:service:102.0.0` 强制要求） |

> 没有 LSPosed 时，设置页仍可打开并保存配置，但 Discord 内不会翻译，状态栏会显示「未连接 LSPosed」。

## 安装

1. 从 [Releases](https://github.com/qzrsa/discord-translate-android/releases) 下载 APK（或自行编译），安装到手机
2. 打开 **LSPosed** → 模块 → 启用「Discord 翻译+」
3. 作用域只勾选 **Discord**
4. 强制停止一次 Discord（或重启 Discord），重新打开
5. 打开本模块的设置页，填写翻译接口 → 保存并应用

## 配置

在设置页「翻译服务」里选平台预设，或手填：

| 字段 | 说明 |
|---|---|
| API 地址 | 填到 `/v1` 这一级，端点会按协议自动补全（例如 `https://api.siliconflow.cn/v1`） |
| API 密钥 | 只保存在本机，不会上传 |
| 模型 | 例如 `deepseek-ai/DeepSeek-V4-Flash`、`deepseek-chat`、`gpt-4o-mini` |

保存后可以在「验证配置」里点**翻译样例**，确认接口通不通。

## 长消息处理

Discord 单条消息上限是 2000 字，所以默认值（4000 / 8000）实际上等于不限制。

- **单条翻译上限**：超出的部分不送翻译，译文末尾会注明「…（原文 N 字，仅译前 M 字）」
- **超过多少字直接跳过**：公告、长文整条不翻，省流量也省时间

两个值都能拖动滑块或直接输入数字，互相联动。

## 已知限制

- **引用预览、链接卡片、投票（embed）里的文字暂不翻译**：新版 Discord 把这些内容的方法名混淆了，当前版本只覆盖消息正文
- 极少数情况下，刚发出的一条消息写入译文后不会立刻重绘，手指轻滑一下即可显示
- 依赖 Discord 内部类 `MessageContentView`，Discord 大版本更新后可能需要适配

## 从源码构建

```bash
git clone https://github.com/qzrsa/discord-translate-android.git
cd discord-translate-android
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

需要本地安装 **SDK Platform 37**。`local.properties` 里的 `sdk.dir` 由 Android Studio 自动生成，不要提交。

## 隐私说明

- API 密钥、模型、接口地址只存在本机，不会写入日志，也不会发到作者这里
- 只有被判定为「需要翻译」的消息正文才会发往**你自己配置的**第三方翻译接口
- 关闭自动翻译或清空 API 地址即停止外发

## 免责声明

本项目仅供个人学习与自用。使用第三方翻译接口产生的一切费用、以及账号相关的风险，由使用者自行承担。请遵守 Discord 服务条款与当地法律法规。

## License

[MIT](LICENSE)
