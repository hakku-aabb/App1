package com.jarvis.macroapp.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.jarvis.macroapp.MainActivity
import com.jarvis.macroapp.R
import com.jarvis.macroapp.data.MacroActionData
import com.jarvis.macroapp.data.MacroDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 백그라운드에서 지속적으로 음성을 인식하는 포그라운드 서비스.
 *
 * 지원 명령어:
 *   - "자비스 [매크로이름] 실행해줘" → 해당 매크로 재생
 *   - "자비스 [매크로이름] 기록해줘" → 녹화 오버레이 시작
 *   - "자비스 [매크로이름] 삭제해줘" → 매크로 삭제
 */
class JarvisVoiceService : Service() {

    private var speechRecognizer: SpeechRecognizer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val gson = Gson()
    private var isRunning = false

    companion object {
        const val CHANNEL_ID = "jarvis_voice_channel"
        const val NOTIF_ID = 1001

        const val ACTION_STOP = "com.jarvis.macroapp.STOP_VOICE"
    }

    override fun onBind(intent: Intent): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startForeground(NOTIF_ID, buildNotification())
        isRunning = true
        startListening()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        speechRecognizer?.destroy()
        speechRecognizer = null
        scope.cancel()
        super.onDestroy()
    }

    // ── 음성 인식 ──────────────────────────────────────────────────────────

    private fun startListening() {
        if (!isRunning) return
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return

        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(recognitionListener)
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
        }
        speechRecognizer?.startListening(intent)
    }

    private fun scheduleRestart(delayMs: Long = 800L) {
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ startListening() }, delayMs)
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onResults(results: Bundle?) {
            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val text = matches?.firstOrNull()?.lowercase()?.trim() ?: ""
            if (text.isNotEmpty()) processCommand(text)
            scheduleRestart()
        }

        override fun onError(error: Int) {
            // ERROR_NO_MATCH(7), ERROR_SPEECH_TIMEOUT(6) 는 정상 – 재시작만
            scheduleRestart(1000L)
        }
    }

    // ── 명령 처리 ──────────────────────────────────────────────────────────

    private fun processCommand(text: String) {
        if (!text.contains("자비스")) return

        // "자비스 [이름] 실행" 패턴
        val executeRegex = Regex("자비스\\s+(.+?)\\s+(실행|재생|시작)")
        executeRegex.find(text)?.let { match ->
            val name = match.groupValues[1].trim()
            executeMacro(name)
            return
        }

        // "자비스 [이름] 기록|녹화|저장" 패턴
        val recordRegex = Regex("자비스\\s+(.+?)\\s+(기록|녹화|저장)")
        recordRegex.find(text)?.let { match ->
            val name = match.groupValues[1].trim()
            startRecording(name)
            return
        }

        // "자비스 [이름] 삭제" 패턴
        val deleteRegex = Regex("자비스\\s+(.+?)\\s+삭제")
        deleteRegex.find(text)?.let { match ->
            val name = match.groupValues[1].trim()
            deleteMacro(name)
            return
        }
    }

    private fun executeMacro(name: String) {
        scope.launch {
            val macro = MacroDatabase.getDatabase(applicationContext).macroDao().getMacroByName(name)
            if (macro == null) {
                showToast("매크로 '$name'을 찾을 수 없습니다")
                return@launch
            }
            val type = object : TypeToken<List<MacroActionData>>() {}.type
            val actions: List<MacroActionData> = gson.fromJson(macro.actionsJson, type)

            withContext(Dispatchers.Main) {
                if (!MacroAccessibilityService.isReady()) {
                    showToast("접근성 서비스를 먼저 활성화해 주세요")
                    return@withContext
                }
                showToast("'$name' 매크로를 실행합니다")
                MacroAccessibilityService.playMacro(actions) {
                    showToast("'$name' 매크로 완료!")
                }
            }
        }
    }

    private fun startRecording(name: String) {
        val intent = Intent(this, RecordingOverlayService::class.java).apply {
            putExtra(RecordingOverlayService.EXTRA_MACRO_NAME, name)
        }
        startService(intent)
        showToast("'$name' 매크로 기록을 시작합니다")
    }

    private fun deleteMacro(name: String) {
        scope.launch {
            val db = MacroDatabase.getDatabase(applicationContext)
            val macro = db.macroDao().getMacroByName(name)
            if (macro != null) {
                db.macroDao().deleteMacro(macro)
                showToast("'$name' 매크로를 삭제했습니다")
            } else {
                showToast("매크로 '$name'을 찾을 수 없습니다")
            }
        }
    }

    private fun showToast(msg: String) {
        handler.post { Toast.makeText(applicationContext, msg, Toast.LENGTH_SHORT).show() }
    }

    // ── 알림 ──────────────────────────────────────────────────────────────

    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "자비스 음성 서비스", NotificationManager.IMPORTANCE_LOW)
            )
        }

        val stopIntent = PendingIntent.getService(
            this, 0,
            Intent(this, JarvisVoiceService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("자비스 대기 중")
            .setContentText("\"자비스 [매크로이름] 실행해줘\" 라고 말해보세요")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_delete, "서비스 종료", stopIntent)
            .setOngoing(true)
            .build()
    }
}
