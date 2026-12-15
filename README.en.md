# ZhenDu Android

[简体中文](README.md)

ZhenDu is an offline video compressor, trimmer and splitter for ARM64 devices running Android 10 or later. It targets Android 16. [Published releases](https://github.com/Xingkong3027/ZhenDu-Android/releases)

On desktop, [ZhenDu for Windows](https://github.com/Xingkong3027/ZhenDu) supports Explorer context menus and batch processing. [Download for Windows](https://github.com/Xingkong3027/ZhenDu/releases/latest)

- Pick multiple videos through the system gallery or file picker, or send videos from another app. The task screen shows pending, processing, and completed jobs.
- The Gallery picker setting offers Auto, System and In-app. Auto uses Android Photo Picker when available and otherwise opens ZhenDu's local video browser. Browse folders, select across albums, see original filenames in previews and drag the right-hand scrollbar to jump by date. Android 14 and later also support limited access to selected videos.
- Interface animations are on by default. Turn them off in Settings for immediate page transitions, option expansion and player control visibility.
- Jobs export in submission order, and history shows the newest entries first. Use Cancel all in the Processing tab to stop the active job and cancel waiting jobs. Finished videos stay in the gallery.
- Haptic feedback is on by default and respects system settings. Dragging sliders across intervals or flipping switches gives a light tick. The queue gives two short taps once it finishes with any successful or failed jobs. A fully cancelled queue stays silent.
- When videos are already pending, importing again asks whether to append or replace them. Settings can remember either action. Replacing only affects the pending list.
- Export progress follows video time, and output size updates independently. Checking and saving outputs show their own stage messages.
- Edit videos individually or sync compression, trim, and split settings to checked pending videos.
- Import from Gallery or Files directly in Pending, and use Select all or Invert selection for batch exports.
- Swipe across the editor’s file-name buttons to switch videos. Pending and history lists can be cleared while keeping the video files.
- CRF and encoder presets have separate help buttons. Copy subtitles is under Advanced options, alongside the output container.
- Editor previews open paused. Previews launched from task history play automatically. Double-tap to play or pause, or hold either edge while playing for temporary 2× speed. Use the captions button to toggle supported embedded subtitles. Export copies subtitle tracks compatible with the selected container by default.
- Precise trim is available with compression disabled and defaults to off. Eligible H.264 MP4 ranges can copy the original stream, including some short clips. Enable re-encoding of the selected range to handle cuts that cannot be safely spliced or that the system gallery cannot recognize. You can still preview or share a saved splice from History if the gallery cannot identify it.
- Use the player timeline and A/B controls in portrait or fullscreen. In landscape the editor places the preview on the left and settings on the right.
- Compress with H.264, H.265, VP9 or AV1. Adjust CRF numerically or with a slider. Advanced settings cover dimensions, frame rate, color range, audio and output container.
- Split by count, duration or target MiB. Conservative size validation is enabled by default. In stream-copy mode, source keyframes determine available cut points.
- On Android, H.265 limits frame threading. For splitting by count or duration, it encodes once and then remuxes at keyframes. Segment timestamps can differ slightly from direct segmentation on Windows.
- Save to the gallery and share individual outputs or the whole set. Language and user presets persist locally.
- The player uses icon buttons and fades the controls during playback. Settings sliders have thin vertical handles, including the encoder preset and trim range. About shows the installed version and source link.

To build an APK with JDK 25 and Android SDK Platform 36, run `gradlew.bat :app:assembleDebug :app:testDebugUnitTest`. The APK is in `app/build/outputs/apk/debug/`.

The project is licensed under GPL-3.0-only. It uses AndroidX Media3 for playback and `dev.ffmpegkit-maintained:ffmpeg-kit-full-gpl:7.1.7` for processing. [Corresponding FFmpeg source and build instructions](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/docs/CORRESPONDING-SOURCE.md)
