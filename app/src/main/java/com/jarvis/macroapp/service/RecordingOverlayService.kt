package com.jarvis.macroapp.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.jarvis.macroapp.R
import com.jarvis.macroapp.data.Macro
import com.jarvis.macroapp.data.MacroActionData
import com.jarvis.macroapp.data.MacroDatabase
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 반투명 오버레이를 화면 위에 표시하고, 사용자의 터치를 매크로 동작으로 기록합니다.
 *
 * ┌─────────────────────────────┐
 * │  [매크로이름] 기록 중  3개    │  ← 상단 컨트롤 바
 * │  [기록 완료]                 │
 * ├─────────────────────────────┤
 * │                             │
 * │   (반투명 빨간 오버레이)      │  ← 터치 캡처 영역
 * │   터치하면 위치가 기록됩니다   │
 * │                             │
 * └─────────────────────────────┘
 */
class RecordingOverlayService : Service() {

    companion object {
        const val EXTRA_MACRO_NAME = "macro_name"
        const val CHANNEL_ID = "recording_channel"
        const val NOTIF_ID = 1002

        // RecordingOverlayService가 실행 중인지 확인용
        var isRecording = false
            private set
    }

    private var windowManager: WindowManager? = null
    private var overlayRoot: View? = null

    private val recordedActions = mutableListOf<MacroActionData>()
    private var macroName = ""

    // 동작 간 딜레이 측정용
    private var lastActionEndTime = 0L
    private var touchDownTime = 0L
    private var touchDownX = 0f
    private var touchDownY = 0f
    private val swipeThresholdPx = 40f

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val gson = Gson()
    private val handler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        macroName = intent?.getStringExtra(EXTRA_MACRO_NAME) ?: "매크로"
        startForeground(NOTIF_ID, buildNotification())
        isRecording = true
        showOverlay()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isRecording = false
        removeOverlay()
        scope.cancel()
        super.onDestroy()
    }

    // ── 오버레이 ──────────────────────────────────────────────────────────

    private fun showOverlay() {
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val inflater = LayoutInflater.from(this)
        overlayRoot = inflater.inflate(R.layout.overlay_recording, null)

        overlayRoot?.findViewById<TextView>(R.id.tvMacroName)?.text = "\"$macroName\" 기록 중"
        overlayRoot?.findViewById<Button>(R.id.btnStopRecording)?.setOnClickListener {
            saveAndStop()
        }

        // 터치 캡처 영역
        overlayRoot?.findViewById<View>(R.id.touchCaptureArea)?.setOnTouchListener { _, event ->
            handleTouch(event)
            true
        }

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        windowManager?.addView(overlayRoot, params)
    }

    private fun removeOverlay() {
        overlayRoot?.let { windowManager?.removeView(it) }
        overlayRoot = null
    }

    // ── 터치 처리 ──────────────────────────────────────────────────────────

    private fun handleTouch(event: MotionEvent) {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                touchDownTime = System.currentTimeMillis()
                touchDownX = event.rawX
                touchDownY = event.rawY
            }
            MotionEvent.ACTION_UP -> {
                val upTime = System.currentTimeMillis()
                val upX = event.rawX
                val upY = event.rawY

                val duration = upTime - touchDownTime
                val delay = if (lastActionEndTime == 0L) 0L else (touchDownTime - lastActionEndTime).coerceAtLeast(0L)
                val dx = upX - touchDownX
                val dy = upY - touchDownY
                val distance = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat()

                val action = when {
                    distance > swipeThresholdPx -> MacroActionData(
                        actionType = "SWIPE",
                        x = touchDownX, y = touchDownY,
                        x2 = upX, y2 = upY,
                        duration = duration.coerceAtLeast(200L),
                        delay = delay
                    )
                    duration > 500 -> MacroActionData(
                        actionType = "LONG_PRESS",
                        x = touchDownX, y = touchDownY,
                        duration = duration,
                        delay = delay
                    )
                    else -> MacroActionData(
                        actionType = "TAP",
                        x = touchDownX, y = touchDownY,
                        duration = 100L,
                        delay = delay
                    )
                }

                recordedActions.add(action)
                lastActionEndTime = upTime
                updateCountDisplay()
                showRipple(touchDownX, touchDownY)
            }
        }
    }

    private fun updateCountDisplay() {
        handler.post {
            overlayRoot?.findViewById<TextView>(R.id.tvActionCount)
                ?.text = "${recordedActions.size}개 기록됨"
        }
    }

    private fun showRipple(x: Float, y: Float) {
        // 터치 위치에 잠깐 원형 표시 (시각적 피드백)
        handler.post {
            val ripple = View(this).apply {
                setBackgroundResource(R.drawable.ripple_circle)
            }
            val params = WindowManager.LayoutParams(
                80, 80,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                else
                    @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                this.x = (x - 40).toInt()
                this.y = (y - 40).toInt()
            }
            windowManager?.addView(ripple, params)
            handler.postDelayed({ windowManager?.removeView(ripple) }, 400)
        }
    }

    // ── 저장 ──────────────────────────────────────────────────────────────

    private fun saveAndStop() {
        if (recordedActions.isEmpty()) {
            Toast.makeText(this, "기록된 동작이 없습니다", Toast.LENGTH_SHORT).show()
            stopSelf()
            return
        }

        scope.launch {
            val actionsJson = gson.toJson(recordedActions)
            MacroDatabase.getDatabase(applicationContext).macroDao().insertMacro(
                Macro(name = macroName, actionsJson = actionsJson)
            )
            withContext(Dispatchers.Main) {
                Toast.makeText(applicationContext, "'$macroName' 매크로가 저장되었습니다 (${recordedActions.size}개 동작)", Toast.LENGTH_SHORT).show()
                stopSelf()
            }
        }
    }

    // ── 알림 ──────────────────────────────────────────────────────────────

    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "매크로 기록", NotificationManager.IMPORTANCE_HIGH)
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("매크로 기록 중: $macroName")
            .setContentText("화면을 터치하여 동작을 기록하세요. 완료 버튼으로 저장합니다.")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .build()
    }
}
