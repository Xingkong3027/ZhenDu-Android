## 简体中文

- **相册选择器**新增「自动」「系统内置」「程序内置」三种模式。自动优先使用 Android Photo Picker，设备不可用时打开帧渡内置相册。「从文件选」仍可直接使用。
- **内置相册**按本机视频文件夹分组，显示相册封面和视频数。支持跨相册勾选、预览原文件名，以及拖动右侧手柄按日期跳转。Android 14 及以上支持仅授权所选视频。
- **批量导入**保留内置相册选中视频的媒体库地址，避免预先复制整批文件。
- **界面动态效果**默认开启，可在设置中关闭页面切换、选项展开和播放器控制栏的动画。「振动反馈」位于相册选择器下方。

下载 `ZhenDu-Android-0.4.5-arm64.apk`，适用于 Android 10 及以上的 ARM64 设备，内置简体中文和 English。7 项单元测试和 4 项 vivo 真机自动化测试通过。另在约 2,400 条视频的相册中验证了首尾快滑。Android 10 尚未在实机上验证。

[帧渡 Windows](https://github.com/Xingkong3027/ZhenDu) · [FFmpeg 对应源码与构建说明](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/docs/CORRESPONDING-SOURCE.md)

## English

- **Gallery picker** offers Auto, System, and In-app modes. Auto opens Android Photo Picker when available and otherwise opens the in-app gallery. Choose files remains available.
- **The in-app gallery** groups local videos by folder and shows album covers and video counts. Select across albums, see original filenames in previews, and drag the right-hand handle to jump by date. Android 14 and later support limited access to selected videos.
- **Batch imports** from the in-app gallery retain media library links, avoiding an upfront copy of every video.
- **Interface animations** are on by default. Settings can turn off animations for screen transitions, expanding options, and player controls. Haptic feedback appears below the Gallery picker setting.

Download `ZhenDu-Android-0.4.5-arm64.apk` for ARM64 devices running Android 10 or later. English and Simplified Chinese are included. Seven unit tests and four automated tests passed on a vivo device. Fast scrolling between the ends of a library of about 2,400 videos was also verified. Android 10 has yet to be tested on a physical device.

[ZhenDu for Windows](https://github.com/Xingkong3027/ZhenDu) · [Corresponding FFmpeg source and build instructions](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/docs/CORRESPONDING-SOURCE.md)
