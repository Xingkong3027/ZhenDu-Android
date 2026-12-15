package com.xingkong3027.zhendu

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import kotlin.math.floor

internal val LocalHapticsEnabled = compositionLocalOf { true }

@Composable
internal fun withFeedback(change: (Boolean) -> Unit): (Boolean) -> Unit {
    val view = LocalView.current
    val enabled = LocalHapticsEnabled.current
    return { value ->
        if (enabled) Haptics.click(view)
        change(value)
    }
}

internal object Haptics {
    fun tick(view: View) {
        if (!perform(view, HapticFeedbackConstants.CLOCK_TICK)) {
            perform(view, HapticFeedbackConstants.TEXT_HANDLE_MOVE)
        }
    }

    fun click(view: View) {
        if (!perform(view, HapticFeedbackConstants.CONTEXT_CLICK)) {
            perform(view, HapticFeedbackConstants.KEYBOARD_TAP)
        }
    }

    fun error(view: View) {
        if (Build.VERSION.SDK_INT >= 30) perform(view, HapticFeedbackConstants.REJECT)
        else click(view)
    }

    private fun perform(view: View, effect: Int): Boolean =
        runCatching { view.performHapticFeedback(effect) }.getOrDefault(false)

    @Suppress("DEPRECATION")
    fun success(context: Context) {
        val enabled = runCatching {
            Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0
        }.getOrDefault(false)
        if (!enabled) return
        val vibrator = runCatching {
            (if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            else context.getSystemService(Vibrator::class.java))?.takeIf { it.hasVibrator() }
        }.getOrNull() ?: return
        val preset = VibrationEffect.EFFECT_DOUBLE_CLICK
        val presetAvailable = Build.VERSION.SDK_INT < 30 || runCatching {
            vibrator.areEffectsSupported(preset).firstOrNull() != Vibrator.VIBRATION_EFFECT_SUPPORT_NO
        }.getOrDefault(true)
        if (presetAvailable && play(vibrator) { VibrationEffect.createPredefined(preset) }) return
        if (Build.VERSION.SDK_INT >= 31) {
            val click = VibrationEffect.Composition.PRIMITIVE_CLICK
            val supported = runCatching { vibrator.arePrimitivesSupported(click).firstOrNull() == true }.getOrDefault(false)
            if (supported && play(vibrator) {
                    VibrationEffect.startComposition().addPrimitive(click, 0.32f)
                        .addPrimitive(click, 0.25f, 36).compose()
                }) return
        }
        val amplitude = runCatching { vibrator.hasAmplitudeControl() }.getOrDefault(false)
        if (play(vibrator) {
                if (amplitude) VibrationEffect.createWaveform(longArrayOf(0, 12, 36, 12), intArrayOf(0, 58, 0, 48), -1)
                else VibrationEffect.createWaveform(longArrayOf(0, 8, 36, 8), -1)
            }) return
        play(vibrator) { VibrationEffect.createOneShot(10, if (amplitude) 50 else VibrationEffect.DEFAULT_AMPLITUDE) }
    }

    @Suppress("DEPRECATION")
    private fun play(vibrator: Vibrator, effect: () -> VibrationEffect): Boolean = runCatching {
        val vibration = effect()
        if (Build.VERSION.SDK_INT >= 33) {
            vibrator.vibrate(vibration, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
        } else {
            vibrator.vibrate(vibration, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build())
        }
    }.isSuccess
}

internal fun crossesTick(previous: Float, next: Float, spacing: Float, origin: Float = 0f): Boolean =
    spacing > 0f && floor((previous - origin) / spacing + 0.0001f) != floor((next - origin) / spacing + 0.0001f)

internal class SliderTicks(private val view: View) {
    private var lastTickAt = -100L

    fun changed(dragging: Boolean, previous: Float, next: Float, spacing: Float, origin: Float = 0f) {
        if (!dragging || !crossesTick(previous, next, spacing, origin)) return
        val now = SystemClock.uptimeMillis()
        if (now - lastTickAt < 65L) return
        lastTickAt = now
        Haptics.tick(view)
    }
}

@Composable
internal fun rememberSliderTicks(): SliderTicks? {
    val view = LocalView.current
    val ticks = remember(view) { SliderTicks(view) }
    return ticks.takeIf { LocalHapticsEnabled.current }
}
