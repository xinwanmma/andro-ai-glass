# AI眼镜南工智创

Android Studio 打开本目录 `android`，使用 JDK 17、Android SDK 35。项目基于“02_原版全功能演示”，一个 App 包含四个实训案例，保留原版双向翻译和眼镜调试功能。

## 直接运行

安装上一级的 `AI眼镜南工智创.apk`，打开“AI眼镜南工智创”。首次启动自动载入课程配置，手机端修改的配置会保留。允许麦克风和附近设备权限，Android 10、11 搜索蓝牙设备时还需要位置权限。点击“开启助手”再点“搜索眼镜”，连接本组固定使用的眼镜。

| 案例 | 首页入口 | 课堂检查 |
| --- | --- | --- |
| A | 智能对话 | 问“月季展台在哪里”，初始资料为东厅。对准纸杯说“看一下前面有什么”，检查返回的照片和描述。 |
| B | 手机助手 | 说“明天早上七点半设个闹钟”，核对待执行时间。点击执行才会设置闹钟。 |
| C | 会议纪要 | 开始录音，说明一项决定、负责人和期限。结束后核对转写和待办，导出 TXT 或 PDF。 |
| D | 我的智能体 | 选“汉画像石讲解”连续追问，切到“月季展位查询”问展厅，再切回。教师改动展位后，请点“新会话”。 |

文本用 `spark-x2.6-4b`，拍照识物用 `qwen4-max`。语音使用新版课程 AIUI 授权，保留“设置 → 语音服务 → 讯飞 AIUI”修改入口。手机需能访问互联网和智能体平台 `http://agents.ihuatek.com/v1`。眼镜播放语音还需在手机系统中连接蓝牙媒体音频。

## 配置和构建

覆盖安装时，仅完整匹配原演示授权的设备自动换用新授权。旧值以注释保存在教师工程的 `app/aiui-previous.properties`，不打入 APK。

模型地址与导览应用见 `TeacherDefaults.kt`。本机配置在 `app/src/main/assets/teacher-defaults.json`，已从 Git 忽略。该文件和安装包都包含服务凭据，分发范围内的用户可以使用相同的服务额度。安装包不含智能体平台的管理员账号和密码。

在本目录执行 `./gradlew :app:assembleRelease`，Windows 使用 `gradlew.bat :app:assembleRelease`。输出文件为 `app/build/outputs/apk/release/app-release.apk`。应用包名为 `com.nyit.glasses.teacher`，可与原版并存，沿用项目的本机调试签名。适用 Android 10 及以上的 ARM 手机。
