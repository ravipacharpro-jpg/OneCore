package ai.onecore.app

import ai.onecore.core.orchestrator.BridgeProcessManager
import ai.onecore.core.orchestrator.DynamicIslandPrefs
import ai.onecore.core.orchestrator.OneCoreAccessibilityService
import ai.onecore.core.orchestrator.OpenCodeAdapter
import ai.onecore.core.orchestrator.OrchestratorEvent
import ai.onecore.core.vault.VaultRepository
import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.media.MediaPlayer
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sin

class DynamicIslandService : Service(), TextToSpeech.OnInitListener {

    private enum class IslandState { IDLE, LISTENING, THINKING, SPEAKING, MENU }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var windowManager: WindowManager? = null
    private var islandView: DynamicIslandView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var speechRecognizer: SpeechRecognizer? = null
    private var audioManager: AudioManager? = null
    private var recordingCallback: AudioManager.AudioRecordingCallback? = null
    private var modeChangedListener: Any? = null
    private var pausedForAudioConflict = false
    private var isRecognizerActive = false
    private var tts: TextToSpeech? = null
    private var mediaPlayer: MediaPlayer? = null
    private var ttsReady = false

    private var currentState = IslandState.IDLE
    private var awaitingCommandAfterWake = false
    private var voiceSessionId: String? = null
    private var statusText = "TunTun"
    private var subText = ""
    private var currentRms = 0f

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        registerAudioSafetyMonitors()
        tts = TextToSpeech(this, this)
        startForegroundNotification()
        attachOverlayIfPermitted()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "onStartCommand action=${intent?.action}")
        when (intent?.action) {
            DynamicIslandPrefs.ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_LISTEN_NOW -> {
                attachOverlayIfPermitted()
                startListening(isWakePass = false)
            }
            DynamicIslandPrefs.ACTION_REFRESH -> {
                applyVoicePreferences()
                if (DynamicIslandPrefs.isHandsFreeWakeWord(this) && currentState == IslandState.IDLE) {
                    scheduleWakeListening(400L)
                }
            }
            else -> {
                attachOverlayIfPermitted()
                if (DynamicIslandPrefs.isHandsFreeWakeWord(this) && currentState == IslandState.IDLE) {
                    scheduleWakeListening(600L)
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        unregisterAudioSafetyMonitors()
        isRecognizerActive = false
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
        detachOverlay()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onInit(status: Int) {
        ttsReady = status == TextToSpeech.SUCCESS
        if (ttsReady) {
            applyVoicePreferences()
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    mainHandler.post {
                        if (utteranceId == "wake_ack") {
                            awaitingCommandAfterWake = true
                            startListening(isWakePass = false)
                        } else if (currentState == IslandState.SPEAKING) {
                            if (DynamicIslandPrefs.isHandsFreeWakeWord(this@DynamicIslandService)) {
                                // Continuous conversation: automatically listen for follow-up turn!
                                awaitingCommandAfterWake = true
                                startListening(isWakePass = false)
                            } else {
                                transitionTo(IslandState.IDLE, "TunTun", "")
                            }
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    mainHandler.post {
                        transitionTo(IslandState.IDLE, "TunTun", "")
                    }
                }
            })
        }
    }

    private fun applyVoicePreferences() {
        val engine = tts ?: return
        if (!ttsReady) return
        val prefs = getSharedPreferences("onecore_ui", Context.MODE_PRIVATE)
        val preset = DynamicIslandPrefs.getVoicePreset(this)
        val gender = DynamicIslandPrefs.getVoiceGender(this)
        val baseSpeed = prefs.getFloat("tts_speech_rate", 0.96f).coerceIn(0.6f, 1.8f)
        val (pitch, speedMul, preferEn) = when (preset) {
            "nova" -> Triple(1.06f, 1.02f, false)
            "aria" -> Triple(1.10f, 1.04f, false)
            "kore" -> Triple(0.98f, 0.98f, false)
            "swara" -> Triple(1.04f, 1.00f, false)
            "madhur" -> Triple(0.84f, 0.98f, false)
            "neerja" -> Triple(1.06f, 1.00f, true)
            "prabhat" -> Triple(0.82f, 0.98f, true)
            "onyx" -> Triple(0.78f, 0.96f, false)
            "shimmer" -> Triple(1.12f, 1.00f, false)
            "coral" -> Triple(1.03f, 1.02f, false)
            "sage" -> Triple(0.95f, 0.97f, false)
            else -> Triple(if (gender == "male") 0.84f else 1.06f, 1.0f, false)
        }

        val locale = if (preferEn) Locale("en", "IN") else Locale("hi", "IN")
        if (engine.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) {
            engine.language = locale
        } else {
            engine.language = Locale.US
        }
        engine.setSpeechRate((baseSpeed * speedMul).coerceIn(0.6f, 1.8f))
        engine.setPitch(pitch)

        runCatching {
            val voices = engine.voices?.toList().orEmpty()
            val wantMale = gender == "male" || preset in setOf("madhur", "prabhat", "onyx")
            val targetVoice = voices
                .filter { v -> v.locale.language == locale.language }
                .sortedByDescending { v ->
                    val n = v.name.lowercase()
                    var score = 0
                    if (n.contains("network")) score += 4
                    if (wantMale && (n.contains("male") || n.contains("-m-") || n.contains("hid") || n.contains("end"))) score += 3
                    if (!wantMale && (n.contains("female") || n.contains("-f-") || n.contains("hia") || n.contains("enc"))) score += 3
                    score
                }
                .firstOrNull()
            if (targetVoice != null) {
                engine.voice = targetVoice
            }
        }
    }

    private fun startForegroundNotification() {
        val channelId = "onecore_dynamic_island"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (nm != null && nm.getNotificationChannel(channelId) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(channelId, "TunTun Dynamic Island", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
        val openIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val openPi = PendingIntent.getActivity(
            this, 21, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, DynamicIslandService::class.java).setAction(DynamicIslandPrefs.ACTION_STOP)
        val stopPi = PendingIntent.getService(
            this, 22, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val speakIntent = Intent(this, DynamicIslandService::class.java).setAction(ACTION_LISTEN_NOW)
        val speakPi = PendingIntent.getService(
            this, 23, speakIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notif = builder
            .setContentTitle("TunTun Voice Island")
            .setContentText("Tap pill or say \"${DynamicIslandPrefs.getWakeWord(this)}\"")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(Notification.Action.Builder(null, "Speak", speakPi).build())
            .addAction(Notification.Action.Builder(null, "Turn Off", stopPi).build())
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                4109,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(4109, notif)
        }
    }

    private fun getStatusBarHeight(): Int {
        val resId = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) resources.getDimensionPixelSize(resId) else dp(32)
    }

    private fun attachOverlayIfPermitted() {
        if (!DynamicIslandPrefs.hasOverlayPermission(this) || islandView != null) return
        val wm = windowManager ?: return
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val screenW = resources.displayMetrics.widthPixels
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = ((screenW - dp(138)) / 2).coerceAtLeast(dp(12))
            y = dp(44)
        }
        val view = DynamicIslandView(this)
        layoutParams = lp
        islandView = view
        runCatching { wm.addView(view, lp) }
            .onFailure { Log.e(TAG, "addView failed", it) }
    }

    private fun detachOverlay() {
        val v = islandView ?: return
        runCatching { windowManager?.removeView(v) }
        islandView = null
        layoutParams = null
    }

    private fun transitionTo(state: IslandState, title: String, subtitle: String) {
        currentState = state
        statusText = title
        subText = subtitle
        islandView?.animateToState(state)
    }

    private fun isCallOrRingActive(): Boolean {
        val mode = audioManager?.mode ?: AudioManager.MODE_NORMAL
        return mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_IN_COMMUNICATION ||
            mode == AudioManager.MODE_RINGTONE
    }

    private fun isOtherAppUsingMic(): Boolean {
        if (isCallOrRingActive()) return true
        if (isRecognizerActive) return false
        return runCatching { audioManager?.activeRecordingConfigurations?.isNotEmpty() == true }
            .getOrDefault(false)
    }

    private val conflictRecheckRunnable = Runnable {
        if (pausedForAudioConflict) {
            if (!isOtherAppUsingMic()) {
                handleAudioConflictCleared()
            } else {
                scheduleConflictRecheck()
            }
        }
    }

    private fun scheduleConflictRecheck() {
        mainHandler.removeCallbacks(conflictRecheckRunnable)
        mainHandler.postDelayed(conflictRecheckRunnable, 4000L)
    }

    private fun pauseWakeForAudioConflict(reason: String) {
        pausedForAudioConflict = true
        mainHandler.removeCallbacks(wakeRunnable)
        if (currentState == IslandState.IDLE) {
            transitionTo(IslandState.IDLE, "TunTun", reason)
        }
        scheduleConflictRecheck()
    }

    private fun handleAudioConflictCleared() {
        if (!pausedForAudioConflict) return
        pausedForAudioConflict = false
        mainHandler.removeCallbacks(conflictRecheckRunnable)
        if (currentState == IslandState.IDLE) {
            transitionTo(IslandState.IDLE, "TunTun", "")
            if (DynamicIslandPrefs.isHandsFreeWakeWord(this)) {
                scheduleWakeListening(1200L)
            }
        }
    }

    private fun registerAudioSafetyMonitors() {
        val am = audioManager ?: return
        val recCb = object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) {
                mainHandler.post {
                    if (!isRecognizerActive) {
                        if (!configs.isNullOrEmpty() || isCallOrRingActive()) {
                            if (DynamicIslandPrefs.isHandsFreeWakeWord(this@DynamicIslandService) &&
                                currentState == IslandState.IDLE
                            ) {
                                pauseWakeForAudioConflict(
                                    if (isCallOrRingActive()) "Paused · Call" else "Paused · Mic busy",
                                )
                            }
                        } else if (pausedForAudioConflict && !isCallOrRingActive()) {
                            handleAudioConflictCleared()
                        }
                    }
                }
            }
        }
        recordingCallback = recCb
        runCatching { am.registerAudioRecordingCallback(recCb, mainHandler) }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val modeListener = AudioManager.OnModeChangedListener {
                mainHandler.post {
                    if (isCallOrRingActive()) {
                        isRecognizerActive = false
                        if (speechRecognizer != null) {
                            runCatching {
                                speechRecognizer?.cancel()
                                speechRecognizer?.destroy()
                            }
                            speechRecognizer = null
                        }
                        if (currentState == IslandState.LISTENING || currentState == IslandState.IDLE) {
                            transitionTo(IslandState.IDLE, "TunTun", "Paused · Call")
                        }
                        pauseWakeForAudioConflict("Paused · Call")
                    } else if (pausedForAudioConflict && !isOtherAppUsingMic()) {
                        handleAudioConflictCleared()
                    }
                }
            }
            modeChangedListener = modeListener
            runCatching { am.addOnModeChangedListener(mainExecutor, modeListener) }
        }
    }

    private fun unregisterAudioSafetyMonitors() {
        val am = audioManager ?: return
        recordingCallback?.let { runCatching { am.unregisterAudioRecordingCallback(it) } }
        recordingCallback = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (modeChangedListener as? AudioManager.OnModeChangedListener)?.let {
                runCatching { am.removeOnModeChangedListener(it) }
            }
        }
        modeChangedListener = null
    }

    private fun scheduleWakeListening(delayMs: Long) {
        mainHandler.removeCallbacks(wakeRunnable)
        mainHandler.postDelayed(wakeRunnable, delayMs)
    }

    private val wakeRunnable = Runnable {
        if (currentState == IslandState.IDLE && DynamicIslandPrefs.isHandsFreeWakeWord(this)) {
            if (isOtherAppUsingMic()) {
                pauseWakeForAudioConflict(
                    if (isCallOrRingActive()) "Paused · Call" else "Paused · Mic busy",
                )
            } else {
                pausedForAudioConflict = false
                startListening(isWakePass = true)
            }
        }
    }

    private fun startListening(isWakePass: Boolean) {
        if (isCallOrRingActive()) {
            pauseWakeForAudioConflict("Paused · Call")
            return
        }
        if (isWakePass && isOtherAppUsingMic()) {
            pauseWakeForAudioConflict("Paused · Mic busy")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            transitionTo(IslandState.SPEAKING, "Speech unavailable", "Enable Google Speech Services")
            speak("Speech recognition is not available on this device.")
            return
        }
        mainHandler.removeCallbacks(wakeRunnable)
        val wasListening = speechRecognizer != null
        isRecognizerActive = false
        runCatching {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        }
        speechRecognizer = null
        mainHandler.postDelayed({
            launchSpeechRecognizer(isWakePass)
        }, if (!isWakePass && wasListening) 260L else 120L)
    }

    private fun launchSpeechRecognizer(isWakePass: Boolean) {
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (!isWakePass) {
                        transitionTo(IslandState.LISTENING, "Listening...", "Speak your command")
                    }
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {
                    currentRms = ((rmsdB + 2f) / 12f).coerceIn(0.05f, 1.0f)
                    islandView?.invalidate()
                }

                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}

                override fun onError(error: Int) {
                    isRecognizerActive = false
                    Log.w(TAG, "SpeechRecognizer onError=$error isWakePass=$isWakePass")
                    if (isWakePass) {
                        if (currentState == IslandState.IDLE && DynamicIslandPrefs.isHandsFreeWakeWord(this@DynamicIslandService)) {
                            val backoff = when (error) {
                                SpeechRecognizer.ERROR_AUDIO, SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 5000L
                                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 400L
                                else -> 1200L
                            }
                            scheduleWakeListening(backoff)
                        }
                    } else if (awaitingCommandAfterWake && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) {
                        // Silent follow-up timeout: quietly return to hands-free wake mode
                        awaitingCommandAfterWake = false
                        transitionTo(IslandState.IDLE, "TunTun", "")
                        if (DynamicIslandPrefs.isHandsFreeWakeWord(this@DynamicIslandService)) {
                            scheduleWakeListening(300L)
                        }
                    } else {
                        val msg = when (error) {
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Allow Mic permission"
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Mic busy, tap again"
                            SpeechRecognizer.ERROR_AUDIO -> "Mic in use by another app"
                            SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network error"
                            else -> "Didn't catch that"
                        }
                        transitionTo(IslandState.SPEAKING, "Voice", msg)
                        mainHandler.postDelayed({
                            if (currentState == IslandState.SPEAKING) {
                                transitionTo(IslandState.IDLE, "TunTun", "")
                                if (DynamicIslandPrefs.isHandsFreeWakeWord(this@DynamicIslandService)) {
                                    scheduleWakeListening(1200L)
                                }
                            }
                        }, 1600L)
                    }
                }

                override fun onResults(results: Bundle?) {
                    isRecognizerActive = false
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.trim().orEmpty()
                    handleSpeechResult(spoken, isWakePass)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (!isWakePass) {
                        val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()?.trim().orEmpty()
                        if (partial.isNotEmpty()) {
                            subText = partial
                            islandView?.invalidate()
                        }
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
        }

        val recIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
        }
        if (!isWakePass) {
            transitionTo(IslandState.LISTENING, "Listening...", "Speak now")
        }
        isRecognizerActive = true
        runCatching { speechRecognizer?.startListening(recIntent) }
            .onFailure { isRecognizerActive = false }
    }

    private fun stopListening() {
        runCatching { speechRecognizer?.stopListening() }
    }

    private fun handleSpeechResult(spoken: String, isWakePass: Boolean) {
        if (spoken.isBlank()) {
            transitionTo(IslandState.IDLE, "TunTun", "")
            if (DynamicIslandPrefs.isHandsFreeWakeWord(this)) scheduleWakeListening(1200L)
            return
        }

        if (isWakePass) {
            val wake = DynamicIslandPrefs.getWakeWord(this).lowercase()
            val lower = spoken.lowercase()
            val wakeAliases = listOf(
                wake,
                "hey tuntun",
                "hey tun tun",
                "he tuntun",
                "hey toon toon",
                "toon toon",
                "hey tantan",
                "tuntun",
                "tun tun",
                "हे टुनटुन",
                "हे टुन टुन",
                "हे तुनतुन",
                "हे टनटन",
                "टुनटुन",
                "टुन टुन",
                "तुनतुन",
            ).distinct().filter { it.isNotBlank() }

            var matchedIdx = -1
            var matchedLen = 0
            for (alias in wakeAliases) {
                val i = lower.indexOf(alias)
                if (i >= 0) {
                    matchedIdx = i
                    matchedLen = alias.length
                    break
                }
            }
            if (matchedIdx < 0) {
                if (currentState == IslandState.IDLE && DynamicIslandPrefs.isHandsFreeWakeWord(this)) {
                    scheduleWakeListening(700L)
                }
                return
            }
            val remainder = spoken.substring(matchedIdx + matchedLen).trim(' ', ',', '.', '?', '!')
            if (remainder.isBlank()) {
                transitionTo(IslandState.LISTENING, "Yes?", "Listening...")
                speak("Haan, boliye?", utteranceId = "wake_ack")
                return
            }
            processVoiceCommand(remainder)
        } else {
            awaitingCommandAfterWake = false
            processVoiceCommand(spoken)
        }
    }

    private fun processVoiceCommand(command: String) {
        val lower = command.lowercase()
        transitionTo(IslandState.THINKING, "Thinking...", command)

        // 1. Direct Island / App / Device controls
        when {
            lower.contains("island band") || lower.contains("turn off island") || lower.contains("close island") -> {
                speak("Dynamic Island band kar raha hoon.")
                mainHandler.postDelayed({ DynamicIslandPrefs.stopService(this) }, 1400L)
                return
            }
            lower.contains("who are you") || lower.contains("tum kaun") || lower.contains("tu kaun") ||
                lower.contains("aap kaun") || lower.contains("your name") || lower.contains("tumhara naam") ||
                lower.contains("tera naam") -> {
                val intro = "Main TunTun hoon, aapka voice AI assistant!"
                transitionTo(IslandState.SPEAKING, "TunTun", intro)
                speak(intro)
                return
            }
            lower.contains("open app") || lower.contains("onecore kholo") || lower.contains("tuntun kholo") || lower.contains("app kholo") -> {
                openMainApp()
                transitionTo(IslandState.SPEAKING, "Opening TunTun", command)
                speak("TunTun open kar raha hoon.")
                return
            }
            lower.contains("wifi") || lower.contains("wi-fi") -> {
                val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    Intent(Settings.Panel.ACTION_WIFI)
                } else {
                    Intent(Settings.ACTION_WIFI_SETTINGS)
                }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { startActivity(intent) }
                transitionTo(IslandState.SPEAKING, "Wi-Fi Panel", "Opened Wi-Fi settings")
                speak("Wi-Fi settings khol di hain.")
                return
            }
            lower.contains("bluetooth") -> {
                runCatching {
                    startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                transitionTo(IslandState.SPEAKING, "Bluetooth", "Opened Bluetooth settings")
                speak("Bluetooth settings khol di hain.")
                return
            }
            lower.contains("phone settings") || lower.contains("system settings") -> {
                runCatching {
                    startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                transitionTo(IslandState.SPEAKING, "Settings", "Opened Android settings")
                speak("Phone settings khol di hain.")
                return
            }
            lower.contains("read screen") || lower.contains("screen padho") || lower.contains("screen par kya") -> {
                if (!OneCoreAccessibilityService.isEnabled()) {
                    transitionTo(IslandState.SPEAKING, "Accessibility Off", "Enable TunTun Voice Control")
                    speak("Screen padhne ke liye Android Accessibility me TunTun Voice Control on karein.")
                    return
                }
                val summary = OneCoreAccessibilityService.readScreenSummary().ifBlank { "Screen par koi readable text nahi mila." }
                transitionTo(IslandState.SPEAKING, "Screen Summary", summary.take(80))
                speak(summary.take(260))
                return
            }
            lower == "back" || lower.contains("go back") || lower.contains("peeche jao") -> {
                if (OneCoreAccessibilityService.performBack()) {
                    transitionTo(IslandState.IDLE, "TunTun", "")
                } else {
                    transitionTo(IslandState.SPEAKING, "Accessibility Off", "Enable TunTun Voice Control")
                    speak("Back action ke liye Accessibility permission on karein.")
                }
                return
            }
            lower == "home" || lower.contains("go home") || lower.contains("home screen") -> {
                OneCoreAccessibilityService.performHome()
                transitionTo(IslandState.IDLE, "TunTun", "")
                return
            }
            lower.contains("notification") -> {
                OneCoreAccessibilityService.openNotifications()
                transitionTo(IslandState.IDLE, "TunTun", "")
                return
            }
            lower.contains("screenshot") -> {
                if (OneCoreAccessibilityService.takeScreenshot()) {
                    transitionTo(IslandState.SPEAKING, "Screenshot", "Captured")
                    speak("Screenshot le liya.")
                } else {
                    transitionTo(IslandState.SPEAKING, "Accessibility Off", "Enable TunTun Voice Control")
                    speak("Screenshot ke liye Accessibility permission on karein.")
                }
                return
            }
            lower.contains("slide") || lower.contains("move") || lower.contains("idhar") || lower.contains("udhar") ||
                lower.contains("left") || lower.contains("right") || lower.contains("baaye") || lower.contains("daaye") ||
                lower.contains("upar") || lower.contains("neeche") || lower.contains("niche") || lower.contains("center") ||
                lower.contains("side") || lower.contains("hato") -> {
                val dm = resources.displayMetrics
                val lp = layoutParams
                val viewW = islandView?.width ?: dp(62)
                val viewH = islandView?.height ?: dp(46)
                val curX = lp?.x ?: (dm.widthPixels / 2 - viewW / 2)
                val curY = lp?.y ?: dp(44)
                val targetX = when {
                    lower.contains("left") || lower.contains("baaye") || lower.contains("baye") -> dp(12)
                    lower.contains("right") || lower.contains("daaye") || lower.contains("daye") -> (dm.widthPixels - viewW - dp(12)).coerceAtLeast(12)
                    lower.contains("center") || lower.contains("bich") || lower.contains("beech") -> (dm.widthPixels - viewW) / 2
                    curX < dm.widthPixels / 2 -> (dm.widthPixels - viewW - dp(12)).coerceAtLeast(12)
                    else -> dp(12)
                }
                val targetY = when {
                    lower.contains("upar") || lower.contains("top") -> dp(44)
                    lower.contains("neeche") || lower.contains("niche") || lower.contains("bottom") -> (dm.heightPixels - viewH - dp(120)).coerceAtLeast(dp(44))
                    lower.contains("center") || lower.contains("bich") || lower.contains("beech") -> (dm.heightPixels - viewH) / 2
                    else -> curY
                }
                slideCharacterTo(targetX, targetY)
                transitionTo(IslandState.IDLE, "TunTun", "")
                if (DynamicIslandPrefs.isHandsFreeWakeWord(this)) {
                    scheduleWakeListening(700L)
                }
                return
            }
        }

        // 2. Explicit Agent / Chat forwarding commands -> dispatch to OneCore Agent
        val isAgentTask = listOf(
            "agent ko bhejo", "chat me bhejo", "chat mein bhejo", "send to agent", "send to chat",
            "setup karo", "bug report", "issue report", "codex", "hermes", "openclaw",
        ).any { lower.contains(it) }

        if (isAgentTask) {
            dispatchCommandToOneCoreAgent(command)
            transitionTo(IslandState.SPEAKING, "Sent to Agent", command)
            speak("Command TunTun agent ko bhej di hai.")
            return
        }

        // 3. Conversational AI response (via configured API or built-in OpenCode engine) — stays inside Dynamic Island!
        serviceScope.launch {
            val reply = withContext(Dispatchers.IO) {
                withTimeoutOrNull(20_000L) { queryAvailableApi(command) }
            }
            Log.d(TAG, "Voice AI reply len=${reply?.length ?: 0}")
            if (!reply.isNullOrBlank()) {
                transitionTo(IslandState.SPEAKING, "TunTun", reply)
                speak(reply)
            } else {
                val fallback = "Abhi jawab nahi mil paya, ek second baad phir try karein."
                transitionTo(IslandState.SPEAKING, "TunTun", fallback)
                speak(fallback)
            }
        }
    }

    private fun dispatchCommandToOneCoreAgent(command: String) {
        val intent = Intent(DynamicIslandPrefs.ACTION_VOICE_AGENT_COMMAND)
            .setPackage(packageName)
            .putExtra(DynamicIslandPrefs.EXTRA_COMMAND, command)
        sendBroadcast(intent)
        openMainApp(extraCommand = command)
    }

    private fun openMainApp(extraCommand: String? = null) {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            if (!extraCommand.isNullOrBlank()) {
                putExtra(DynamicIslandPrefs.EXTRA_COMMAND, extraCommand)
            }
        }
        runCatching { startActivity(intent) }
    }

    private suspend fun queryAvailableApi(prompt: String): String? {
        val vault = VaultRepository(this)
        val preferred = DynamicIslandPrefs.getApiProvider(this)
        val order = if (preferred == "auto") {
            listOf("gemini", "openai", "anthropic", "openrouter", "groq")
        } else {
            listOf(preferred, "gemini", "openai", "anthropic", "openrouter", "groq").distinct()
        }

        for (provider in order) {
            val token = vault.getToken(provider) ?: continue
            val result = when (provider) {
                "gemini" -> callGeminiApi(token, prompt)
                "openai" -> callOpenAiCompatible("https://api.openai.com/v1/chat/completions", "gpt-4o-mini", token, prompt)
                "openrouter" -> callOpenAiCompatible("https://openrouter.ai/api/v1/chat/completions", "openai/gpt-4o-mini", token, prompt)
                "groq" -> callOpenAiCompatible("https://api.groq.com/openai/v1/chat/completions", "llama-3.3-70b-versatile", token, prompt)
                "anthropic" -> callAnthropicApi(token, prompt)
                else -> null
            }
            if (!result.isNullOrBlank()) return result.trim()
        }
        // Fallback to built-in OpenCode engine via OpenCodeAdapter
        return callOpenCodeBridge(prompt)
    }

    private suspend fun callOpenCodeBridge(prompt: String): String? = runCatching {
        val bridge = BridgeProcessManager(applicationContext)
        bridge.ensureStarted()
        val vault = VaultRepository(applicationContext)
        val manifest = vault.manifest.value
        val adapter = OpenCodeAdapter(bridge)
        val voiceInstruction =
            "[VOICE ASSISTANT MODE: You are TunTun, a friendly AI voice assistant. Reply naturally and concisely in 1-2 short sentences in the user's language (Hindi/Hinglish/English) suitable for voice readout. Do NOT run tools or edit files unless explicitly asked.]\n\n$prompt"
        var finalReply: String? = null
        adapter.runPrompt(
            prompt = voiceInstruction,
            manifest = manifest,
            selectedModel = null,
            reasoningLevel = "Low",
            agentMode = "build",
            existingSessionId = voiceSessionId,
            tokenProvider = { provider -> vault.getToken(provider) },
        ).collect { ev ->
            when (ev) {
                is OrchestratorEvent.SessionStarted -> voiceSessionId = ev.sessionId
                is OrchestratorEvent.Completed -> {
                    finalReply = ev.finalMessage.text.trim().ifBlank { null }
                }
                else -> Unit
            }
        }
        finalReply
    }.onFailure {
        Log.e(TAG, "callOpenCodeBridge failed", it)
    }.getOrNull()

    private fun callGeminiApi(apiKey: String, prompt: String): String? = runCatching {
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey")
        val body = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().apply {
                put("parts", JSONArray().put(JSONObject().apply {
                    put("text", "Reply concisely in 1-2 short sentences suitable for voice readout in the user's language: $prompt")
                }))
            }))
            put("generationConfig", JSONObject().apply {
                put("maxOutputTokens", 120)
                put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
            })
        }
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            connectTimeout = 10000
            readTimeout = 15000
            doOutput = true
        }
        OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }
        if (conn.responseCode !in 200..299) return null
        val resp = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
        val json = JSONObject(resp)
        json.optJSONArray("candidates")
            ?.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts")
            ?.optJSONObject(0)
            ?.optString("text")
    }.getOrNull()

    private fun callOpenAiCompatible(endpoint: String, model: String, apiKey: String, prompt: String): String? = runCatching {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $apiKey")
            connectTimeout = 10000
            readTimeout = 15000
            doOutput = true
        }
        val body = JSONObject().apply {
            put("model", model)
            put("max_tokens", 120)
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", "Reply concisely in 1-2 short sentences suitable for voice readout."))
                put(JSONObject().put("role", "user").put("content", prompt))
            })
        }
        OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }
        if (conn.responseCode !in 200..299) return null
        val resp = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
        JSONObject(resp).optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("message")
            ?.optString("content")
    }.getOrNull()

    private fun callAnthropicApi(apiKey: String, prompt: String): String? = runCatching {
        val conn = (URL("https://api.anthropic.com/v1/messages").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-api-key", apiKey)
            setRequestProperty("anthropic-version", "2023-06-01")
            connectTimeout = 10000
            readTimeout = 15000
            doOutput = true
        }
        val body = JSONObject().apply {
            put("model", "claude-3-5-haiku-latest")
            put("max_tokens", 120)
            put("system", "Reply concisely in 1-2 short sentences suitable for voice readout.")
            put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", prompt)))
        }
        OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }
        if (conn.responseCode !in 200..299) return null
        val resp = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
        JSONObject(resp).optJSONArray("content")
            ?.optJSONObject(0)
            ?.optString("text")
    }.getOrNull()

    private fun speak(text: String, utteranceId: String = "island_reply") {
        val openAiKey = VaultRepository(this).getToken("openai")
        val preset = DynamicIslandPrefs.getVoicePreset(this)
        if (!openAiKey.isNullOrBlank() && utteranceId != "wake_ack") {
            val openAiVoice = when (preset) {
                "nova", "alloy", "shimmer", "onyx", "coral", "sage", "ash" -> preset
                "madhur", "prabhat" -> "onyx"
                "aria", "swara", "neerja" -> "nova"
                else -> "alloy"
            }
            serviceScope.launch {
                val audioFile = withContext(Dispatchers.IO) { synthesizeOpenAiSpeech(openAiKey, openAiVoice, text) }
                if (audioFile != null) {
                    runCatching {
                        mediaPlayer?.stop()
                        mediaPlayer?.release()
                        mediaPlayer = MediaPlayer().apply {
                            setDataSource(audioFile.absolutePath)
                            setOnCompletionListener {
                                audioFile.delete()
                                if (currentState == IslandState.SPEAKING) {
                                    transitionTo(IslandState.IDLE, "TunTun", "")
                                    if (DynamicIslandPrefs.isHandsFreeWakeWord(this@DynamicIslandService)) {
                                        scheduleWakeListening(1200L)
                                    }
                                }
                            }
                            prepare()
                            start()
                        }
                        return@launch
                    }
                }
                speakViaLocalTts(text, utteranceId)
            }
            return
        }
        speakViaLocalTts(text, utteranceId)
    }

    private fun speakViaLocalTts(text: String, utteranceId: String) {
        if (!ttsReady || tts == null) {
            Log.w(TAG, "TTS not ready when speaking: $text")
            mainHandler.postDelayed({
                if (utteranceId == "wake_ack") {
                    awaitingCommandAfterWake = true
                    startListening(isWakePass = false)
                } else if (currentState == IslandState.SPEAKING) {
                    transitionTo(IslandState.IDLE, "TunTun", "")
                    if (DynamicIslandPrefs.isHandsFreeWakeWord(this)) {
                        scheduleWakeListening(1000L)
                    }
                }
            }, 1400L)
            return
        }
        applyVoicePreferences()
        val params = Bundle()
        val res = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
        if (res != TextToSpeech.SUCCESS) {
            Log.w(TAG, "tts.speak failed res=$res")
            mainHandler.postDelayed({
                if (currentState == IslandState.SPEAKING) {
                    transitionTo(IslandState.IDLE, "TunTun", "")
                    if (DynamicIslandPrefs.isHandsFreeWakeWord(this)) {
                        scheduleWakeListening(1000L)
                    }
                }
            }, 1200L)
        }
    }

    private fun synthesizeOpenAiSpeech(apiKey: String, voice: String, text: String): java.io.File? = runCatching {
        val conn = (URL("https://api.openai.com/v1/audio/speech").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $apiKey")
            connectTimeout = 8000
            readTimeout = 15000
            doOutput = true
        }
        val body = JSONObject().apply {
            put("model", "tts-1")
            put("input", text.take(400))
            put("voice", voice)
            put("response_format", "mp3")
        }
        OutputStreamWriter(conn.outputStream).use { it.write(body.toString()) }
        if (conn.responseCode !in 200..299) return null
        val outFile = java.io.File(cacheDir, "island_tts_${System.currentTimeMillis()}.mp3")
        conn.inputStream.use { inp -> outFile.outputStream().use { out -> inp.copyTo(out) } }
        outFile
    }.getOrNull()

    private var slideAnimator: ValueAnimator? = null

    private fun slideCharacterTo(targetX: Int, targetY: Int, durationMs: Long = 520L) {
        val lp = layoutParams ?: return
        val wm = windowManager ?: return
        val view = islandView ?: return
        val startX = lp.x
        val startY = lp.y
        slideAnimator?.cancel()
        slideAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = OvershootInterpolator(0.85f)
            addUpdateListener { va ->
                val f = va.animatedFraction
                val nx = (startX + (targetX - startX) * f).toInt()
                val ny = (startY + (targetY - startY) * f).toInt()
                val dx = (nx - lp.x).toFloat()
                val dy = (ny - lp.y).toFloat()
                lp.x = nx
                lp.y = ny
                view.pushGlideTrail(-dx * 0.8f, -dy * 0.8f)
                runCatching { wm.updateViewLayout(view, lp) }
            }
            start()
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpF(v: Float): Float = v * resources.displayMetrics.density

    private inner class DynamicIslandView(context: Context) : View(context) {
        private var animWidth = dpF(62f)
        private var animHeight = dpF(46f)
        private var animRadius = dpF(23f)
        private var wavePhase = 0f

        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0A0A0D")
            style = Paint.Style.FILL
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2A2D36")
            style = Paint.Style.STROKE
            strokeWidth = dpF(1.1f)
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#30D158")
            style = Paint.Style.FILL
        }
        private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
            strokeWidth = dpF(2.6f)
        }
        private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = dpF(13f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#A1A6B3")
            textSize = dpF(11.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }

        private val rect = RectF()
        private val eyeRect = RectF()
        private var sizeAnimator: ValueAnimator? = null
        private var blinkTickCount = 0
        private var eyeOpenRatio = 1f
        private var gazeOffsetX = 0f
        private var gazeOffsetY = 0f
        private val ghostTrail = ArrayDeque<Pair<Float, Float>>(5)

        fun pushGlideTrail(dx: Float, dy: Float) {
            if (ghostTrail.size >= 4) ghostTrail.removeFirst()
            ghostTrail.addLast(dx.coerceIn(-dpF(14f), dpF(14f)) to dy.coerceIn(-dpF(10f), dpF(10f)))
            invalidate()
        }

        private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }

        private val waveTick = object : Runnable {
            override fun run() {
                wavePhase += 0.24f
                blinkTickCount++
                // Natural blink every ~68 frames (~2.8-3.5s)
                val cyclePos = blinkTickCount % 72
                eyeOpenRatio = when (cyclePos) {
                    68, 70 -> 0.45f
                    69 -> 0.14f
                    else -> 1f
                }
                if (currentState == IslandState.IDLE && !isDragging) {
                    val lookCycle = (blinkTickCount / 45) % 4
                    gazeOffsetX = when (lookCycle) {
                        1 -> -dpF(1.8f)
                        3 -> dpF(1.8f)
                        else -> 0f
                    }
                    gazeOffsetY = 0f
                } else if (currentState == IslandState.THINKING) {
                    gazeOffsetX = (sin(wavePhase * 0.45) * dpF(2.2f)).toFloat()
                    gazeOffsetY = -dpF(1.6f)
                } else if (!isDragging) {
                    gazeOffsetX = 0f
                    gazeOffsetY = 0f
                }
                if (ghostTrail.size >= 4) ghostTrail.removeFirst()
                ghostTrail.addLast(gazeOffsetX to gazeOffsetY)
                invalidate()
                val nextDelay = if (currentState == IslandState.IDLE) 48L else 32L
                postDelayed(this, nextDelay)
            }
        }

        init {
            post(waveTick)
        }

        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var downRawX = 0f
        private var downRawY = 0f
        private var startLpX = 0
        private var startLpY = 0
        private var isDragging = false
        private var longPressTriggered = false
        private val longPressRunnable = Runnable {
            if (!isDragging) {
                longPressTriggered = true
                if (currentState == IslandState.MENU) {
                    transitionTo(IslandState.IDLE, "TunTun", "")
                } else {
                    transitionTo(IslandState.MENU, "Speak  ·  App  ·  Off", "")
                }
            }
        }

        private fun handleTap(e: MotionEvent) {
            Log.d(TAG, "Island tapped in state=$currentState x=${e.x}")
            when (currentState) {
                IslandState.IDLE -> startListening(isWakePass = false)
                IslandState.LISTENING -> {
                    stopListening()
                    transitionTo(IslandState.IDLE, "TunTun", "")
                }
                IslandState.SPEAKING -> {
                    runCatching { tts?.stop() }
                    runCatching { mediaPlayer?.stop() }
                    // Instant barge-in: tap while speaking to interrupt and speak immediately
                    startListening(isWakePass = false)
                }
                IslandState.THINKING -> {
                    transitionTo(IslandState.IDLE, "TunTun", "")
                }
                IslandState.MENU -> {
                    val third = animWidth / 3f
                    when {
                        e.x < third -> startListening(isWakePass = false)
                        e.x < third * 2f -> {
                            openMainApp()
                            transitionTo(IslandState.IDLE, "TunTun", "")
                        }
                        else -> DynamicIslandPrefs.stopService(this@DynamicIslandService)
                    }
                }
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(animWidth.toInt().coerceAtLeast(1), animHeight.toInt().coerceAtLeast(1))
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startLpX = this@DynamicIslandService.layoutParams?.x ?: 0
                    startLpY = this@DynamicIslandService.layoutParams?.y ?: 0
                    isDragging = false
                    longPressTriggered = false
                    mainHandler.removeCallbacks(longPressRunnable)
                    mainHandler.postDelayed(longPressRunnable, 450L)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        isDragging = true
                        mainHandler.removeCallbacks(longPressRunnable)
                        val lp = this@DynamicIslandService.layoutParams
                        if (lp != null) {
                            val maxX = (resources.displayMetrics.widthPixels - width).coerceAtLeast(0)
                            val maxY = (resources.displayMetrics.heightPixels - height).coerceAtLeast(dp(40))
                            lp.x = (startLpX + dx.toInt()).coerceIn(0, maxX)
                            lp.y = (startLpY + dy.toInt()).coerceIn(dp(8), maxY)
                            gazeOffsetX = (dx / 35f).coerceIn(-dpF(2.4f), dpF(2.4f))
                            gazeOffsetY = (dy / 35f).coerceIn(-dpF(2.0f), dpF(2.0f))
                            runCatching { windowManager?.updateViewLayout(this, lp) }
                            invalidate()
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    if (!isDragging && !longPressTriggered) {
                        handleTap(event)
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    return true
                }
            }
            return super.onTouchEvent(event)
        }

        fun animateToState(state: IslandState) {
            val (targetW, targetH, targetR) = when (state) {
                IslandState.IDLE -> Triple(dpF(62f), dpF(46f), dpF(23f))
                IslandState.LISTENING -> Triple(dpF(108f), dpF(46f), dpF(23f))
                IslandState.THINKING -> Triple(dpF(98f), dpF(46f), dpF(23f))
                IslandState.SPEAKING -> Triple(dpF(112f), dpF(46f), dpF(23f))
                IslandState.MENU -> Triple(dpF(240f), dpF(44f), dpF(22f))
            }
            sizeAnimator?.cancel()
            val startW = animWidth
            val startH = animHeight
            val startR = animRadius
            sizeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 280L
                interpolator = OvershootInterpolator(1.05f)
                addUpdateListener { va ->
                    val f = va.animatedFraction
                    animWidth = startW + (targetW - startW) * f
                    animHeight = startH + (targetH - startH) * f
                    animRadius = startR + (targetR - startR) * f
                    requestLayout()
                    invalidate()
                }
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            // Only draw dark pill container for long-press MENU; keep TunTun standalone in IDLE/LISTENING/THINKING/SPEAKING
            if (currentState == IslandState.MENU) {
                val pad = dpF(1.2f)
                rect.set(pad, pad, width - pad, height - pad)
                canvas.drawRoundRect(rect, animRadius, animRadius, bgPaint)
                borderPaint.color = Color.parseColor("#2A2D36")
                canvas.drawRoundRect(rect, animRadius, animRadius, borderPaint)
            }

            when (currentState) {
                IslandState.IDLE -> {
                    val eyeColor = if (DynamicIslandPrefs.isHandsFreeWakeWord(this@DynamicIslandService)) {
                        Color.parseColor("#5CE09A")
                    } else {
                        Color.parseColor("#FFFFFF")
                    }
                    drawCharacterEyes(canvas, width / 2f, height / 2f, eyeOpenRatio, gazeOffsetX, gazeOffsetY, eyeColor)
                }
                IslandState.LISTENING -> {
                    drawCharacterEyes(canvas, dpF(30f), height / 2f, eyeOpenRatio.coerceAtLeast(0.22f), 0f, -dpF(0.6f), Color.parseColor("#64D2FF"))
                    drawWaveBars(canvas, dpF(60f), height / 2f, 7, currentRms.coerceAtLeast(0.35f))
                }
                IslandState.THINKING -> {
                    drawCharacterEyes(canvas, dpF(30f), height / 2f, eyeOpenRatio, gazeOffsetX, gazeOffsetY, Color.parseColor("#BF5AF2"))
                    drawWaveBars(canvas, dpF(60f), height / 2f, 5, 0.52f)
                }
                IslandState.SPEAKING -> {
                    val bounceY = (sin(wavePhase * 1.4) * dpF(1.4f)).toFloat()
                    drawCharacterEyes(canvas, dpF(30f), height / 2f + bounceY, eyeOpenRatio, 0f, 0f, Color.parseColor("#5CE09A"))
                    drawWaveBars(canvas, dpF(60f), height / 2f, 8, 0.74f)
                }
                IslandState.MENU -> {
                    val w = width.toFloat()
                    titlePaint.textAlign = Paint.Align.CENTER
                    canvas.drawText("Speak", w * 0.17f, height / 2f + dpF(4.5f), titlePaint)
                    canvas.drawText("Open App", w * 0.50f, height / 2f + dpF(4.5f), titlePaint)
                    canvas.drawText("Turn Off", w * 0.83f, height / 2f + dpF(4.5f), titlePaint)
                    titlePaint.textAlign = Paint.Align.LEFT
                }
            }
        }

        private fun drawCharacterEyes(
            canvas: Canvas,
            centerX: Float,
            centerY: Float,
            openRatio: Float,
            lookX: Float,
            lookY: Float,
            color: Int,
        ) {
            val isMenu = currentState == IslandState.MENU
            val headW = if (!isMenu) dpF(44f) else dpF(32f)
            val headH = if (!isMenu) dpF(31f) else dpF(22f)
            val headR = if (!isMenu) dpF(14.5f) else dpF(10.5f)

            // Trailing ghost wave echoes of the TunTun character behind movement
            val trailList = ghostTrail.toList()
            trailList.forEachIndexed { idx, (gx, gy) ->
                val alphaFactor = ((idx + 1).toFloat() / (trailList.size + 1)) * 0.28f
                val waveShift = if (currentState != IslandState.IDLE) sin((wavePhase - idx * 0.7f).toDouble()).toFloat() * dpF(2.2f) else 0f
                eyePaint.color = color
                eyePaint.alpha = (255 * alphaFactor).toInt().coerceIn(12, 85)
                val tx = gx + waveShift
                eyeRect.set(centerX - headW / 2f + tx, centerY - headH / 2f + gy, centerX + headW / 2f + tx, centerY + headH / 2f + gy)
                canvas.drawRoundRect(eyeRect, headR, headR, eyePaint)
            }

            // Soft state aura behind TunTun head
            eyePaint.color = color
            eyePaint.alpha = if (currentState == IslandState.IDLE) 48 else 96
            eyeRect.set(
                centerX - headW / 2f - dpF(1.6f) + lookX * 0.4f,
                centerY - headH / 2f - dpF(1.6f) + lookY * 0.4f,
                centerX + headW / 2f + dpF(1.6f) + lookX * 0.4f,
                centerY + headH / 2f + dpF(1.6f) + lookY * 0.4f,
            )
            canvas.drawRoundRect(eyeRect, headR + dpF(1.5f), headR + dpF(1.5f), eyePaint)

            // Chubby white TunTun squircle head
            eyePaint.color = Color.parseColor("#F5FCF8")
            eyePaint.alpha = 255
            eyeRect.set(
                centerX - headW / 2f + lookX * 0.5f,
                centerY - headH / 2f + lookY * 0.5f,
                centerX + headW / 2f + lookX * 0.5f,
                centerY + headH / 2f + lookY * 0.5f,
            )
            canvas.drawRoundRect(eyeRect, headR, headR, eyePaint)

            // Crisp dark outline so standalone character pops over light screens too
            if (currentState != IslandState.MENU) {
                borderPaint.color = when (currentState) {
                    IslandState.LISTENING -> Color.parseColor("#0A84FF")
                    IslandState.THINKING -> Color.parseColor("#BF5AF2")
                    IslandState.SPEAKING -> Color.parseColor("#30D158")
                    else -> Color.parseColor("#161B22")
                }
                borderPaint.strokeWidth = dpF(1.6f)
                canvas.drawRoundRect(eyeRect, headR, headR, borderPaint)
                borderPaint.strokeWidth = dpF(1.1f)
            }

            // Expressive dark eyes inside TunTun head
            val eyeW = if (!isMenu) dpF(5.8f) else dpF(4.4f)
            val eyeH = (if (!isMenu) dpF(7.8f) else dpF(6.0f)) * openRatio.coerceIn(0.16f, 1.0f)
            val gap = if (!isMenu) dpF(5.6f) else dpF(4.2f)
            val r = eyeW / 2f
            val eyeY = centerY + dpF(0.6f) + lookY
            val eyeX = centerX + lookX

            eyePaint.color = Color.parseColor("#0D1114")
            eyePaint.alpha = 255
            eyeRect.set(eyeX - gap / 2f - eyeW, eyeY - eyeH / 2f, eyeX - gap / 2f, eyeY + eyeH / 2f)
            canvas.drawRoundRect(eyeRect, r, r, eyePaint)

            eyeRect.set(eyeX + gap / 2f, eyeY - eyeH / 2f, eyeX + gap / 2f + eyeW, eyeY + eyeH / 2f)
            canvas.drawRoundRect(eyeRect, r, r, eyePaint)

            // Crisp white specular highlight when eyes are open
            if (openRatio > 0.55f) {
                eyePaint.color = Color.WHITE
                eyePaint.alpha = 230
                val hlR = dpF(0.95f)
                val hlY = eyeY - eyeH * 0.22f
                canvas.drawCircle(eyeX - gap / 2f - eyeW * 0.62f, hlY, hlR, eyePaint)
                canvas.drawCircle(eyeX + gap / 2f + eyeW * 0.38f, hlY, hlR, eyePaint)
                eyePaint.alpha = 255
            }
        }

        private fun drawMiniBars(canvas: Canvas, startX: Float, centerY: Float, count: Int, amp: Float) {
            wavePaint.shader = null
            wavePaint.color = Color.parseColor("#64D2FF")
            val spacing = dpF(5f)
            for (i in 0 until count) {
                val h = dpF(5f + (i % 2) * 4f * amp)
                val x = startX + i * spacing
                canvas.drawLine(x, centerY - h, x, centerY + h, wavePaint)
            }
        }

        private fun drawWaveBars(canvas: Canvas, startX: Float, centerY: Float, count: Int, amp: Float) {
            wavePaint.shader = LinearGradient(
                startX, centerY - dpF(14f), startX + count * dpF(6f), centerY + dpF(14f),
                Color.parseColor("#0A84FF"), Color.parseColor("#BF5AF2"), Shader.TileMode.CLAMP
            )
            val spacing = dpF(6f)
            for (i in 0 until count) {
                val dynamic = abs(sin((wavePhase + i * 0.85f).toDouble())).toFloat()
                val halfH = dpF(4f + 12f * amp * dynamic)
                val x = startX + i * spacing
                canvas.drawLine(x, centerY - halfH, x, centerY + halfH, wavePaint)
            }
        }
    }

    companion object {
        private const val TAG = "DynamicIsland"
        const val ACTION_LISTEN_NOW = "ai.onecore.action.DYNAMIC_ISLAND_LISTEN"
    }
}
