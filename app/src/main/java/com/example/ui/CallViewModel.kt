package com.example.ui

import android.app.Application
import android.os.Build
import android.provider.Settings
import androidx.camera.view.PreviewView
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.audio.LiveAudioEngine
import com.example.audio.OUTPUT_SAMPLE_RATE
import com.example.calls.CallScheduler
import com.example.calls.IncomingCallNotificationHelper
import com.example.calls.ScheduledCall
import com.example.camera.HiddenFrontCameraController
import com.example.listening.AlwaysListeningCoordinator
import com.example.listening.AlwaysListeningService
import com.example.live.ApiKeyStore
import com.example.live.AppSettingsStore
import com.example.live.ConnectionStatus
import com.example.live.DEFAULT_ASSISTANT_NAME
import com.example.live.GeminiLiveCallManager
import com.example.live.LiveMode
import com.example.live.MemoryExtractor
import com.example.live.MemoryFact
import com.example.live.MemoryStore
import com.example.live.PersonaOption
import com.example.notifications.NotificationMemoryBuffer
import com.example.overlay.FloatingBubbleService
import com.example.screen.ScreenCaptureBridge
import com.example.screen.ScreenCaptureService
import com.example.screen.ScreenReaderService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

private const val RESPONSE_TIMEOUT_MS = 8000L
private const val CALL_SILENCE_THRESHOLD_MS = 8000L
private const val CALL_DRIVING_SILENCE_THRESHOLD_MS = 6000L
private const val CALL_NUDGE_COOLDOWN_MS = 15000L
private const val CALL_MAX_NUDGE_STREAK = 3
private const val CALL_USER_SPEECH_THRESHOLD = 0.06f
private const val MAX_TRANSCRIPT_LINES = 60
private const val CHAT_MEMORY_EXCHANGE_INTERVAL = 10
private const val DAILY_SUMMARY_REASON = "ملخص اليوم"
private const val CALL_NUDGE_PROMPT =
    "(تنبيه من التطبيق، مش من المستخدم: المستخدم ساكت من حوالي 8 ثواني. كمّل الكلام انت من نفسك كأنك صاحبه، قول حاجة خفيفة أو اسأله سؤال قصير، ومتكررش نفس السؤال اللي قلته قبل كده.)"

enum class AppScreen {
    SETUP,
    CHAT,
    CALL,
    MEMORY
}

data class CallUiState(
    val currentScreen: AppScreen = AppScreen.SETUP,
    val savedApiKey: String = "",
    val hasSavedKey: Boolean = false,
    val messages: List<ChatMessage> = emptyList(),
    val inputText: String = "",
    val isAssistantReplying: Boolean = false,
    val isRecordingVoiceNote: Boolean = false,
    val recordingDurationMs: Long = 0L,
    val playingVoiceNoteId: String? = null,
    val playingProgress: Float = 0f,
    val chatNoticeMessage: String? = null,
    val callDurationSeconds: Long = 0L,
    val connectionStatus: ConnectionStatus = ConnectionStatus.IDLE,
    val isMuted: Boolean = false,
    val isAssistantSpeaking: Boolean = false,
    val assistantVoiceLevel: Float = 0f,
    val userVoiceLevel: Float = 0f,
    val cameraUnavailableNotice: Boolean = false,
    val isCameraEnabled: Boolean = true,
    val isFrontCamera: Boolean = true,
    val isScreenSharing: Boolean = false,
    val memoryFacts: List<MemoryFact> = emptyList(),
    val scheduledCalls: List<ScheduledCall> = emptyList(),
    val dailySummaryHour: Int = 22,
    val dailySummaryMinute: Int = 0,
    val selectedVoiceName: String = "Puck",
    val selectedPersona: PersonaOption = PersonaOption.WARM_FRIEND,
    val isNotificationAccessEnabled: Boolean = false,
    val isScreenReaderEnabled: Boolean = false,
    val isFloatingBubbleEnabled: Boolean = false,
    val isAlwaysListeningEnabled: Boolean = false,
    val alwaysListeningStatus: ConnectionStatus = ConnectionStatus.IDLE,
    val isDrivingMode: Boolean = false,
    val isEnglishMode: Boolean = false,
    val assistantName: String = DEFAULT_ASSISTANT_NAME,
    val userName: String = "",
    val pendingContactsPermissionRequest: Int = 0
)

class CallViewModel(application: Application) : AndroidViewModel(application) {

    private val apiKeyStore = ApiKeyStore(application)
    private val memoryStore = MemoryStore(application)
    private val settingsStore = AppSettingsStore(application)
    private val memoryExtractor = MemoryExtractor()
    private val callScheduler = CallScheduler(application)

    private val _uiState = MutableStateFlow(
        CallUiState(
            currentScreen = if (apiKeyStore.hasKey()) AppScreen.CHAT else AppScreen.SETUP,
            savedApiKey = apiKeyStore.getKey(),
            hasSavedKey = apiKeyStore.hasKey(),
            memoryFacts = memoryStore.list(),
            scheduledCalls = callScheduler.list(),
            dailySummaryHour = settingsStore.getDailySummaryHour(),
            dailySummaryMinute = settingsStore.getDailySummaryMinute(),
            selectedVoiceName = settingsStore.getVoiceName(),
            selectedPersona = settingsStore.getPersona(),
            isNotificationAccessEnabled = NotificationMemoryBuffer.isAccessEnabled(application),
            isScreenReaderEnabled = ScreenReaderService.isEnabled(application),
            isFloatingBubbleEnabled = settingsStore.isFloatingBubbleEnabled(),
            isAlwaysListeningEnabled = settingsStore.isAlwaysListeningEnabled(),
            isDrivingMode = settingsStore.isDrivingModeEnabled(),
            isEnglishMode = settingsStore.isEnglishModeEnabled(),
            assistantName = settingsStore.getAssistantName(),
            userName = settingsStore.getUserName()
        )
    )
    val uiState: StateFlow<CallUiState> = _uiState.asStateFlow()

    private val audioEngine = LiveAudioEngine(application)
    private val cameraController = HiddenFrontCameraController(application)
    private val liveManager = GeminiLiveCallManager(
        context = application,
        apiKeyStore = apiKeyStore,
        memoryStore = memoryStore,
        settingsStore = settingsStore,
        onCallAudioReceived = { pcmBytes ->
            if (_uiState.value.currentScreen == AppScreen.CALL) {
                lastActivityMs = System.currentTimeMillis()
            }
            audioEngine.enqueueAssistantAudio(pcmBytes)
        },
        onCallTurnComplete = {
            audioEngine.onAssistantTurnComplete()
        },
        onCallInterrupted = {
            audioEngine.onAssistantInterrupted()
        },
        onCallTranscriptLine = { line ->
            appendTranscriptLine(line)
        },
        onChatTextDelta = { turnId, accumulatedText ->
            onFirstResponseChunkArrived()
            upsertAssistantTextMessage(
                messageId = "text_$turnId",
                text = accumulatedText,
                isStreaming = true
            )
        },
        onChatInputTranscription = { _ -> },
        onChatVoiceInputTranscript = { transcript ->
            appendTranscriptLine("أنا: $transcript")
        },
        onChatTurnComplete = { turnId, finalText, audioPcm24k ->
            onFirstResponseChunkArrived()
            handleChatAssistantTurnComplete(turnId, finalText, audioPcm24k)
        },
        onScheduledCallsChanged = {
            refreshScheduledCalls()
        },
        onMemoryChanged = {
            _uiState.update { it.copy(memoryFacts = memoryStore.list()) }
        },
        onRequestContactsPermission = {
            _uiState.update {
                it.copy(pendingContactsPermissionRequest = it.pendingContactsPermissionRequest + 1)
            }
        },
        onConnectionDroppedReconnecting = {
            audioEngine.speakLocalReconnectingPrompt()
        },
        onError = { errorText ->
            handleLiveError(errorText)
        }
    )

    private var timerJob: Job? = null
    private var responseTimeoutJob: Job? = null
    private var nudgeWatchdogJob: Job? = null
    private var dailySummaryJob: Job? = null
    private var accessibilityScreenJob: Job? = null

    private val transcriptLines = ArrayDeque<String>()
    private val todayTranscriptLines = ArrayDeque<String>()
    private val dateFormatter = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    private var todayTranscriptDate: String = dateFormatter.format(Date())
    private val transcriptLock = Any()

    @Volatile
    private var chatExchangeCount: Int = 0

    @Volatile
    private var lastActivityMs: Long = 0L

    @Volatile
    private var lastNudgeMs: Long = 0L

    @Volatile
    private var nudgeStreak: Int = 0

    @Volatile
    private var awaitingChatResponse: Boolean = false

    @Volatile
    private var lastLiveError: String? = null

    private val timeFormatter = SimpleDateFormat("hh:mm a", Locale("ar", "EG"))

    init {
        ScreenCaptureBridge.frameListener = { jpegBytes ->
            liveManager.sendCameraFrame(jpegBytes)
        }

        viewModelScope.launch {
            ScreenCaptureBridge.isSharing.collect { sharing ->
                if (accessibilityScreenJob?.isActive != true) {
                    _uiState.update { it.copy(isScreenSharing = sharing) }
                }
            }
        }
        viewModelScope.launch {
            liveManager.connectionStatus.collect { status ->
                _uiState.update { it.copy(connectionStatus = status) }
            }
        }
        viewModelScope.launch {
            AlwaysListeningCoordinator.sessionStatus.collect { status ->
                _uiState.update { it.copy(alwaysListeningStatus = status) }
            }
        }
        viewModelScope.launch {
            audioEngine.isAssistantSpeaking.collect { speaking ->
                if (speaking && _uiState.value.currentScreen == AppScreen.CALL) {
                    lastActivityMs = System.currentTimeMillis()
                }
                _uiState.update { it.copy(isAssistantSpeaking = speaking) }
            }
        }
        viewModelScope.launch {
            audioEngine.assistantVoiceLevel.collect { level ->
                if (level > CALL_USER_SPEECH_THRESHOLD && _uiState.value.currentScreen == AppScreen.CALL) {
                    lastActivityMs = System.currentTimeMillis()
                }
                _uiState.update { it.copy(assistantVoiceLevel = level) }
            }
        }
        viewModelScope.launch {
            audioEngine.userVoiceLevel.collect { level ->
                if (level > CALL_USER_SPEECH_THRESHOLD && _uiState.value.currentScreen == AppScreen.CALL) {
                    lastActivityMs = System.currentTimeMillis()
                    nudgeStreak = 0
                }
                _uiState.update { it.copy(userVoiceLevel = level) }
            }
        }
        viewModelScope.launch {
            audioEngine.isMuted.collect { muted ->
                _uiState.update { it.copy(isMuted = muted) }
            }
        }
        viewModelScope.launch {
            audioEngine.isRecordingVoiceNote.collect { recording ->
                _uiState.update { it.copy(isRecordingVoiceNote = recording) }
            }
        }
        viewModelScope.launch {
            audioEngine.recordingDurationMs.collect { durationMs ->
                _uiState.update { it.copy(recordingDurationMs = durationMs) }
            }
        }
        viewModelScope.launch {
            audioEngine.playingVoiceNoteId.collect { noteId ->
                _uiState.update { it.copy(playingVoiceNoteId = noteId) }
            }
        }
        viewModelScope.launch {
            audioEngine.playingProgress.collect { progress ->
                _uiState.update { it.copy(playingProgress = progress) }
            }
        }

        ensureDailySummaryScheduled()
        if (apiKeyStore.hasKey()) {
            liveManager.startSession(LiveMode.CHAT)
            if (settingsStore.isAlwaysListeningEnabled()) {
                AlwaysListeningService.start(application)
            }
        }
    }

    private fun currentTimeLabel(): String = timeFormatter.format(Date())

    // --- Rolling Transcript & Memory ---

    private fun appendTranscriptLine(line: String) {
        val cleaned = line.trim()
        if (cleaned.isEmpty()) return
        val today = dateFormatter.format(Date())
        synchronized(transcriptLock) {
            transcriptLines.addLast(cleaned)
            while (transcriptLines.size > MAX_TRANSCRIPT_LINES) {
                transcriptLines.removeFirst()
            }

            if (todayTranscriptDate != today) {
                todayTranscriptDate = today
                todayTranscriptLines.clear()
            }
            todayTranscriptLines.addLast(cleaned)
            while (todayTranscriptLines.size > MAX_TRANSCRIPT_LINES) {
                todayTranscriptLines.removeFirst()
            }
        }
    }

    private fun extractAndSaveMemories() {
        val key = apiKeyStore.getKey()
        if (key.isEmpty()) return

        val snapshot = synchronized(transcriptLock) {
            transcriptLines.toList()
        }
        if (snapshot.isEmpty()) return

        viewModelScope.launch {
            val extracted = memoryExtractor.extractFacts(key, snapshot) ?: return@launch
            if (extracted.isNotEmpty()) {
                memoryStore.addAll(extracted)
                _uiState.update { it.copy(memoryFacts = memoryStore.list()) }
            }
            synchronized(transcriptLock) {
                repeat(minOf(snapshot.size, transcriptLines.size)) {
                    transcriptLines.removeFirst()
                }
            }
        }
    }

    fun openMemoryScreen() {
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.MEMORY,
                memoryFacts = memoryStore.list()
            )
        }
    }

    fun closeMemoryScreen() {
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.SETUP,
                scheduledCalls = callScheduler.list()
            )
        }
    }

    fun deleteMemoryFact(index: Int) {
        memoryStore.removeAt(index)
        _uiState.update { it.copy(memoryFacts = memoryStore.list()) }
    }

    fun clearAllMemories() {
        memoryStore.clearAll()
        _uiState.update { it.copy(memoryFacts = emptyList()) }
    }

    // --- Scheduled Calls & Daily Summary ---

    fun ensureDailySummaryScheduled() {
        val existingId = settingsStore.getDailySummaryCallId()
        val pending = callScheduler.list()
        val alreadyScheduled = pending.any { it.id == existingId || it.reason == DAILY_SUMMARY_REASON }
        if (!alreadyScheduled) {
            scheduleDailySummaryAlarm(
                hour = settingsStore.getDailySummaryHour(),
                minute = settingsStore.getDailySummaryMinute(),
                forceNextDayIfPast = true
            )
        } else {
            _uiState.update { it.copy(scheduledCalls = pending) }
        }
    }

    fun updateDailySummaryTime(hour: Int, minute: Int) {
        settingsStore.saveDailySummaryTime(hour, minute)
        _uiState.update {
            it.copy(
                dailySummaryHour = hour.coerceIn(0, 23),
                dailySummaryMinute = minute.coerceIn(0, 59)
            )
        }
        scheduleDailySummaryAlarm(hour = hour, minute = minute, forceNextDayIfPast = true)
    }

    private fun scheduleDailySummaryAlarm(hour: Int, minute: Int, forceNextDayIfPast: Boolean) {
        val oldId = settingsStore.getDailySummaryCallId()
        if (oldId >= 0) {
            callScheduler.cancel(oldId)
        }
        callScheduler.list()
            .filter { it.reason == DAILY_SUMMARY_REASON }
            .forEach { callScheduler.cancel(it.id) }

        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            set(Calendar.MINUTE, minute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (forceNextDayIfPast && timeInMillis <= System.currentTimeMillis() + 5_000L) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        val scheduled = callScheduler.scheduleAt(
            triggerAtMillis = cal.timeInMillis,
            reason = DAILY_SUMMARY_REASON
        )
        settingsStore.saveDailySummaryCallId(scheduled.id)
        refreshScheduledCalls()
    }

    fun refreshScheduledCalls() {
        _uiState.update { it.copy(scheduledCalls = callScheduler.list()) }
    }

    fun cancelScheduledCall(id: Int) {
        callScheduler.cancel(id)
        if (id == settingsStore.getDailySummaryCallId()) {
            settingsStore.saveDailySummaryCallId(-1)
        }
        _uiState.update { it.copy(scheduledCalls = callScheduler.list()) }
    }

    // --- Voice, Persona, Permissions, Floating Bubble ---

    fun selectVoice(voiceName: String) {
        settingsStore.saveVoiceName(voiceName)
        _uiState.update { it.copy(selectedVoiceName = settingsStore.getVoiceName()) }
        if (apiKeyStore.hasKey() && _uiState.value.currentScreen != AppScreen.CALL) {
            liveManager.closeSession()
            liveManager.startSession(LiveMode.CHAT)
        }
    }

    fun selectPersona(persona: PersonaOption) {
        settingsStore.savePersona(persona)
        _uiState.update { it.copy(selectedPersona = persona) }
        if (apiKeyStore.hasKey() && _uiState.value.currentScreen != AppScreen.CALL) {
            liveManager.closeSession()
            liveManager.startSession(LiveMode.CHAT)
        }
    }

    fun toggleEnglishMode() {
        val next = !_uiState.value.isEnglishMode
        settingsStore.setEnglishModeEnabled(next)
        _uiState.update { it.copy(isEnglishMode = next) }
        liveManager.refreshSessionForSettings()
    }

    fun toggleDrivingMode(
        lifecycleOwner: LifecycleOwner,
        hasCameraPermission: Boolean
    ) {
        val next = !_uiState.value.isDrivingMode
        settingsStore.setDrivingModeEnabled(next)
        if (next) {
            stopScreenShare()
            cameraController.stop()
            _uiState.update {
                it.copy(
                    isDrivingMode = true,
                    isScreenSharing = false,
                    cameraUnavailableNotice = false
                )
            }
            if (_uiState.value.currentScreen == AppScreen.CALL) {
                audioEngine.setDrivingSpeakerRouting(true)
            }
        } else {
            _uiState.update {
                it.copy(
                    isDrivingMode = false,
                    cameraUnavailableNotice = !hasCameraPermission && it.isCameraEnabled
                )
            }
            if (_uiState.value.currentScreen == AppScreen.CALL) {
                audioEngine.setDrivingSpeakerRouting(false)
                if (_uiState.value.isCameraEnabled && hasCameraPermission) {
                    cameraController.start(
                        lifecycleOwner = lifecycleOwner,
                        frontCamera = _uiState.value.isFrontCamera,
                        enabled = true,
                        onFrameJpeg = { jpegBytes ->
                            liveManager.sendCameraFrame(jpegBytes)
                        },
                        onUnavailable = {
                            _uiState.update {
                                it.copy(cameraUnavailableNotice = true, isCameraEnabled = false)
                            }
                        }
                    )
                }
            }
        }
    }

    fun startAccessibilityScreenShare() {
        val service = ScreenReaderService.instance ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        ScreenCaptureService.stop(getApplication())
        accessibilityScreenJob?.cancel()
        _uiState.update { it.copy(isScreenSharing = true) }
        accessibilityScreenJob = viewModelScope.launch {
            try {
                while (isActive && _uiState.value.currentScreen == AppScreen.CALL) {
                    val activeService = ScreenReaderService.instance ?: break
                    val jpeg = activeService.takeScreenBitmap()
                    if (jpeg != null && jpeg.isNotEmpty()) {
                        liveManager.sendCameraFrame(jpeg)
                    }
                    delay(1000L)
                }
            } finally {
                _uiState.update { it.copy(isScreenSharing = false) }
            }
        }
    }

    fun stopScreenShare() {
        accessibilityScreenJob?.cancel()
        accessibilityScreenJob = null
        ScreenCaptureService.stop(getApplication())
        _uiState.update { it.copy(isScreenSharing = false) }
    }

    fun setFloatingBubbleEnabled(enabled: Boolean): Boolean {
        val app = getApplication<Application>()
        settingsStore.setFloatingBubbleEnabled(enabled)
        _uiState.update { it.copy(isFloatingBubbleEnabled = enabled) }
        if (!enabled) {
            FloatingBubbleService.stop(app)
            return true
        }
        return if (Settings.canDrawOverlays(app)) {
            FloatingBubbleService.start(app)
            true
        } else {
            false
        }
    }

    fun setAlwaysListeningEnabled(enabled: Boolean, hasMicPermission: Boolean): Boolean {
        val app = getApplication<Application>()
        settingsStore.setAlwaysListeningEnabled(enabled)
        _uiState.update { it.copy(isAlwaysListeningEnabled = enabled) }
        if (!enabled) {
            AlwaysListeningService.stop(app)
            return true
        }
        return if (hasMicPermission) {
            AlwaysListeningService.start(app)
            true
        } else {
            false
        }
    }

    fun refreshSystemStateOnResume() {
        val app = getApplication<Application>()
        val notifAccess = NotificationMemoryBuffer.isAccessEnabled(app)
        val screenReaderEnabled = ScreenReaderService.isEnabled(app)
        val bubblePref = settingsStore.isFloatingBubbleEnabled()
        val alwaysListeningPref = settingsStore.isAlwaysListeningEnabled()
        if (bubblePref && Settings.canDrawOverlays(app)) {
            FloatingBubbleService.start(app)
        }
        if (alwaysListeningPref && apiKeyStore.hasKey()) {
            AlwaysListeningService.start(app)
        }
        _uiState.update {
            it.copy(
                scheduledCalls = callScheduler.list(),
                isNotificationAccessEnabled = notifAccess,
                isScreenReaderEnabled = screenReaderEnabled,
                isFloatingBubbleEnabled = bubblePref,
                isAlwaysListeningEnabled = alwaysListeningPref
            )
        }
    }

    fun openChatFromBubble() {
        if (!apiKeyStore.hasKey()) {
            openSetupScreen()
            return
        }
        if (_uiState.value.currentScreen != AppScreen.CALL) {
            _uiState.update { it.copy(currentScreen = AppScreen.CHAT) }
            liveManager.setMode(LiveMode.CHAT)
            liveManager.startSession(LiveMode.CHAT)
        }
    }

    fun summarizeImportantNotifications() {
        val app = getApplication<Application>()
        if (!NotificationMemoryBuffer.isAccessEnabled(app)) {
            _uiState.update {
                it.copy(chatNoticeMessage = app.getString(R.string.notifications_access_needed))
            }
            return
        }

        val captured = NotificationMemoryBuffer.list()
        if (captured.isEmpty()) {
            val emptyText = app.getString(R.string.notifications_empty)
            appendAssistantLocalBubble(emptyText)
            audioEngine.speakArabicText(emptyText)
            return
        }

        val key = apiKeyStore.getKey()
        if (key.isEmpty()) {
            openSetupScreen()
            return
        }

        _uiState.update { it.copy(isAssistantReplying = true, chatNoticeMessage = null) }
        viewModelScope.launch {
            val summary = memoryExtractor.summarizeImportantNotifications(key, captured)
            _uiState.update { it.copy(isAssistantReplying = false) }
            if (!summary.isNullOrBlank()) {
                appendAssistantLocalBubble(summary)
                audioEngine.speakArabicText(summary)
            } else {
                _uiState.update {
                    it.copy(chatNoticeMessage = app.getString(R.string.error_timeout_no_response))
                }
            }
        }
    }

    private fun appendAssistantLocalBubble(text: String) {
        val msg = ChatMessage.TextMessage(
            id = "notif_${UUID.randomUUID()}",
            isFromUser = false,
            text = text,
            timestampLabel = currentTimeLabel(),
            isStreaming = false
        )
        _uiState.update { it.copy(messages = it.messages + msg) }
    }

    // --- Setup Actions ---

    fun openSetupScreen() {
        val app = getApplication<Application>()
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.SETUP,
                savedApiKey = apiKeyStore.getKey(),
                hasSavedKey = apiKeyStore.hasKey(),
                scheduledCalls = callScheduler.list(),
                isNotificationAccessEnabled = NotificationMemoryBuffer.isAccessEnabled(app),
                isScreenReaderEnabled = ScreenReaderService.isEnabled(app),
                isFloatingBubbleEnabled = settingsStore.isFloatingBubbleEnabled(),
                isAlwaysListeningEnabled = settingsStore.isAlwaysListeningEnabled(),
                assistantName = settingsStore.getAssistantName(),
                userName = settingsStore.getUserName()
            )
        }
    }

    fun cancelSetup() {
        if (!apiKeyStore.hasKey()) return
        _uiState.update {
            it.copy(currentScreen = AppScreen.CHAT)
        }
    }

    fun saveSetup(rawKey: String, rawAssistantName: String, rawUserName: String) {
        val cleaned = rawKey.trim()
        if (cleaned.isEmpty()) return
        val app = getApplication<Application>()

        apiKeyStore.saveKey(cleaned)
        settingsStore.saveAssistantName(rawAssistantName)
        settingsStore.saveUserName(rawUserName)
        val alwaysListening = settingsStore.enableAlwaysListeningOnFirstKeySave()
        IncomingCallNotificationHelper.ensureChannel(app)

        lastLiveError = null
        awaitingChatResponse = false
        responseTimeoutJob?.cancel()
        responseTimeoutJob = null

        liveManager.closeSession()
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.CHAT,
                savedApiKey = cleaned,
                hasSavedKey = true,
                assistantName = settingsStore.getAssistantName(),
                userName = settingsStore.getUserName(),
                isAlwaysListeningEnabled = alwaysListening,
                isAssistantReplying = false,
                chatNoticeMessage = null
            )
        }
        ensureDailySummaryScheduled()
        liveManager.startSession(LiveMode.CHAT)
        if (alwaysListening) {
            AlwaysListeningService.start(app)
        }
    }

    // --- Chat Actions ---

    fun onInputTextChanged(newText: String) {
        _uiState.update { it.copy(inputText = newText, chatNoticeMessage = null) }
    }

    fun sendTextMessage() {
        val text = _uiState.value.inputText.trim()
        if (text.isEmpty()) return

        appendTranscriptLine("أنا: $text")

        val userMsg = ChatMessage.TextMessage(
            id = "user_text_${UUID.randomUUID()}",
            isFromUser = true,
            text = text,
            timestampLabel = currentTimeLabel()
        )
        _uiState.update {
            it.copy(
                messages = it.messages + userMsg,
                inputText = "",
                isAssistantReplying = true,
                chatNoticeMessage = null
            )
        }
        armResponseTimeout()
        liveManager.sendChatTextMessage(text)
    }

    fun startRecordingVoiceNote(): Boolean {
        _uiState.update { it.copy(chatNoticeMessage = null) }
        AlwaysListeningCoordinator.setForegroundMicBusy(true)
        val started = audioEngine.startChatVoiceNoteRecording()
        if (!started) {
            AlwaysListeningCoordinator.setForegroundMicBusy(false)
        }
        return started
    }

    fun finishAndSendVoiceNote() {
        val recorded = audioEngine.stopChatVoiceNoteRecording()
        AlwaysListeningCoordinator.setForegroundMicBusy(false)
        if (recorded == null) return
        val userVoiceMsg = ChatMessage.VoiceNoteMessage(
            id = "user_voice_${UUID.randomUUID()}",
            isFromUser = true,
            pcmBytes = recorded.pcmBytes,
            sampleRate = recorded.sampleRate,
            durationMs = recorded.durationMs,
            waveform = recorded.waveform,
            timestampLabel = currentTimeLabel()
        )
        _uiState.update {
            it.copy(
                messages = it.messages + userVoiceMsg,
                isAssistantReplying = true
            )
        }
        armResponseTimeout()
        liveManager.sendChatVoiceNote(recorded.wavBytes)
    }

    fun cancelRecordingVoiceNote() {
        audioEngine.cancelVoiceNoteRecording()
        AlwaysListeningCoordinator.setForegroundMicBusy(false)
    }

    fun toggleVoiceNotePlayback(message: ChatMessage.VoiceNoteMessage) {
        audioEngine.toggleVoiceNotePlayback(
            noteId = message.id,
            pcmBytes = message.pcmBytes,
            sampleRate = message.sampleRate
        )
    }

    fun onMicPermissionDenied(message: String) {
        _uiState.update { it.copy(chatNoticeMessage = message) }
    }

    fun clearChatNotice() {
        _uiState.update { it.copy(chatNoticeMessage = null) }
    }

    private fun armResponseTimeout() {
        lastLiveError = null
        awaitingChatResponse = true
        responseTimeoutJob?.cancel()
        responseTimeoutJob = viewModelScope.launch {
            delay(RESPONSE_TIMEOUT_MS)
            if (awaitingChatResponse) {
                awaitingChatResponse = false
                val errorText = lastLiveError
                    ?: getApplication<Application>().getString(R.string.error_timeout_no_response)
                appendAssistantErrorBubble(errorText)
            }
        }
    }

    private fun onFirstResponseChunkArrived() {
        awaitingChatResponse = false
        lastLiveError = null
        responseTimeoutJob?.cancel()
        responseTimeoutJob = null
        _uiState.update { state ->
            if (state.connectionStatus == ConnectionStatus.RECONNECTING) {
                state.copy(connectionStatus = ConnectionStatus.CONNECTED)
            } else {
                state
            }
        }
    }

    private fun handleLiveError(errorText: String) {
        lastLiveError = errorText
        if (_uiState.value.currentScreen == AppScreen.CALL) {
            _uiState.update { it.copy(chatNoticeMessage = errorText) }
            return
        }
        if (awaitingChatResponse) {
            awaitingChatResponse = false
            responseTimeoutJob?.cancel()
            responseTimeoutJob = null
            appendAssistantErrorBubble(errorText)
        } else {
            _uiState.update { it.copy(isAssistantReplying = false, chatNoticeMessage = errorText) }
        }
    }

    private fun appendAssistantErrorBubble(errorText: String) {
        val errorMsg = ChatMessage.TextMessage(
            id = "err_${UUID.randomUUID()}",
            isFromUser = false,
            text = errorText,
            timestampLabel = currentTimeLabel(),
            isStreaming = false,
            showKeyButton = true
        )
        _uiState.update {
            it.copy(
                messages = it.messages + errorMsg,
                isAssistantReplying = false
            )
        }
    }

    private fun upsertAssistantTextMessage(
        messageId: String,
        text: String,
        isStreaming: Boolean
    ) {
        if (text.isBlank()) return
        _uiState.update { state ->
            val existingIndex = state.messages.indexOfFirst { it.id == messageId }
            val updatedList = if (existingIndex >= 0) {
                state.messages.toMutableList().apply {
                    val prev = this[existingIndex] as? ChatMessage.TextMessage
                    this[existingIndex] = ChatMessage.TextMessage(
                        id = messageId,
                        isFromUser = false,
                        text = text,
                        timestampLabel = prev?.timestampLabel ?: currentTimeLabel(),
                        isStreaming = isStreaming
                    )
                }
            } else {
                state.messages + ChatMessage.TextMessage(
                    id = messageId,
                    isFromUser = false,
                    text = text,
                    timestampLabel = currentTimeLabel(),
                    isStreaming = isStreaming
                )
            }
            state.copy(messages = updatedList)
        }
    }

    private fun handleChatAssistantTurnComplete(
        turnId: String,
        finalText: String,
        audioPcm24k: ByteArray
    ) {
        val textId = "text_$turnId"
        if (finalText.isNotBlank()) {
            appendTranscriptLine("مساعدي: $finalText")
            upsertAssistantTextMessage(
                messageId = textId,
                text = finalText,
                isStreaming = false
            )
        }

        if (finalText.isNotBlank() || audioPcm24k.isNotEmpty()) {
            chatExchangeCount += 1
            if (chatExchangeCount % CHAT_MEMORY_EXCHANGE_INTERVAL == 0) {
                extractAndSaveMemories()
            }
        }

        if (audioPcm24k.isNotEmpty()) {
            val voiceId = "voice_$turnId"
            val durationMs = LiveAudioEngine.computeDurationMs(audioPcm24k, OUTPUT_SAMPLE_RATE)
            val waveform = LiveAudioEngine.extractWaveform(audioPcm24k)
            val voiceMsg = ChatMessage.VoiceNoteMessage(
                id = voiceId,
                isFromUser = false,
                pcmBytes = audioPcm24k,
                sampleRate = OUTPUT_SAMPLE_RATE,
                durationMs = durationMs,
                waveform = waveform,
                timestampLabel = currentTimeLabel()
            )
            _uiState.update {
                it.copy(
                    messages = it.messages + voiceMsg,
                    isAssistantReplying = false
                )
            }
            audioEngine.playVoiceNote(
                noteId = voiceId,
                pcmBytes = audioPcm24k,
                sampleRate = OUTPUT_SAMPLE_RATE
            )
        } else {
            _uiState.update { it.copy(isAssistantReplying = false) }
        }
    }

    // --- Call Actions ---

    fun startCall(
        lifecycleOwner: LifecycleOwner,
        hasCameraPermission: Boolean,
        initialCallReason: String = ""
    ) {
        if (_uiState.value.currentScreen == AppScreen.CALL) return

        AlwaysListeningCoordinator.setForegroundMicBusy(true)
        audioEngine.stopVoiceNotePlayback()
        audioEngine.cancelVoiceNoteRecording()

        val driving = _uiState.value.isDrivingMode
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.CALL,
                callDurationSeconds = 0L,
                isMuted = false,
                isCameraEnabled = hasCameraPermission,
                isFrontCamera = true,
                cameraUnavailableNotice = !hasCameraPermission && !driving,
                chatNoticeMessage = null
            )
        }

        val now = System.currentTimeMillis()
        lastActivityMs = now
        lastNudgeMs = 0L
        nudgeStreak = 0

        startCallTimer()
        startCallNudgeWatchdog()
        liveManager.setMode(LiveMode.CALL)
        liveManager.startSession(LiveMode.CALL)
        audioEngine.start { micChunk ->
            liveManager.sendMicAudio(micChunk)
        }
        if (driving) {
            audioEngine.setDrivingSpeakerRouting(true)
        }

        if (hasCameraPermission && !driving) {
            cameraController.start(
                lifecycleOwner = lifecycleOwner,
                frontCamera = true,
                enabled = true,
                onFrameJpeg = { jpegBytes ->
                    liveManager.sendCameraFrame(jpegBytes)
                },
                onUnavailable = {
                    _uiState.update { it.copy(cameraUnavailableNotice = true, isCameraEnabled = false) }
                }
            )
        }

        if (initialCallReason.trim() == DAILY_SUMMARY_REASON) {
            prepareAndInjectDailySummary()
        }
    }

    private fun prepareAndInjectDailySummary() {
        ensureDailySummaryScheduled()
        dailySummaryJob?.cancel()
        dailySummaryJob = viewModelScope.launch {
            val today = dateFormatter.format(Date())
            val todayFacts = memoryStore.list().filter { it.date == today }
            val todayTranscript = synchronized(transcriptLock) {
                if (todayTranscriptDate == today) todayTranscriptLines.toList() else emptyList()
            }
            val pendingCalls = callScheduler.list()
            val key = apiKeyStore.getKey()

            val generatedSummary = if (key.isNotEmpty()) {
                memoryExtractor.generateDailySummary(
                    apiKey = key,
                    todayFacts = todayFacts,
                    todayTranscript = todayTranscript,
                    pendingCalls = pendingCalls
                )
            } else {
                null
            }

            val connected = withTimeoutOrNull(10_000L) {
                liveManager.connectionStatus.first {
                    it == ConnectionStatus.CONNECTED || it == ConnectionStatus.ERROR
                }
            }
            if (connected == ConnectionStatus.CONNECTED && _uiState.value.currentScreen == AppScreen.CALL) {
                val hiddenInstruction = if (!generatedSummary.isNullOrBlank()) {
                    "(تعليمات مخفية من التطبيق في بداية المكالمة، متذكرهاش للمستخدم: قول للمستخدم فوراً في أول كلامك ملخص اليوم ده بالعامية المصرية:\n$generatedSummary)"
                } else {
                    "(تعليمات مخفية من التطبيق في بداية المكالمة، متذكرهاش للمستخدم: رحّب بالمستخدم وقوله ملخص يومه بسرعة واسأله يومه كان عامل إزاي.)"
                }
                liveManager.sendCallNudge(hiddenInstruction)
                lastActivityMs = System.currentTimeMillis()
            }
        }
    }

    fun bindCameraPreview(previewView: PreviewView?) {
        cameraController.attachPreviewView(previewView)
    }

    fun switchCamera() {
        val nextFront = !_uiState.value.isFrontCamera
        _uiState.update { it.copy(isFrontCamera = nextFront) }
        cameraController.setFrontCamera(nextFront)
    }

    fun toggleCameraEnabled(
        lifecycleOwner: LifecycleOwner,
        hasCameraPermission: Boolean
    ) {
        if (!hasCameraPermission) {
            _uiState.update { it.copy(cameraUnavailableNotice = true, isCameraEnabled = false) }
            return
        }
        val nextEnabled = !_uiState.value.isCameraEnabled
        _uiState.update {
            it.copy(
                isCameraEnabled = nextEnabled,
                cameraUnavailableNotice = false
            )
        }
        if (nextEnabled) {
            cameraController.start(
                lifecycleOwner = lifecycleOwner,
                frontCamera = _uiState.value.isFrontCamera,
                enabled = true,
                onFrameJpeg = { jpegBytes ->
                    liveManager.sendCameraFrame(jpegBytes)
                },
                onUnavailable = {
                    _uiState.update { it.copy(cameraUnavailableNotice = true, isCameraEnabled = false) }
                }
            )
        } else {
            cameraController.setEnabled(false)
        }
    }

    fun toggleMute() {
        audioEngine.setMuted(!_uiState.value.isMuted)
    }

    fun hangUp() {
        timerJob?.cancel()
        timerJob = null
        nudgeWatchdogJob?.cancel()
        nudgeWatchdogJob = null
        dailySummaryJob?.cancel()
        dailySummaryJob = null
        nudgeStreak = 0
        cameraController.stop()
        stopScreenShare()
        audioEngine.stop()
        AlwaysListeningCoordinator.setForegroundMicBusy(false)
        liveManager.flushCallTranscriptBuffers()
        liveManager.setMode(LiveMode.CHAT)
        extractAndSaveMemories()

        val nextScreen = if (apiKeyStore.hasKey()) AppScreen.CHAT else AppScreen.SETUP
        _uiState.update {
            it.copy(
                currentScreen = nextScreen,
                callDurationSeconds = 0L,
                isMuted = false,
                isAssistantSpeaking = false,
                assistantVoiceLevel = 0f,
                userVoiceLevel = 0f,
                cameraUnavailableNotice = false,
                isCameraEnabled = true,
                isFrontCamera = true,
                isScreenSharing = false
            )
        }
    }

    private fun startCallTimer() {
        timerJob?.cancel()
        timerJob = viewModelScope.launch {
            while (isActive) {
                delay(1000L)
                _uiState.update { it.copy(callDurationSeconds = it.callDurationSeconds + 1L) }
            }
        }
    }

    private fun startCallNudgeWatchdog() {
        nudgeWatchdogJob?.cancel()
        nudgeWatchdogJob = viewModelScope.launch {
            while (isActive) {
                delay(1000L)
                val state = _uiState.value
                if (state.currentScreen != AppScreen.CALL) continue

                val now = System.currentTimeMillis()
                val userSpeaking = state.userVoiceLevel > CALL_USER_SPEECH_THRESHOLD
                val assistantSpeaking = state.isAssistantSpeaking

                val silenceThresholdMs = if (state.isDrivingMode) {
                    CALL_DRIVING_SILENCE_THRESHOLD_MS
                } else {
                    CALL_SILENCE_THRESHOLD_MS
                }
                val underStreakLimit = state.isDrivingMode || nudgeStreak < CALL_MAX_NUDGE_STREAK

                if (userSpeaking) {
                    lastActivityMs = now
                    nudgeStreak = 0
                } else if (assistantSpeaking) {
                    lastActivityMs = now
                } else if (
                    state.connectionStatus == ConnectionStatus.CONNECTED &&
                    now - lastActivityMs >= silenceThresholdMs &&
                    now - lastNudgeMs >= CALL_NUDGE_COOLDOWN_MS &&
                    underStreakLimit
                ) {
                    liveManager.sendCallNudge(CALL_NUDGE_PROMPT)
                    lastNudgeMs = now
                    nudgeStreak += 1
                    lastActivityMs = now
                }
            }
        }
    }

    override fun onCleared() {
        timerJob?.cancel()
        responseTimeoutJob?.cancel()
        nudgeWatchdogJob?.cancel()
        dailySummaryJob?.cancel()
        accessibilityScreenJob?.cancel()
        AlwaysListeningCoordinator.setForegroundMicBusy(false)
        ScreenCaptureBridge.frameListener = null
        ScreenCaptureService.stop(getApplication())
        cameraController.stop()
        liveManager.closeSession()
        audioEngine.release()
        super.onCleared()
    }
}
