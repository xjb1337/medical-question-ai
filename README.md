# 医学拍题助手

面向医学课程复习的 Android 拍题与 AI 解析应用。支持多图拍题、自动识别题型、结构化解析、多轮追问、题库管理，并支持任意 OpenAI Chat Completions 兼容接口的多服务商配置。

> 本项目仅用于个人学习与题目理解，不替代教材、临床指南或专业医疗建议。

## 核心功能

### 1. OpenAI 兼容多模型服务
- **9 套开箱预设**：内置 DeepSeek 官方、OpenAI、Google Gemini、OpenRouter、阿里百炼 / 通义千问、硅基流动、智谱 BigModel、月之暗面 Kimi 与自定义 OpenAI 兼容服务。
- **多服务隔离管理**：支持添加、编辑、删除并随时切换多个模型服务，各服务的 API Key 按配置隔离保存（粘贴时自动剥离 `Bearer ` 前缀、空白与零宽字符）。
- **模型拉取与草稿测连**：弹窗内支持一键拉取 `/models` 列表并搜索选型，自动推断多模态识图能力；保存前可直接测试草稿配置连通性与响应延迟。
- **协议与参数自适应**：
  - 自动适配 DeepSeek `thinking`、`OpenAI` 推理模型 `reasoning_effort` / `max_completion_tokens` 与温度参数约束；
  - 流式解析自动拆分 `<think>...</think>` 思维链，避免干扰结构化 JSON 提取；
  - 遇到代理或服务商不支持 `response_format`、`thinking`、`reasoning_effort`、`stream_options` 等参数（HTTP 400/422）时自动降级重试一次。
- **快捷切换与重答**：拍题首页与结果页顶部/底部支持一键弹出快捷面板切换服务、模型与作答深度，结果页支持「换模型重答」。

### 2. 拍题与题目整理
- **相机增强**：基于 CameraX 1.4 的应用内拍照，支持轻触对焦（含对焦框反馈）、双指捏合变焦与 `1×` / `2×` 快捷切换，快门旁集成相册快捷入口与 `N/9` 张数计数。
- **多图编辑**：支持拍照或系统相册导入最多 9 张图片，支持拖动排序、旋转、裁剪（保留原图新增裁剪副本或原位替换）及 EXIF 方向自动校正。
- **文字题便捷输入**：首页支持剪贴板一键粘贴文字题，图/文可单独或混合提交；当前为纯文字模型却包含图片时，提示一键切换已配置的图文模型。
- **题型选择**：自动识别 / 单选题 / 多选题 / 填空题 / 简答题，可手动指定或覆盖。

### 3. 流式解析与自测阅读
- **三档作答深度**：快速（关闭思考）/ 标准（`low`）/ 详细（`high`）。
- **流式解析与取消**：SSE 增量解析并实时预览答案与阶段进度，可随时取消；取消或网络失败不会覆盖已有完整结果。离开结果页、切后台或锁屏自动停止当前任务并保留已生成内容。
- **结构化结果**：答案卡片置顶，并支持**「隐藏/显示答案」自测开关**；依次呈现识别题干、逐图观察与不确定点、选项逐项判定、解题思路、关键知识点、易错点及置信度提示。
- **多轮追问与编辑重答**：结果页底部固定追问栏，追问气泡支持自由选词与一键复制；支持修改题干/题型/图片或换模型重答，「拍摄下一题」按钮随时开启独立草稿。

### 4. 题库、主题与安全
- **题库管理**：支持关键词搜索、「收藏」与「待核对」筛选、纯文本导出与一键清空历史；关闭历史保存后，题库仅保留收藏题目。
- **三态主题**：支持跟随系统 / 白天 / 黑夜 Material 3 主题切换。
- **密钥加密与容错**：API Key 经 `EncryptedSharedPreferences`（AES-256-GCM）与 Android Keystore 加密存储，具备密钥库损坏自动恢复与非法 HTTP 头字符拦截能力，防止崩溃。

## 内置模型服务预设

| 服务商预设 | 默认 Base URL | 默认模型示例 |
| --- | --- | --- |
| DeepSeek 官方 | `https://api.deepseek.com` | `deepseek-flash`、`deepseek-v4-pro` |
| OpenAI | `https://api.openai.com/v1` | `gpt-4.1`、`gpt-4.1-mini`、`gpt-4o`、`o4-mini`、`gpt-5` |
| Google Gemini | `https://generativelanguage.googleapis.com/v1beta/openai` | `gemini-2.5-flash`、`gemini-2.5-pro` |
| OpenRouter | `https://openrouter.ai/api/v1` | `google/gemini-2.5-flash`、`openai/gpt-4.1-mini`、`anthropic/claude-sonnet-4` |
| 阿里百炼 / 通义千问 | `https://dashscope.aliyuncs.com/compatible-mode/v1` | `qwen-vl-max`、`qwen2.5-vl-72b-instruct`、`qwen-plus` |
| 硅基流动 | `https://api.siliconflow.cn/v1` | `Qwen/Qwen2.5-VL-72B-Instruct`、`Pro/deepseek-ai/DeepSeek-V3`、`deepseek-ai/DeepSeek-R1` |
| 智谱 BigModel | `https://open.bigmodel.cn/api/paas/v4` | `glm-4.5v`、`glm-4v-plus`、`glm-4-plus` |
| 月之暗面 Kimi | `https://api.moonshot.cn/v1` | `kimi-latest`、`moonshot-v1-8k-vision-preview` |
| 自定义 OpenAI 兼容 | 手动填写 `https://...` | 自定义输入或通过 `/models` 拉取 |

> Android 端强制启用 HTTPS（`usesCleartextTraffic=false`），不支持明文 `http://` 地址。

## 快速开始

### 方式一：直接下载安装包
前往 [GitHub Releases](https://github.com/xjb1337/medical-question-ai/releases/latest) 下载最新签名版 `medical-question-ai.apk` 安装使用。

### 方式二：从源码构建

**环境要求**
- JDK 17
- Android SDK Platform 35（`minSdk 26` / `targetSdk 35` / `compileSdk 35`）
- Android Studio Ladybug 或更新版本（可选）

**构建与安装**

```bash
export JAVA_HOME="/path/to/jdk-17"
export ANDROID_HOME="/path/to/android-sdk"
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Windows PowerShell：

```powershell
$env:JAVA_HOME="C:\Program Files\Java\jdk-17"
$env:ANDROID_HOME="C:\Users\你的用户名\AppData\Local\Android\Sdk"
.\gradlew.bat assembleDebug
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

也可在仓库根目录创建不提交的 `local.properties` 并写入 `sdk.dir=...`。

### 配置模型服务

1. 进入应用底部「设置」。
2. **使用 DeepSeek 官方**：按「DeepSeek 首次绑定教程」获取密钥，在「密钥与连接」粘贴并保存，可点击「检查连接」与「验证模型」。
3. **添加 OpenAI 兼容服务**：点击「模型服务（OpenAI 兼容）」右上角「添加」，点选服务商预设（或选「自定义 OpenAI 兼容」填写 Base URL），粘贴 API Key，输入模型 ID 或点击「拉取」从 `/models` 选型，测试连接后点击「保存配置」。

## 技术栈

| 层次 | 技术 |
| --- | --- |
| 语言与界面 | Kotlin 1.9.24、Jetpack Compose（BOM `2024.09.03`）、Material 3、Navigation Compose 2.8.3 |
| 相机 | CameraX 1.4.0 |
| 本地存储 | Room 2.6.1（KSP）、Kotlin Flow、Coroutines 1.8.1 |
| 网络请求 | OkHttp 4.12.0、OpenAI Chat Completions 兼容协议 |
| 图片处理 | Coil 2.7.0、ExifInterface 1.3.7、Android Bitmap |
| 安全存储 | AndroidX Security Crypto（`EncryptedSharedPreferences` / AES-256-GCM） |
| 构建工具 | Gradle 8.9、AGP 8.7.3、JDK 17 |

- 包名：`com.xjb.medicalquestionai`

## 项目结构

```text
app/src/main/java/com/xjb/medicalquestionai/
├── MainActivity.kt                 # 入口与导航宿主
├── MainViewModel.kt                # 页面状态、流式任务与草稿编排
├── HistoryCoordinator.kt           # 历史筛选与文本导出
├── SettingsCoordinator.kt          # 服务配置校验、测连与持久化协调
├── data/
│   ├── Models.kt                   # 领域模型、草稿与状态定义
│   ├── ProviderCatalog.kt          # 9 套 OpenAI 兼容预设与推理协议推断
│   ├── ModelCatalog.kt             # 官方模型能力与 Base URL 判定
│   ├── DeepSeekClient.kt           # Chat Completions 客户端、SSE 流与兼容降级
│   ├── SseParser.kt                # 增量 UTF-8 / SSE 解析器
│   ├── ThinkTagSplitter.kt         # <think> 思维链流式拆分器
│   ├── QuestionAnalyzer.kt         # 提示词构建、解析与多轮追问协调
│   ├── AnalysisResultParser.kt     # 结构化 JSON 解析与容错
│   ├── PreviewJsonParser.kt        # 流式过程答案预览解析
│   ├── QuestionDatabase.kt         # Room 实体、DAO 与本地仓库
│   ├── ImageStore.kt               # 图片导入、缩放压缩、旋转与裁剪
│   ├── AnswerMode.kt / ThemeMode.kt# 作答深度与三态主题枚举
│   ├── SettingsMigrations.kt       # 旧版模型配置幂等迁移
│   ├── SettingsRepository.kt       # 多服务配置与加密 API Key 存储
│   └── update/                     # 应用内更新检查、APK 校验与安装引导
└── ui/
    ├── AppNavigation.kt            # 底部导航与页面路由
    ├── components/                 # 服务配置弹窗、模型切换器、解析结果视图等
    ├── screens/                    # 拍题首页、相机、结果、题库、设置、图片编辑
    └── theme/                      # Material 3 色彩与主题定义
```

更详细的设计与测试说明见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) 与 [docs/TESTING.md](docs/TESTING.md)。

## 数据与隐私

- 题目文字、图片文件、解析结果与追问记录仅保存在应用私有目录与本机 Room 数据库中，API Key 不会写入日志、Room 数据库或导出文本。
- 导入图片默认限制最长边 `1800 px`、JPEG 质量 `86`，单次请求图片总大小上限 `18 MB`；相册通过系统 Photo Picker / 文档选择器访问，不申请外部存储读写权限。
- 发起解析时，题干文字与压缩图片仅发送至用户当前选定的 API 服务商；请勿上传可识别患者身份的姓名、住院号或原始病历资料。
- 可在「设置」中关闭「保存解析历史」（开启保护后题库仅保留收藏题）或一键清空全部历史与图片。

## 应用内更新

- 更新入口位于「设置 → 应用更新」，同时支持冷启动静默检查（仅在存在新版本且无进行中解析时提示，带频率与失败退避控制）。
- 更新元数据与 APK 仅从 `github.com/xjb1337/medical-question-ai/releases` 获取，下载后校验 SHA-256、文件大小、包名、`versionCode` 与发布签名证书指纹，全部通过后才调起系统安装器。
- 发布流程见 [docs/APP_UPDATE_RELEASE_GUIDE.md](docs/APP_UPDATE_RELEASE_GUIDE.md)，CI workflow 见 [.github/workflows/release.yml](.github/workflows/release.yml)。

## 开发与测试

```bash
./gradlew testDebugUnitTest          # 单元测试与 Compose Robolectric UI 测试
./gradlew lintDebug                  # Android Lint 检查
./gradlew assembleDebug              # 构建 Debug APK
./gradlew connectedDebugAndroidTest  # 在已连接设备/模拟器运行仪器测试
```

提交前请确认：`testDebugUnitTest`、`lintDebug`、`assembleDebug` 均通过，且未将 `local.properties`、`.codegraph/`、签名密钥或 `build/` 产物纳入版本控制。

## 已知限制

- 医学题目识别结果可能受模糊图片、手写字迹或复杂表格影响，请结合权威教材与课堂讲解核对。
- 长期追问会受模型上下文预算限制裁剪历史轮次，新题建议新建题目入口独立解析。
- 当前界面针对手机竖屏优化，尚未针对平板或横屏分栏做专门适配。
- 未内置本地离线模型，无网络或接口额度不足时无法执行解析。

## 许可证

本项目为个人学习项目，尚未指定开源许可证。使用或分发前请与仓库作者确认。
