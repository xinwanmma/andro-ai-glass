# AI眼镜南工智创（LingAOSPhoneDeveloper）

> 仓库结构：`code/` 为 Android 工程（用 Android Studio 打开本目录），`docx/` 存放实训报告等文档。

面向课堂实训的 Android 手机 App：手机通过蓝牙连接 AI 眼镜，由眼镜负责收音、显示与播报，手机负责语音识别、大模型推理与业务编排。一个 App 内含四个课堂案例和可自定义的「我的智能体」（内置汉画像石讲解、月季展位查询、热量管家三个预置智能体），覆盖双向翻译、智能对话、手机助手、会议纪要四类演示。

- 包名：`com.nyit.glasses.teacher`（与演示原版同包名，属覆盖安装，不能与原版共存）
- 版本：`1.0.8`（versionCode 11）
- 适用设备：Android 10（API 29）及以上的 ARM 手机（`arm64-v8a` / `armeabi-v7a`）

## 功能一览

| 场景 | 首页入口 | 主要能力 |
| --- | --- | --- |
| 双向翻译 | 双向翻译 | A 用手机说、B 用眼镜说，轮流录音；原文与译文成对显示，原音可回放，译文自动在对方设备播报 |
| 智能对话 | 智能对话 | 语音/文字多轮问答，优先检索本地轻量知识库；命中「看一下/前面有什么」等指令时让眼镜拍照并调用视觉模型 |
| 手机助手 | 手机助手 | 识别打电话、短信、导航、闹钟、日程、提醒、天气、打开应用、音乐、音量共 10 类指令，确认后在手机上执行；导航提示同步到眼镜 |
| 会议纪要 | 会议纪要 | 眼镜实时录音转写、眼镜拍摄会议材料、结束后生成纪要（摘要/要点/决定/待办），导出 TXT 或 PDF |
| 我的智能体 | 我的智能体 | 连接 Dify 平台的对话流/工作流应用；内置三个预置智能体，支持切换、多轮上下文与眼镜拍照提问 |

文本问答默认使用 `spark-x2.6-4b`，拍照识物使用 `qwen4-max`，语音识别与合成使用讯飞 AIUI，智能体平台默认地址为 `http://agents.ihuatek.com/v1`。

### 内置智能体

首次启动会通过 `teacher-defaults.json` 自动写入以下三个预置智能体，直接显示在首页「我的智能体」区域，可语音或打字提问；设置页可编辑、删除或新建：

| 名称 | 预置 ID | 说明 |
| --- | --- | --- |
| 汉画像石讲解 | `han` | 汉画像石主题讲解，适合连续追问展品背景与细节 |
| 月季展位查询 | `rose` | 查询月季展位与展厅位置（初始资料指向东厅），教师改动资料后需点「新会话」清空上下文 |
| 热量管家 | `kcal` | 开启眼镜拍照的智能体，适合「拍张照帮我记一下这份食物」等识图记录场景；也可用手机端「拍照」按钮主动发起 |

## 快速开始

1. 用 Android Studio 直接打开本目录（仓库根目录即 Gradle 工程，无需再进子目录），使用 JDK 17、Android SDK 35。
2. 运行 `app`，首次启动会自动载入课程预置配置（`app/src/main/assets/teacher-defaults.json`），手机上后续修改会保留。
3. 允许麦克风、蓝牙（Android 12 以下为位置）等权限，点击「开启助手」→「搜索眼镜」→ 选择列表中的眼镜连接。
4. 进入任一场景，按页面提示操作。眼镜朗读/播报还要求在手机系统蓝牙设置中连接眼镜的**媒体音频**通道（SDK 录音链路与媒体播放链路是两条独立通道）。

课堂检查建议：

- 智能对话：问「月季展台在哪里」（初始资料为东厅）；对着纸杯说「看一下前面有什么」，检查返回照片与描述。
- 手机助手：说「明天早上七点半设个闹钟」，核对待执行时间后点击执行。
- 会议纪要：开始录音，说明一项决定、负责人和期限；结束后核对转写与待办，导出 TXT/PDF。
- 我的智能体：选「汉画像石讲解」连续追问；教师改动展位资料后点「新会话」清空上下文。

## 项目结构

```
app/src/main/java/com/example/glassdemo/
├── demo/                     # 课堂演示主功能
│   ├── DemoActivity.kt       # 单 Activity UI：首页、场景页、设置页（无 XML 布局）
│   ├── GlassAssistantService.kt  # 前台服务：蓝牙连接、录音、ASR/TTS、模型调用、拍照、会议
│   ├── DemoHub.kt            # 进程内状态与消息气泡（服务与界面共享）
│   ├── DemoSettings.kt       # 设置读写（Keystore 加密 JSON）与 DemoModule 定义
│   ├── TeacherDefaults.kt    # 课程预置配置的迁移/补全逻辑
│   ├── AiuiSpeechEngine.kt   # AIUI 识别 / 技能 / TTS，按设备路由播放
│   ├── ModelClient.kt        # OpenAI 兼容接口（SSE 流式 + 图片输入）
│   ├── DifyAgentClient.kt    # Dify Chatflow / Workflow / 文件上传
│   ├── KnowledgeBase.kt      # 本地知识库：docx/txt 导入、分块检索
│   ├── PhoneIntentParser.kt / PhoneIntentPlanner.kt  # 手机指令解析与执行
│   ├── DemoAlarmScheduler.kt # App 自有精确闹钟
│   ├── MeetingPdfExporter.kt # 会议纪要 PDF 生成
│   ├── NavigationNotificationBridge.kt / NavigationAccessibilityBridge.kt
│   ├── PcmClipRecorder.kt / PcmMeterView.kt / MarkdownRenderer.kt / Languages.kt
│   └── ...                   # 语音录音、麦克风电平、Markdown 渲染、语言列表
├── nsms/                     # 眼镜 NSMS 蓝牙调试台（Standard 链路）
│   ├── NSMSController.kt / NSMSModel.kt / NSMSView.kt / CommandActions.kt
│   ├── standard/             # 扫描、连接、发送触控/录音/拍照指令、RPK 路由
│   ├── plus/  lite/          # 绑定链路与三方蓝牙链路（当前界面隐藏）
├── pb/                       # 业务 Protobuf：拍照结果解析、RPK 路由、音乐指令
├── MainActivity.kt / NSConsole.kt / DeviceSelection.kt  # 早期调试控制台（见「已知限制」）
└── ...
app/src/main/assets/
├── teacher-defaults.json     # 课程预置凭据（含服务 Key，勿外传）
├── vad/evad_16k.jet          # AIUI VAD 资源
└── 展台.txt                  # 知识库初始资料（月季展台在东厅）
```

## 工作原理

**语音链路**：眼镜通过 NSMS SDK 回传 16 kHz 单声道 PCM → `GlassAssistantService` 过滤/统计后交给 `AiuiSpeechEngine` 写入 AIUI → 识别文本经 `routeTranscript` 按当前场景分发（模型问答 / 智能体 / 翻译 / 会议追加）→ 结果写回 `DemoHub` 气泡，并推送到眼镜文字页面（LightApp 路由 `Title`/`Text`），必要时用 AIUI TTS 按指定设备播放。原始 PCM 同时由 `PcmClipRecorder` 存为 WAV，便于回放原音。

**拍照链路**：手机或语音指令触发 `BizEvent.BIZ_CODE_DEVICE_CONTROL` 拍照命令（640×480，JPEG 质量 50），照片经 Protobuf 解析后落盘（`filesDir/vision_photos|agent_photos|meeting_photos`）；对话场景直接调用视觉模型，智能体场景先 `/files/upload` 再带 `upload_file_id` 提问。

**翻译链路**：A 端（手机麦克风）与 B 端（眼镜麦克风）交替录音，录音结束即定界，AIUI 识别后按单语原文自动校正中英方向，再由文本模型翻译；译文显示在对方屏幕并播报，译文可回放。

**会议链路**：开始会议后持续提交 PCM 转写，实时行显示；会议材料照片插入详细记录；结束会议后由文本模型生成固定四段式纪要，可导出 TXT 与 PDF（含照片）。

**手机助手**：模型按固定 JSON 输出 `kind/value/extra/reply`，`PhoneIntentPlanner` 解析为受支持的动作，用户在手机点击「执行」后才真正调用拨号、短信、百度地图导航、闹钟、日历、音乐按键等；模型不可用时退回关键词规则解析。

**导航同步**：`NavigationSync` 标记一次导航会话，优先读取百度地图无障碍节点（距离 + 路名），并以通知监听作为兜底，更新合并到助手会话的同一条气泡并同步到眼镜。

## 配置说明

设置页（右上角「设置」）可维护：

- **模型渠道**：任意 OpenAI 兼容地址、Key 与模型名（可多个，逗号分隔）。
- **模型选择**：默认模型、按场景覆盖（双向翻译/智能对话/手机助手/会议纪要/智能体）、视觉识别模型（需支持图片输入）。
- **语音服务**：讯飞 AIUI 的 AppID / Key / API Secret。
- **智能体平台**：名称、API 地址、`app-` 开头的应用 Key，可勾选「需要眼镜拍照」；编辑弹窗内可测试连接。
- **眼镜显示**：眼镜端文字页面 RPK 包名，默认 `com.ifly.g19.textdisplay`。

所有设置整体用 Android Keystore 密钥 AES/GCM 加密后存于 `SharedPreferences`。

课程预置配置：

- `app/src/main/assets/teacher-defaults.json` 提供模型/语音/三个内置智能体的初始凭据，`TeacherDefaults` 只在内容缺失或版本落后时补全，不会覆盖手机上的手动修改；该文件会打进 APK 且随仓库保存，**对外分发前请务必移除**。
- 预置版本升级时只迁移仍在用旧工作区 Key 的智能体，旧平台的对话上下文不会转发到新工作区。

局域网自测：`tools/local_model_bridge.py` 可把本机 oMLX 的 `/v1` 接口（默认 12089）转发给同一 Wi-Fi 下的一台手机（默认监听 12090，需 `--allow-ip`），不保存模型 Key。

## 构建与测试

在本目录执行：

```powershell
# Windows
gradlew.bat :app:assembleRelease

# macOS / Linux
./gradlew :app:assembleRelease
```

产物：`app/build/outputs/apk/release/app-release.apk`。release 目前沿用本地调试签名（仅便于课堂安装），正式发布请换成独立签名。

- 构建参数：Gradle 8.13 / AGP 8.11.1 / Kotlin 2.2.0，JDK 17（`sourceCompatibility`、`targetCompatibility` 与 `jvmTarget` 均为 17），`compileSdk 35`、`minSdk 29`、`targetSdk 33`。
- 仓库通过阿里云镜像解析依赖；眼镜 SDK、AIUI 以本地二进制提供（`app/libs/*.aar`、`AIUI.jar`、`jniLibs`）。
- 版本管理：`.gitignore` 当前不排除任何文件，`build/`、`.gradle/`、`.idea/`、`*.apk` 等编译产物也会进入 Git 变更，提交前请留意体积。
- 单元测试：`gradlew.bat :app:testReleaseUnitTest`（`SdkBinaryIntegrationTest` 验证混淆后的 SDK 二进制 Protobuf 往返与公共枚举）。
- 仪器测试（`app/src/androidTest`）：`ModelClientTest` 用假连接验证请求体、SSE 解析与错误提示，`ModelMessageOrderDeviceTest` 校验系统指令顺序与视觉载荷，两者都不联网；`TeacherIntegrationTest` 默认跳过，仅在传入 `courseTest=true` 且预置配置存在时访问真实接口（如 `gradlew.bat :app:connectedReleaseAndroidTest -Pandroid.testInstrumentationRunnerArguments.courseTest=true`）。

## 眼镜 SDK 与合规

- `app/libs/gpass_nearsome-1.0.0-obfuscated.aar`、`ring-sdk-release.aar`、`ring-ble-release.aar` 均为二进制分发，不包含源码模块。
- `sdk-release.json` 记录版本、构建工具、SHA-256 与第三方 AAR 修复说明；`tools/verify_sdk_distribution.py` 可校验校验和、确认仓库中不存在 SDK 源码/混淆映射文件，并检查 API 入口与混淆状态：

```powershell
python tools/verify_sdk_distribution.py
```

- 依赖的第三方库（AppCompat、Gson、kotlinx-serialization、PyTorch Android Lite 等）见 `app/sdk-dependencies.gradle`，替换 AAR 时需同步更新该列表。
- 代码注释以中文版本为准，详见 `LEGAL.md`。

## 已知限制

- 语音识别仅开通中文、英语；界面的 50 种语言仅用于文本翻译方向选择，其他语种需另行开通识别能力。
- 眼镜语音播报依赖系统蓝牙媒体音频（A2DP/BLE Headset）已连接，否则只显示文字。
- 翻译的 VAD 在翻译模式下关闭（由按钮定界），其他场景使用本地 `evad`。
- `MainActivity` 及其 NSMS 调试台（连接 / 指令 / 应用 / 日志四个分区，Standard 链路）目前在清单中为 `exported=false` 且无启动入口，属于保留的调试代码；Plus / Lite 链路已从界面隐藏。
- 预置凭据随安装包分发，所有使用者共享同一服务额度；安装包不含智能体平台的管理员账号密码。
- 无网络时模型问答、翻译、纪要生成不可用；本地知识库导入与会议录音/导出仍可离线使用。
