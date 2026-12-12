# ZhenDu Android

[简体中文](README.md)

ZhenDu is an offline video compressor, trimmer and splitter for Android. The 0.3.1 ARM64 test build supports Android 10 and above and targets Android 16. [Download the APK](https://github.com/Xingkong3027/ZhenDu-Android/releases)

- Select one video through the system gallery or file picker, or send it to ZhenDu from another app.
- Use the player timeline and A/B controls in portrait or fullscreen. In landscape the editor places the preview on the left and settings on the right.
- Compress with H.264, H.265, VP9 or AV1. Adjust CRF numerically or with a slider. Advanced settings cover dimensions, frame rate, color range, audio and output container.
- Split by count, duration or target MiB. Conservative size validation is enabled by default. In stream-copy mode, source keyframes determine available cut points.
- On Android, H.265 limits frame threading. For splitting by count or duration, it encodes once and then remuxes at keyframes. Segment timestamps can differ slightly from direct segmentation on Windows.
- Save to the gallery and share individual outputs or the whole set. Language and user presets persist locally.
- The player uses icon buttons and fades the controls during playback. Settings sliders have thin vertical handles, including the encoder preset and trim range. About shows the installed version and source link.

To build an APK with JDK 25 and Android SDK Platform 36, run `gradlew.bat :app:assembleDebug :app:testDebugUnitTest`. The APK is in `app/build/outputs/apk/debug/`.

The project is licensed under GPL-3.0-only. It uses AndroidX Media3 for playback and `dev.ffmpegkit-maintained:ffmpeg-kit-full-gpl:7.1.7` for processing. [Corresponding FFmpeg source and build instructions](https://github.com/ffmpegkit-maintained/ffmpeg/blob/main/docs/CORRESPONDING-SOURCE.md)
