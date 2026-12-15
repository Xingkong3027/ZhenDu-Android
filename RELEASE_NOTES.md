## 简体中文

- **振动反馈**默认开启，遵循系统触觉设置。手动拖动滑块越过刻度或切换开关时会轻振。整批任务结束后轻敲两下，成功或失败都计入。整批手动取消时保持静默。
- **设置**改为独立页面。「再次导入」下拉菜单可选每次询问、添加视频或移除现有待处理视频，默认每次询问。
- **精确截取**新增问号说明按钮。满足解码条件的短片段可直接复制原码流。开启「必要时允许重编码所选区间」，可在无法安全拼接或系统无法识别拼接结果时生成兼容成品。保留边界拼接的成品也可从历史记录预览或分享。
- **真机验证**在 iQOO Neo9S Pro+ 上，系统媒体库将同一段仅重编码边界的 AVC3 MP4 归为音频。开启重编码选项后生成的 AVC1 MP4 可在 vivo 内置相册中显示和播放。另有 7 项单元测试和 7 项真机自动化用例通过。

下载 `ZhenDu-Android-0.4.4-arm64.apk`，适用于 Android 10 及以上的 ARM64 设备，内置简体中文与 English。[帧渡 Windows](https://github.com/Xingkong3027/ZhenDu) · [FFmpeg 对应源码与构建说明](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/docs/CORRESPONDING-SOURCE.md)

## English

- **Haptic feedback** is on by default and respects system settings. Dragging a slider across a tick or flipping a switch gives a light tap. The entire queue gives two short taps once it finishes, including when jobs fail. A fully cancelled queue stays silent.
- **Settings** now has its own screen. The Repeat import menu lets you ask every time, append videos, or replace pending videos. The default is to ask.
- **Precise trim** has a help button. Short ranges that can be decoded independently may be copied directly. Allow re-encoding the selected range to handle cuts that cannot be safely spliced or splices that the system media library cannot recognize. Saved splices can also be previewed or shared from History.
- **Device verification** on an iQOO Neo9S Pro+ found that Android indexed an AVC3 MP4 with re-encoded boundaries as audio. Re-exporting the same range with the compatibility fallback produced an AVC1 MP4 that appeared and played in vivo Gallery. Seven unit tests and seven automated device tests also passed.

Download `ZhenDu-Android-0.4.4-arm64.apk` for ARM64 devices running Android 10 or later. English and Simplified Chinese are included. [ZhenDu for Windows](https://github.com/Xingkong3027/ZhenDu) · [Corresponding FFmpeg source and build instructions](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/docs/CORRESPONDING-SOURCE.md)
