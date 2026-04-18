package com.jarvis.macroapp.data

/**
 * 하나의 터치 동작을 표현합니다.
 * @param actionType "TAP" | "LONG_PRESS" | "SWIPE"
 * @param x         터치 시작 X (화면 절대 좌표)
 * @param y         터치 시작 Y (화면 절대 좌표)
 * @param x2        스와이프 끝점 X (SWIPE 전용)
 * @param y2        스와이프 끝점 Y (SWIPE 전용)
 * @param duration  제스처 지속 시간 (ms)
 * @param delay     이전 동작 종료 후 대기 시간 (ms)
 */
data class MacroActionData(
    val actionType: String = "TAP",
    val x: Float = 0f,
    val y: Float = 0f,
    val x2: Float = 0f,
    val y2: Float = 0f,
    val duration: Long = 100L,
    val delay: Long = 0L
)
