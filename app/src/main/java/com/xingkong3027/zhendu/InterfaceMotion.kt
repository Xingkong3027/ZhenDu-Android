package com.xingkong3027.zhendu

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

internal val LocalInterfaceMotion = compositionLocalOf { true }

@Composable
internal fun Modifier.screenEntrance(destination: Any = Unit): Modifier {
    val enabled = LocalInterfaceMotion.current
    val progress = remember(destination) { Animatable(if (enabled) 0f else 1f) }
    LaunchedEffect(destination, enabled) {
        if (enabled && progress.value < 1f) progress.animateTo(1f, tween(155))
        else progress.snapTo(1f)
    }
    return if (!enabled) this else graphicsLayer {
        alpha = 0.72f + 0.28f * progress.value
        translationY = 7.dp.toPx() * (1f - progress.value)
    }
}

@Composable
internal fun InterfaceReveal(visible: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val motion = LocalInterfaceMotion.current
    AnimatedVisibility(visible, modifier = Modifier.fillMaxWidth(),
        enter = if (motion) fadeIn(tween(130)) + expandVertically(tween(155)) else EnterTransition.None,
        exit = if (motion) fadeOut(tween(100)) + shrinkVertically(tween(135)) else ExitTransition.None) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp), content = content)
    }
}
