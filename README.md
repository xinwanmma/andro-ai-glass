# AI 眼镜实训项目 · andro-ai-glass

面向课堂实训的 AI 眼镜配套 Android 应用：手机通过蓝牙连接眼镜，眼镜负责收音、显示与播报，手机负责语音识别、大模型推理与业务编排。一个 App 内含四个课堂案例，以及可自定义的「我的智能体」（内置汉画像石讲解、月季展位查询、热量管家三个预置智能体）。

## 仓库结构

```
andro-ai-glass/
├── code/   # Android 工程（用 Android Studio 打开这一层）
└── docx/   # 实训报告等文档
```

## 功能一览

| 入口 | 主要能力 |
| --- | --- |
| 双向翻译 | 中英互译，支持自动识别语向，译文同步到眼镜显示与播报 |
| 智能对话 | 接入大模型，多轮上下文，支持拍照识图 |
| 手机助手 | 语音发起拨号、短信、应用、闹钟等 10 类手机指令 |
| 会议纪要 | 录音转写，生成四段式会议纪要并导出 PDF |
| 我的智能体 | 对接 Dify 对话流/工作流应用，可按卡片配置，会话互相隔离 |

内置三个智能体：

- **汉画像石讲解**：面向展陈场景的文物讲解
- **月季展位查询**：按展位/品种检索展区信息
- **热量管家**：开启「需要眼镜拍照」，拍照识别食物并估算热量，支持连续追问记餐

## 快速开始

1. 用 Android Studio 打开 **`code/` 目录**（不要打开仓库根目录，根目录没有 Gradle Wrapper）。
2. Gradle JDK 选择 **17**，Android SDK 需安装 **API 35**，真机要求 **Android 10（API 29）及以上 ARM 设备**。
3. 连接手机后直接运行 `app`，或在 `code/` 下构建：

```bash
./gradlew :app:assembleDebug
```

4. 打开 App →「开启助手」→ 连接眼镜 → 选择对应案例或智能体。

技术栈：Kotlin 2.2.0、Gradle 8.13、AGP 8.11.1、compileSdk 35、minSdk 29；语音识别与合成使用讯飞 AIUI，智能体使用 Dify 平台 API。

## 文档

- 代码说明与完整配置：[code/README.md](code/README.md)
- 实训报告（热量管家）：[docx/ai眼镜智能识别-热量管家.docx](docx/ai眼镜智能识别-热量管家.docx)

## 说明

- 包名 `com.nyit.glasses.teacher`，与课程演示原版同包名，属覆盖安装，不能与原版共存。
- 仓库内 `app/libs/*.aar`、`AIUI.jar`、`jniLibs/*.so` 为课程提供的二进制依赖，请勿修改，分发前可用 `code/tools/verify_sdk_distribution.py` 校验。
- `app/src/main/assets/teacher-defaults.json` 含预置智能体与语音服务凭据，仅用于课堂实训，请勿公开传播。
