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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val TAG = "AlwaysListeningService"
private const val CHANNEL_ID = "musaedi_always_listening"
private const val NOTIFICATION_ID = 4403
private const val CONVERSATION_WINDOW_MS = 30_000L
private const val UTTERANCE_GAP_RESET_MS = 2_500L

object AlwaysListeningCoordinator {
    @Volatile
    var isForegroundMicBusy: Boolean = false
        private set

    @Volatile
    var onMicBusyChanged: ((Boolean) -> Unit)? = null

    private val _sessionStatus = MutableStateFlow(ConnectionStatus.IDLE)
    val sessionStatus: StateFlow<ConnectionStatus> = _sessionStatus.asStateFlow()

    fun setForegroundMicBusy(busy: Boolean) {
        if (isForegroundMicBusy != busy) {
            isForegroundMicBusy = busy
            onMicBusyChanged?.invoke(busy)
        }
    }

    fun updateSessionStatus(status: ConnectionStatus) {
        _sessionStatus.value = status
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

    @Volatile
    var silentMode: Boolean = false
        private set

    @Volatile
    var lastInputTranscription: String = ""
        private set

    @Volatile
    private var conversationWindowUntilMs: Long = 0L

    @Volatile
    private var isCurrentTurnReplyAllowed = false

    @Volatile
    private var isMicCaptureRunning = false

    @Volatile
    private var isServiceDestroyed = false

    @Volatile
    private var lastInputChunkAtMs = 0L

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
                    liveInputTranscriptBuffer.clear()
                }
                audioEngine.onAssistantInterrupted()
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

        scope.launch {
            liveManager.connectionStatus.collect { status ->
                AlwaysListeningCoordinator.updateSessionStatus(status)
            }
        }

        AlwaysListeningCoordinator.onMicBusyChanged = { busy ->
            mainHandler.post {
                if (isServiceDestroyed) return@post
                if (busy) {
                    pauseMicForForeground()
                } else {
                    ensureMicCaptureStarted()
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

        // Open the Live session once and keep it open for the life of the service
        liveManager.setMode(LiveMode.CALL)
        liveManager.startSession(LiveMode.CALL)

        // Start AudioRecord once and keep it open without recreating per turn or on reconnects
        ensureMicCaptureStarted()
        return START_STICKY
    }

    private fun ensureMicCaptureStarted() {
        if (isServiceDestroyed ||
            isMicCaptureRunning ||
            AlwaysListeningCoordinator.isForegroundMicBusy ||
            !settingsStore.isAlwaysListeningEnabled() ||
            !apiKeyStore.hasKey()
        ) {
            return
        }
        val micGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!micGranted) return

        isMicCaptureRunning = true
        audioEngine.start { micChunk ->
            if (!AlwaysListeningCoordinator.isForegroundMicBusy) {
                liveManager.sendMicAudio(micChunk)
            }
        }
    }

    private fun pauseMicForForeground() {
        synchronized(audioGateLock) {
            isCurrentTurnReplyAllowed = false
            pendingAudioChunks.clear()
            liveInputTranscriptBuffer.clear()
        }
        if (isMicCaptureRunning) {
            isMicCaptureRunning = false
            audioEngine.stop()
        }
    }

    private fun isConversationWindowActive(now: Long = System.currentTimeMillis()): Boolean {
        return !silentMode && now < conversationWindowUntilMs
    }

    private fun handleIncomingLiveAudio(pcmBytes: ByteArray) {
        if (silentMode || AlwaysListeningCoordinator.isForegroundMicBusy) {
            return
        }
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
        val now = System.currentTimeMillis()
        val accumulated = synchronized(audioGateLock) {
            if (lastInputChunkAtMs > 0L && now - lastInputChunkAtMs > UTTERANCE_GAP_RESET_MS) {
                liveInputTranscriptBuffer.clear()
            }
            lastInputChunkAtMs = now
            liveInputTranscriptBuffer.append(chunk)
            liveInputTranscriptBuffer.toString().trim()
        }
        if (accumulated.isEmpty()) return

        lastInputTranscription = accumulated

        if (containsSilenceCommand(accumulated)) {
            silentMode = true
            conversationWindowUntilMs = 0L
            synchronized(audioGateLock) {
                isCurrentTurnReplyAllowed = false
                pendingAudioChunks.clear()
            }
            audioEngine.onAssistantInterrupted()
            return
        }

        val assistantName = settingsStore.getAssistantName()
        val wokeNow = isWakeMatch(accumulated, assistantName)
        if (wokeNow) {
            silentMode = false
            conversationWindowUntilMs = now + CONVERSATION_WINDOW_MS
        }

        val allowReply = wokeNow || isConversationWindowActive(now)
        if (allowReply) {
            val toFlush = synchronized(audioGateLock) {
                isCurrentTurnReplyAllowed = true
                val list = pendingAudioChunks.toList()
                pendingAudioChunks.clear()
                list
            }
            toFlush.forEach { buffered ->
                if (!silentMode && !AlwaysListeningCoordinator.isForegroundMicBusy) {
                    audioEngine.enqueueAssistantAudio(buffered)
                }
            }
        }
    }

    private fun handleLiveTurnComplete() {
        val now = System.currentTimeMillis()
        val toFlushIfWindowTurnHadNoTranscript: List<ByteArray>
        val wasAllowed: Boolean
        synchronized(audioGateLock) {
            val emptyTranscriptInActiveWindow = liveInputTranscriptBuffer.isEmpty() &&
                isConversationWindowActive(now) &&
                pendingAudioChunks.isNotEmpty()
            toFlushIfWindowTurnHadNoTranscript = if (emptyTranscriptInActiveWindow) {
                pendingAudioChunks.toList()
            } else {
                emptyList()
            }
            wasAllowed = (!silentMode && (isCurrentTurnReplyAllowed || emptyTranscriptInActiveWindow))
            isCurrentTurnReplyAllowed = false
            pendingAudioChunks.clear()
            liveInputTranscriptBuffer.clear()
        }
        toFlushIfWindowTurnHadNoTranscript.forEach { buffered ->
            if (!silentMode && !AlwaysListeningCoordinator.isForegroundMicBusy) {
                audioEngine.enqueueAssistantAudio(buffered)
            }
        }
        if (wasAllowed) {
            audioEngine.onAssistantTurnComplete()
        }
    }

    private fun containsSilenceCommand(sentence: String): Boolean {
        val norm = normalizeArabic(sentence)
        if (norm.isEmpty()) return false
        return SILENCE_COMMAND_REGEX.containsMatchIn(norm)
    }

    private fun isWakeMatch(sentence: String, assistantName: String): Boolean {
        val normSentence = normalizeArabic(sentence)
        val normName = normalizeArabic(assistantName)
        if (normSentence.isEmpty() || normName.isEmpty()) return false

        val rawWords = normSentence.split(' ').filter { it.isNotEmpty() }
        if (rawWords.isEmpty()) return false

        val wordsAfterLeadingYa = rawWords.dropWhile { it == "يا" || it == "ياا" }
        val firstFiveRaw = rawWords.take(5)
        val firstFiveAfterYa = wordsAfterLeadingYa.take(5)

        val nameWords = normName.split(' ').filter { it.isNotEmpty() }
        if (nameWords.size == 1) {
            val target = nameWords[0]
            val candidatePool = (firstFiveRaw + firstFiveAfterYa).distinct()
            if (candidatePool.any { wordMatchesExactIgnoringYa(it, target) }) {
                return true
            }
            if (target.length >= 3 && rawWords.any { wordMatchesEditDistanceOne(it, target) }) {
                return true
            }
            return false
        }

        val phraseRaw = firstFiveRaw.joinToString(" ")
        val phraseAfterYa = firstFiveAfterYa.joinToString(" ")
        if (containsWholePhrase(phraseRaw, normName) || containsWholePhrase(phraseAfterYa, normName)) {
            return true
        }
        if (normName.length >= 3 && rawWords.any { levenshteinDistance(it, normName) <= 1 }) {
            return true
        }
        return false
    }

    private fun wordMatchesExactIgnoringYa(word: String, target: String): Boolean {
        if (word == target) return true
        if (word.startsWith("ياا") && word.drop(3) == target) return true
        if (word.startsWith("يا") && word.drop(2) == target) return true
        return false
    }

    private fun wordMatchesEditDistanceOne(word: String, target: String): Boolean {
        if (levenshteinDistance(word, target) <= 1) return true
        if (word.startsWith("ياا")) {
            val stripped = word.drop(3)
            if (stripped.isNotEmpty() && levenshteinDistance(stripped, target) <= 1) return true
        }
        if (word.startsWith("يا")) {
            val stripped = word.drop(2)
            if (stripped.isNotEmpty() && levenshteinDistance(stripped, target) <= 1) return true
        }
        return false
    }

    private fun containsWholePhrase(haystack: String, phrase: String): Boolean {
        if (haystack == phrase) return true
        return haystack.startsWith("$phrase ") ||
            haystack.endsWith(" $phrase") ||
            haystack.contains(" $phrase ")
    }

    private fun levenshteinDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = minOf(
                    curr[j - 1] + 1,
                    prev[j] + 1,
                    prev[j - 1] + cost
                )
            }
            System.arraycopy(curr, 0, prev, 0, b.length + 1)
        }
        return prev[b.length]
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
        pauseMicForForeground()
        liveManager.closeSession()
        AlwaysListeningCoordinator.updateSessionStatus(ConnectionStatus.IDLE)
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
        isMicCaptureRunning = false
        AlwaysListeningCoordinator.onMicBusyChanged = null
        AlwaysListeningCoordinator.updateSessionStatus(ConnectionStatus.IDLE)
        liveManager.closeSession()
        audioEngine.release()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.example.ACTION_STOP_ALWAYS_LISTENING"
        private const val MAX_BUFFERED_AUDIO_CHUNKS = 200
        private val ARABIC_DIACRITICS_REGEX = Regex("[\\u064B-\\u065F\\u0670\\u0640]")
        private val PUNCTUATION_REGEX = Regex("[،,:;؛.؟?!\"'()\\[\\]{}<>/\\\\-]")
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
