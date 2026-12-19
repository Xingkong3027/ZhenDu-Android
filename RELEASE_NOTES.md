## 简体中文

下载 **ZhenDu-Android-0.4.10-arm64.apk**，适用于 Android 10 及以上的 ARM64 设备。可覆盖安装 0.4.6 或 0.4.9，支持简体中文和 English。

- 内置相册按需加载清晰封面，并在本机缓存缩略图，减少重复打开时的加载。手机竖屏保留三列布局。
- 修复拖动日期条松手后列表逐行退回顶部的问题。日期条贴近右侧，拖动时实时显示日期，跨屏快滑时合并网格刷新，松手后直接定位。
- 修复设置、任务列表和内置相册的返回箭头缺口。

### 测试结果

10 项单元测试和 4 项真机测试通过。在一台有 2,424 条视频的 vivo 手机上，连续 11 次拖动均准确定位，松手后没有自行回滚。相同快滑脚本下，开发版优化前后未按时渲染的帧占比从 51.87% 降至 11.92%，普通滑动实测为 1.27%。这组数据仅比较本次开发中的两个构建，未与 0.4.6 直接对比。实际表现受设备和缓存状态影响。

系统无法提取封面的条目会保留在列表中，显示占位图。

[帧渡 Windows](https://github.com/Xingkong3027/ZhenDu) · [FFmpeg 对应源码与构建说明](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/docs/CORRESPONDING-SOURCE.md)

## English

Download **ZhenDu-Android-0.4.10-arm64.apk** for ARM64 devices running Android 10 or later. It supports in-place updates from 0.4.6 and 0.4.9 and includes English and Simplified Chinese.

- The in-app gallery loads sharp thumbnails on demand and caches them locally for faster repeat visits. The portrait phone layout keeps three columns.
- Fixed the grid scrolling back toward the top after releasing the date handle. The handle sits near the right edge and shows the date as you drag. Large jumps share grid updates while dragging and land directly on release.
- Fixed gaps in the back arrows in Settings, Tasks and the in-app gallery.

### Test results

All 10 unit tests and 4 on-device tests passed. On a vivo phone with 2,424 videos, all 11 consecutive drags reached their targets and stayed there. With identical fast-scroll gestures, the share of frames missing their deadline fell from 51.87% to 11.92%. Ordinary scrolling measured 1.27%. These figures compare two development builds during this release cycle. We did not benchmark 0.4.6 directly. Results vary by device and cache state.

Videos that Android cannot generate thumbnails for remain visible with a placeholder.

[ZhenDu for Windows](https://github.com/Xingkong3027/ZhenDu) · [Corresponding FFmpeg source and build instructions](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/docs/CORRESPONDING-SOURCE.md)
