package com.example.listening

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.audio.LiveAudioEngine
import com.example.live.ApiKeyStore
import com.example.live.AppSettingsStore
import com.example.live.ConnectionStatus
import com.example.live.GeminiLiveCallManager
import com.example.live.LiveMode
import com.example.live.MemoryStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "AlwaysListeningService"
private const val CHANNEL_ID = "musaedi_always_listening"
private const val NOTIFICATION_ID = 4403
private const val CONVERSATION_IDLE_TIMEOUT_MS = 12_000L

object AlwaysListeningCoordinator {
    @Volatile
    var isForegroundMicBusy: Boolean = false
        private set

    @Volatile
    var onMicBusyChanged: ((Boolean) -> Unit)? = null

    fun setForegroundMicBusy(busy: Boolean) {
        if (isForegroundMicBusy != busy) {
            isForegroundMicBusy = busy
            onMicBusyChanged?.invoke(busy)
        }
    }
}

class AlwaysListeningService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var apiKeyStore: ApiKeyStore
    private lateinit var settingsStore: AppSettingsStore
    private lateinit var memoryStore: MemoryStore
    private lateinit var audioEngine: LiveAudioEngine
    private lateinit var liveManager: GeminiLiveCallManager

    private var speechRecognizer: SpeechRecognizer? = null
    private var activeTurnWatchdogJob: Job? = null

    @Volatile
    var silentMode: Boolean = false
        private set

    @Volatile
    var lastInputTranscription: String = ""
        private set

    @Volatile
    private var isInWakeConversation = false

    @Volatile
    private var isCurrentTurnReplyAllowed = false

    @Volatile
    private var waitingForLiveTurnEnd = false

    @Volatile
    private var isServiceDestroyed = false

    @Volatile
    private var lastConversationActivityMs = 0L

    private val liveInputTranscriptBuffer = StringBuilder()
    private val pendingAudioChunks = ArrayDeque<ByteArray>()
    private val audioGateLock = Any()

    override fun onCreate() {
        super.onCreate()
        apiKeyStore = ApiKeyStore(this)
        settingsStore = AppSettingsStore(this)
        memoryStore = MemoryStore(this)
        audioEngine = LiveAudioEngine(this)

        liveManager = GeminiLiveCallManager(
            context = this,
            apiKeyStore = apiKeyStore,
            memoryStore = memoryStore,
            settingsStore = settingsStore,
            onCallAudioReceived = { pcmBytes ->
                handleIncomingLiveAudio(pcmBytes)
            },
            onCallTurnComplete = {
                handleLiveTurnComplete()
            },
            onCallInterrupted = {
                synchronized(audioGateLock) {
                    pendingAudioChunks.clear()
                    isCurrentTurnReplyAllowed = false
                    waitingForLiveTurnEnd = false
                }
                if (isInWakeConversation) {
                    audioEngine.onAssistantInterrupted()
                }
            },
            onCallTranscriptLine = {},
            onChatTextDelta = { _, _ -> },
            onChatInputTranscription = {},
            onChatVoiceInputTranscript = {},
            onChatTurnComplete = { _, _, _ -> },
            onScheduledCallsChanged = {},
            onMemoryChanged = {},
            onConnectionDroppedReconnecting = {},
            onError = { err ->
                Log.w(TAG, "Background live session notice: $err")
            },
            onCallInputTranscription = { chunk ->
                handleLiveInputTranscriptionChunk(chunk)
            },
            isAlwaysListeningSession = true
        )

        AlwaysListeningCoordinator.onMicBusyChanged = { busy ->
            mainHandler.post {
                if (isServiceDestroyed) return@post
                if (busy) {
                    endWakeConversationAndPause()
                } else {
                    scheduleStandbyWatch(400L)
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP ||
            !settingsStore.isAlwaysListeningEnabled() ||
            !apiKeyStore.hasKey()
        ) {
            stopServiceCleanly()
            return START_NOT_STICKY
        }

        val micGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!micGranted) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildSilentNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed starting microphone foreground service", e)
            stopSelf()
            return START_NOT_STICKY
        }

        // Keep Live session connected in the background
        liveManager.setMode(LiveMode.CALL)
        liveManager.startSession(LiveMode.CALL)

        if (!AlwaysListeningCoordinator.isForegroundMicBusy && !isInWakeConversation) {
            scheduleStandbyWatch(250L)
        }
        return START_STICKY
    }

    private fun scheduleStandbyWatch(delayMs: Long) {
        mainHandler.removeCallbacks(startRecognizerRunnable)
        if (!isServiceDestroyed &&
            !isInWakeConversation &&
            !AlwaysListeningCoordinator.isForegroundMicBusy &&
            settingsStore.isAlwaysListeningEnabled() &&
            apiKeyStore.hasKey()
        ) {
            mainHandler.postDelayed(startRecognizerRunnable, delayMs)
        }
    }

    private val startRecognizerRunnable = Runnable {
        startWakeWordRecognizer()
    }

    private fun startWakeWordRecognizer() {
        if (isServiceDestroyed ||
            isInWakeConversation ||
            AlwaysListeningCoordinator.isForegroundMicBusy ||
            !settingsStore.isAlwaysListeningEnabled() ||
            !apiKeyStore.hasKey()
        ) {
            return
        }

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            return
        }

        try {
            destroySpeechRecognizer()
            val recognizer = SpeechRecognizer.createSpeechRecognizer(this)
            speechRecognizer = recognizer
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onEvent(eventType: Int, params: Bundle?) {}

                override fun onPartialResults(partialResults: Bundle?) {
                    // Wait for final result so we have the full sentence before deciding
                }

                override fun onResults(results: Bundle?) {
                    val matches = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        .orEmpty()
                    val best = matches.firstOrNull().orEmpty().trim()
                    handleTranscribedSentence(best)
                }

                override fun onError(error: Int) {
                    if (!isServiceDestroyed &&
                        !isInWakeConversation &&
                        !AlwaysListeningCoordinator.isForegroundMicBusy
                    ) {
                        val backoff = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 800L else 350L
                        scheduleStandbyWatch(backoff)
                    }
                }
            })

            val recognizerIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-EG")
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            recognizer.startListening(recognizerIntent)
        } catch (e: Exception) {
            Log.w(TAG, "SpeechRecognizer restart error", e)
            scheduleStandbyWatch(1000L)
        }
    }

    private fun handleTranscribedSentence(sentence: String) {
        if (sentence.isEmpty() || AlwaysListeningCoordinator.isForegroundMicBusy) {
            scheduleStandbyWatch(250L)
            return
        }

        lastInputTranscription = sentence
        val assistantName = settingsStore.getAssistantName()

        if (containsSilenceCommand(sentence)) {
            silentMode = true
            suppressAndStayListening()
            return
        }

        if (!startsWithWakePhrase(sentence, assistantName)) {
            // Wake phrase absent (or silentMode waiting for assistant name):
            // suppress completely — do not play audio, do not add chat bubble, do not start a turn.
            suppressAndStayListening()
            return
        }

        silentMode = false
        beginWakeConversation(sentence)
    }

    private fun suppressAndStayListening() {
        synchronized(audioGateLock) {
            isCurrentTurnReplyAllowed = false
            waitingForLiveTurnEnd = false
            pendingAudioChunks.clear()
        }
        scheduleStandbyWatch(250L)
    }

    private fun handleIncomingLiveAudio(pcmBytes: ByteArray) {
        if (!isInWakeConversation || silentMode || AlwaysListeningCoordinator.isForegroundMicBusy) {
            return
        }
        lastConversationActivityMs = System.currentTimeMillis()
        synchronized(audioGateLock) {
            if (silentMode) return
            if (isCurrentTurnReplyAllowed) {
                audioEngine.enqueueAssistantAudio(pcmBytes)
            } else {
                if (pendingAudioChunks.size < MAX_BUFFERED_AUDIO_CHUNKS) {
                    pendingAudioChunks.addLast(pcmBytes)
                }
            }
        }
    }

    private fun handleLiveInputTranscriptionChunk(chunk: String) {
        if (chunk.isEmpty()) return
        val accumulated = synchronized(audioGateLock) {
            liveInputTranscriptBuffer.append(chunk)
            liveInputTranscriptBuffer.toString().trim()
        }
        if (accumulated.isEmpty()) return

        lastInputTranscription = accumulated

        if (containsSilenceCommand(accumulated)) {
            silentMode = true
            synchronized(audioGateLock) {
                isCurrentTurnReplyAllowed = false
                waitingForLiveTurnEnd = false
                pendingAudioChunks.clear()
            }
            audioEngine.onAssistantInterrupted()
            mainHandler.post {
                if (!isServiceDestroyed) {
                    endWakeConversationAndResumeStandby()
                }
            }
            return
        }

        val assistantName = settingsStore.getAssistantName()
        if (startsWithWakePhrase(accumulated, assistantName)) {
            silentMode = false
            val toFlush = synchronized(audioGateLock) {
                isCurrentTurnReplyAllowed = true
                val list = pendingAudioChunks.toList()
                pendingAudioChunks.clear()
                list
            }
            toFlush.forEach { buffered ->
                if (isInWakeConversation && !silentMode) {
                    audioEngine.enqueueAssistantAudio(buffered)
                }
            }
        }
    }

    private fun handleLiveTurnComplete() {
        if (!isInWakeConversation) return
        lastConversationActivityMs = System.currentTimeMillis()
        val wasAllowed = synchronized(audioGateLock) {
            val allowed = isCurrentTurnReplyAllowed && !silentMode
            isCurrentTurnReplyAllowed = false
            waitingForLiveTurnEnd = false
            pendingAudioChunks.clear()
            liveInputTranscriptBuffer.clear()
            allowed
        }
        if (wasAllowed) {
            audioEngine.onAssistantTurnComplete()
        }
    }

    private fun beginWakeConversation(initialUtterance: String) {
        if (AlwaysListeningCoordinator.isForegroundMicBusy || silentMode) return
        destroySpeechRecognizer()
        synchronized(audioGateLock) {
            liveInputTranscriptBuffer.clear()
            pendingAudioChunks.clear()
            isCurrentTurnReplyAllowed = true
            waitingForLiveTurnEnd = true
        }
        isInWakeConversation = true
        lastConversationActivityMs = System.currentTimeMillis()

        liveManager.setMode(LiveMode.CALL)
        liveManager.startSession(LiveMode.CALL)

        audioEngine.start { micChunk ->
            if (isInWakeConversation && !AlwaysListeningCoordinator.isForegroundMicBusy) {
                if (audioEngine.userVoiceLevel.value > 0.06f) {
                    lastConversationActivityMs = System.currentTimeMillis()
                }
                liveManager.sendMicAudio(micChunk)
            }
        }

        scope.launch {
            withTimeoutOrNull(8_000L) {
                liveManager.connectionStatus.first {
                    it == ConnectionStatus.CONNECTED || it == ConnectionStatus.ERROR
                }
            }
            if (isInWakeConversation &&
                !silentMode &&
                liveManager.connectionStatus.value == ConnectionStatus.CONNECTED
            ) {
                liveManager.sendCallNudge(initialUtterance)
                lastConversationActivityMs = System.currentTimeMillis()
            }
        }

        activeTurnWatchdogJob?.cancel()
        activeTurnWatchdogJob = scope.launch {
            while (isActive && isInWakeConversation) {
                delay(250L)
                if (audioEngine.isAssistantSpeaking.value || audioEngine.userVoiceLevel.value > 0.06f) {
                    lastConversationActivityMs = System.currentTimeMillis()
                }
                val finishedCurrentReply = !waitingForLiveTurnEnd && !audioEngine.isAssistantSpeaking.value
                val timedOut = System.currentTimeMillis() - lastConversationActivityMs >= CONVERSATION_IDLE_TIMEOUT_MS &&
                    !audioEngine.isAssistantSpeaking.value
                if (finishedCurrentReply || timedOut || silentMode) {
                    mainHandler.post {
                        endWakeConversationAndResumeStandby()
                    }
                    break
                }
            }
        }
    }

    private fun endWakeConversationAndPause() {
        activeTurnWatchdogJob?.cancel()
        activeTurnWatchdogJob = null
        isInWakeConversation = false
        synchronized(audioGateLock) {
            isCurrentTurnReplyAllowed = false
            waitingForLiveTurnEnd = false
            pendingAudioChunks.clear()
            liveInputTranscriptBuffer.clear()
        }
        destroySpeechRecognizer()
        audioEngine.stop()
    }

    private fun endWakeConversationAndResumeStandby() {
        activeTurnWatchdogJob?.cancel()
        activeTurnWatchdogJob = null
        isInWakeConversation = false
        synchronized(audioGateLock) {
            isCurrentTurnReplyAllowed = false
            waitingForLiveTurnEnd = false
            pendingAudioChunks.clear()
            liveInputTranscriptBuffer.clear()
        }
        audioEngine.stop()
        scheduleStandbyWatch(350L)
    }

    private fun destroySpeechRecognizer() {
        mainHandler.removeCallbacks(startRecognizerRunnable)
        try {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (_: Exception) {}
        speechRecognizer = null
    }

    private fun containsSilenceCommand(sentence: String): Boolean {
        val norm = normalizeArabic(sentence)
        if (norm.isEmpty()) return false
        return SILENCE_COMMAND_REGEX.containsMatchIn(norm)
    }

    private fun startsWithWakePhrase(sentence: String, assistantName: String): Boolean {
        val normSentence = normalizeArabic(sentence)
        val normName = normalizeArabic(assistantName)
        if (normName.isEmpty()) return false

        val yaPrefix = "يا $normName"
        return normSentence == yaPrefix ||
            normSentence.startsWith("$yaPrefix ") ||
            normSentence == normName ||
            normSentence.startsWith("$normName ")
    }

    private fun normalizeArabic(input: String): String {
        return input.trim()
            .lowercase()
            .replace(ARABIC_DIACRITICS_REGEX, "")
            .replace(PUNCTUATION_REGEX, " ")
            .replace('أ', 'ا')
            .replace('إ', 'ا')
            .replace('آ', 'ا')
            .replace('ة', 'ه')
            .replace('ى', 'ي')
            .replace(WHITESPACE_REGEX, " ")
            .trim()
    }

    private fun buildSilentNotification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                settingsStore.getAssistantName(),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_face_notification)
            .setContentTitle(settingsStore.getAssistantName())
            .setContentText(getString(R.string.always_listening_notif_text))
            .setSilent(true)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun stopServiceCleanly() {
        endWakeConversationAndPause()
        liveManager.closeSession()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    override fun onDestroy() {
        isServiceDestroyed = true
        AlwaysListeningCoordinator.onMicBusyChanged = null
        activeTurnWatchdogJob?.cancel()
        destroySpeechRecognizer()
        liveManager.closeSession()
        audioEngine.release()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.example.ACTION_STOP_ALWAYS_LISTENING"
        private const val MAX_BUFFERED_AUDIO_CHUNKS = 200
        private val ARABIC_DIACRITICS_REGEX = Regex("[\\u064B-\\u065F\\u0670]")
        private val PUNCTUATION_REGEX = Regex("[،,:;؛.؟?!ـ\"'()\\[\\]]")
        private val WHITESPACE_REGEX = Regex("\\s+")
        private val SILENCE_COMMAND_REGEX =
            Regex("(^|\\s)(خلاص اسكت|اسكت|متكلمش|ماتكلمش|متتكلمش)(\\s|$)")

        fun start(context: Context) {
            val settings = AppSettingsStore(context)
            if (!settings.isAlwaysListeningEnabled() || !ApiKeyStore(context).hasKey()) return
            val micGranted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (!micGranted) return
            val intent = Intent(context, AlwaysListeningService::class.java)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Exception) {}
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AlwaysListeningService::class.java))
        }
    }
}
