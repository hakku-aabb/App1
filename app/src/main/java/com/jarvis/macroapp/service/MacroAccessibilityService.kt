package com.jarvis.macroapp.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.accessibility.AccessibilityEvent
import com.jarvis.macroapp.data.MacroActionData

/**
 * 접근성 서비스 - 저장된 매크로를 화면에 터치 제스처로 재생합니다.
 * 설정 > 접근성 > 자비스 매크로에서 활성화해야 합니다.
 */
class MacroAccessibilityService : AccessibilityService() {

    companion object {
        var instance: MacroAccessibilityService? = null
            private set

        fun isReady(): Boolean = instance != null

        /**
         * 매크로 동작 목록을 순서대로 재생하고, 완료 시 onComplete 콜백을 호출합니다.
         */
        fun playMacro(actions: List<MacroActionData>, onComplete: () -> Unit) {
            instance?.dispatchActions(actions, onComplete)
                ?: onComplete()
        }
    }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {}
    override fun onInterrupt() {}

    private fun dispatchActions(actions: List<MacroActionData>, onComplete: () -> Unit) {
        if (actions.isEmpty()) {
            vibrateCompletion()
            onComplete()
            return
        }

        // 첫 동작 전 500ms 대기 (사용자가 앱을 전환할 시간)
        var scheduledTime = 500L

        actions.forEachIndexed { index, action ->
            scheduledTime += action.delay

            val fireAt = scheduledTime
            Handler(Looper.getMainLooper()).postDelayed({
                dispatchSingleAction(action)
                if (index == actions.size - 1) {
                    // 마지막 동작 완료 후 진동 피드백
                    Handler(Looper.getMainLooper()).postDelayed({
                        vibrateCompletion()
                        onComplete()
                    }, action.duration + 200)
                }
            }, fireAt)

            scheduledTime += action.duration
        }
    }

    private fun dispatchSingleAction(action: MacroActionData) {
        val path = Path()
        val startTime = 0L
        val duration: Long

        when (action.actionType) {
            "TAP" -> {
                path.moveTo(action.x, action.y)
                duration = action.duration.coerceAtLeast(50L)
            }
            "LONG_PRESS" -> {
                path.moveTo(action.x, action.y)
                duration = action.duration.coerceAtLeast(600L)
            }
            "SWIPE" -> {
                path.moveTo(action.x, action.y)
                path.lineTo(action.x2, action.y2)
                duration = action.duration.coerceAtLeast(200L)
            }
            else -> return
        }

        val stroke = GestureDescription.StrokeDescription(path, startTime, duration)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    private fun vibrateCompletion() {
        val pattern = longArrayOf(0, 150, 80, 150)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
            vm.defaultVibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } else {
            @Suppress("DEPRECATION")
            val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, -1)
            }
        }
    }
}
