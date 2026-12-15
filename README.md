# 帧渡 Android

[English](README.en.md)

最低 Android 10（API 29），目标和编译 SDK 为 Android 16（API 36）。当前 APK 支持 ARM64。[已发布版本](https://github.com/Xingkong3027/ZhenDu-Android/releases)

电脑上可使用 [帧渡 Windows](https://github.com/Xingkong3027/ZhenDu)，支持资源管理器右键菜单和批量处理。[下载 Windows 版](https://github.com/Xingkong3027/ZhenDu/releases/latest)

- 从系统相册或文件选择器多选视频，接收其他应用的单条／多条分享与「打开方式」。任务列表可查看待处理、正在处理和历史记录。
- 每条素材独立编辑。队列按提交顺序导出，历史按完成时间倒序显示。「正在处理」右上角可取消全部导出，已完成的成品会保留。
- 振动反馈默认开启，可在设置中关闭。手动拖动滑块越过刻度或切换开关会轻振。队列全部结束时轻敲两下，成功和失败都计入，全部手动取消时静默。振动遵循系统触觉设置。
- 列表已有待处理视频时，再次导入默认询问是追加还是替换。可在设置中记住操作。替换只影响待处理列表。
- 导出进度按视频时长估算，输出大小单独显示。校验和保存成品时显示阶段状态。
- 多素材在主界面以横滑文件名按钮显示。可在任务列表清空待处理或历史记录，视频文件会保留。
- 压缩页为 CRF 和编码预设分别提供说明按钮。复制字幕位于高级选项，与输出容器一起设置。
- 编辑预览默认暂停，从任务列表预览已导出视频时自动播放。双击画面播放或暂停，播放时长按画面左右边缘可临时切换为 2 倍速。可用字幕按钮切换兼容的内嵌软字幕。导出默认复制与输出容器兼容的字幕轨。
- 可在待处理页从相册或文件导入、全选和反选。压缩、截取、分割配置可分别同步到勾选的待处理视频。
- 关闭压缩时可选精确截取，默认关闭。兼容的 H.264 MP4 优先复制原码流，符合条件的短片段也可直接复制。遇到无法安全拼接的边界，或系统无法识别拼接后的格式时，可开启「必要时允许重编码所选区间」。若保留边界拼接格式且系统相册无法识别，仍可在历史记录中预览或分享。
- 播放器控制栏包含全屏和 A/B。横屏编辑时，预览在左，配置在右。
- 压缩支持 H.264（x264）、H.265（x265）、VP9（libvpx）、AV1（libaom）。CRF 默认滑块 18–28，可调整范围，也可点数值精确输入。高级项包含尺寸、帧率、色彩范围、音频与封装。
- 手机端的 AV1 使用单线程实时编码模式。Windows 默认的 SVT-AV1 与它使用不同的编码库。
- 手机端 H.265 使用单帧线程。按段数或时长分割时，先编码一次，再按关键帧封装；这条路径与 Windows 直接分段的时间戳可能略有差异。
- 关闭压缩保留原有视频码流。按段数、时长或大小分割均可在截取后进行。按大小分割默认启用保守校验，流复制超限会提示关键帧限制，不发布超限文件。
- 导出到系统相册中的「帧渡」，完成后可预览、分享单段或全部。相册或外部播放器的播放能力取决于编码和容器。
- 设置内可管理预设、切换跟随系统／简体中文／English，重启后保留。A/B 属于当前素材。
- 播放器使用图标控制播放、暂停和全屏，播放时控制栏会快速淡出。设置滑块使用细竖线拖柄，包括编码预设和截取范围。「关于」显示版本和源码地址。

## 构建

需要 JDK 25 和 Android SDK Platform 36。

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
$env:ANDROID_HOME = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
```

测试 APK 在 `app/build/outputs/apk/debug/`。真机测试是独立的 `androidTest` 项目，测试素材放入应用私有目录，测试生成的相册条目会清理。

## 第三方来源

- Android FFmpeg 依赖固定为 `dev.ffmpegkit-maintained:ffmpeg-kit-full-gpl:7.1.7`。 [该版本对应源码与构建说明](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/docs/CORRESPONDING-SOURCE.md)
- 播放使用 AndroidX Media3。Android FFmpeg 构建包含 GPL 编码库。应用源码采用 GPL-3.0-only，依赖各自的许可文件随库附带。公开分发时需同时准备对应源码及构建说明。
