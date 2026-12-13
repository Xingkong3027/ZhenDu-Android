package com.xingkong3027.zhendu

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun HomeTip() {
    val tips = listOf(
        tr("可以从相册或文件一次选多个视频，在任务列表里统一导出。",
            "Select multiple videos from the gallery or Files and export them together from Tasks."),
        tr("在其他应用打开视频的分享菜单，选择帧渡即可导入。",
            "Open a video's Share menu in another app and choose ZhenDu to import it."),
        tr("双击预览可以暂停或继续播放。播放时长按左右边缘可临时加速到 2×。",
            "Double-tap the preview to play or pause. Hold either edge while playing for 2× speed."),
        tr("只需要快速截取或分割时，可以关闭压缩，直接复制视频流。",
            "Turn off compression to copy the video stream when you need a quick trim or split.")
    )
    var index by rememberSaveable { mutableIntStateOf(0) }
    SettingsCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ControlIcon(Glyph.Info, MaterialTheme.colorScheme.primary)
            Text(tr("使用提示", "Tips"), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            TextButton({ index = (index + 1) % tips.size }) {
                Text(tr("下一条", "Next tip"))
                Spacer(Modifier.width(4.dp))
                ControlIcon(Glyph.Next)
            }
        }
        Text(tips[index], style = MaterialTheme.typography.bodyMedium)
    }
}
