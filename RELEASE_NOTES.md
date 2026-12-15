## 简体中文

- 修复内置相册中迁移视频集中显示在同一天的问题。列表排序和右侧快滑统一使用「拍摄时间 → 文件修改时间 → 入库时间」。没有拍摄时间的旧视频会优先使用迁移后保留下来的文件日期。
- 在 vivo 真机上比对同一批 2,422 条视频，2024 年 11 月 3 日从 722 条降到 2 条。剩余两条分别有当天的拍摄时间或文件修改时间。「一刻相册」的 5 条恢复到 2021 年 6 月 27 日和 7 月 1 日。
- 通过 10 项单元测试和 2 项真机自动化测试，并检查了内置相册的快滑操作。

下载 `ZhenDu-Android-0.4.6-arm64.apk`。适用于 Android 10 及以上的 ARM64 设备，可覆盖安装 0.4.5，内置简体中文和 English。

[帧渡 Windows](https://github.com/Xingkong3027/ZhenDu) · [FFmpeg 对应源码与构建说明](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/docs/CORRESPONDING-SOURCE.md)

## English

- Fixed an issue where migrated videos clustered on a single day in the in-app gallery. The gallery and fast-scroll date indicator now use capture time first, file modification time second, and the date added as a fallback. Older videos without capture metadata use their preserved file dates when available.
- On a vivo device with 2,422 videos, the November 3, 2024 group dropped from 722 videos to 2. The remaining videos have either a capture or modification timestamp from that day. All five videos in the Yike album returned to June 27 and July 1, 2021.
- Ten unit tests and two automated device tests passed. Fast scrolling was also checked in the in-app gallery.

Download `ZhenDu-Android-0.4.6-arm64.apk` for ARM64 devices running Android 10 or later. It can be installed over 0.4.5 and includes English and Simplified Chinese.

[ZhenDu for Windows](https://github.com/Xingkong3027/ZhenDu) · [Corresponding FFmpeg source and build instructions](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/docs/CORRESPONDING-SOURCE.md)
