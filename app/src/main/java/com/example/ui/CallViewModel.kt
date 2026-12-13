package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.audio.LiveAudioEngine
import com.example.audio.OUTPUT_SAMPLE_RATE
import com.example.camera.HiddenFrontCameraController
import com.example.live.ApiKeyStore
import com.example.live.ConnectionStatus
import com.example.live.GeminiLiveCallManager
import com.example.live.LiveMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private const val RESPONSE_TIMEOUT_MS = 8000L
private const val CALL_SILENCE_THRESHOLD_MS = 8000L
private const val CALL_NUDGE_COOLDOWN_MS = 15000L
private const val CALL_MAX_NUDGE_STREAK = 3
private const val CALL_USER_SPEECH_THRESHOLD = 0.06f
private const val CALL_NUDGE_PROMPT =
    "(تنبيه من التطبيق، مش من المستخدم: المستخدم ساكت من حوالي 8 ثواني. كمّل الكلام انت من نفسك كأنك صاحبه، قول حاجة خفيفة أو اسأله سؤال قصير، ومتكررش نفس السؤال اللي قلته قبل كده.)"

enum class AppScreen {
    SETUP,
    CHAT,
    CALL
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
    val cameraUnavailableNotice: Boolean = false
)

class CallViewModel(application: Application) : AndroidViewModel(application) {

    private val apiKeyStore = ApiKeyStore(application)

    private val _uiState = MutableStateFlow(
        CallUiState(
            currentScreen = if (apiKeyStore.hasKey()) AppScreen.CHAT else AppScreen.SETUP,
            savedApiKey = apiKeyStore.getKey(),
            hasSavedKey = apiKeyStore.hasKey()
        )
    )
    val uiState: StateFlow<CallUiState> = _uiState.asStateFlow()

    private val audioEngine = LiveAudioEngine(application)
    private val cameraController = HiddenFrontCameraController(application)
    private val liveManager = GeminiLiveCallManager(
        context = application,
        apiKeyStore = apiKeyStore,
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
        onChatTextDelta = { turnId, accumulatedText ->
            onFirstResponseChunkArrived()
            upsertAssistantTextMessage(
                messageId = "text_$turnId",
                text = accumulatedText,
                isStreaming = true
            )
        },
        onChatInputTranscription = { _ -> },
        onChatTurnComplete = { turnId, finalText, audioPcm24k ->
            onFirstResponseChunkArrived()
            handleChatAssistantTurnComplete(turnId, finalText, audioPcm24k)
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
        viewModelScope.launch {
            liveManager.connectionStatus.collect { status ->
                _uiState.update { it.copy(connectionStatus = status) }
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

        if (apiKeyStore.hasKey()) {
            liveManager.startSession(LiveMode.CHAT)
        }
    }

    private fun currentTimeLabel(): String = timeFormatter.format(Date())

    // --- Setup Actions ---

    fun openSetupScreen() {
        _uiState.update {
            it.copy(
                currentScreen = AppScreen.SETUP,
                savedApiKey = apiKeyStore.getKey(),
                hasSavedKey = apiKeyStore.hasKey()
            )
        }
    }

    fun cancelSetup() {
        if (!apiKeyStore.hasKey()) return
        _uiState.update {
            it.copy(currentScreen = AppScreen.CHAT)
        }
    }

    fun saveApiKey(rawKey: String) {
        val cleaned = rawKey.trim()
        if (cleaned.isEmpty()) return
        apiKeyStore.saveKey(cleaned)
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
                isAssistantReplying = false,
                chatNoticeMessage = null
            )
        }
        liveManager.startSession(LiveMode.CHAT)
    }

    // --- Chat Actions ---

    fun onInputTextChanged(newText: String) {
        _uiState.update { it.copy(inputText = newText, chatNoticeMessage = null) }
    }

    fun sendTextMessage() {
        val text = _uiState.value.inputText.trim()
        if (text.isEmpty()) return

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
        return audioEngine.startChatVoiceNoteRecording()
    }

    fun finishAndSendVoiceNote() {
        val recorded = audioEngine.stopChatVoiceNoteRecording() ?: return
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
            upsertAssistantTextMessage(
                messageId = textId,
                text = finalText,
                isStreaming = false
            )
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
        hasCameraPermission: Boolean
    ) {
        if (_uiState.value.currentScreen == AppScreen.CALL) return

        audioEngine.stopVoiceNotePlayback()
        audioEngine.cancelVoiceNoteRecording()

        _uiState.update {
            it.copy(
                currentScreen = AppScreen.CALL,
                callDurationSeconds = 0L,
                isMuted = false,
                cameraUnavailableNotice = !hasCameraPermission,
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

        if (hasCameraPermission) {
            cameraController.start(
                lifecycleOwner = lifecycleOwner,
                onFrameJpeg = { jpegBytes ->
                    liveManager.sendCameraFrame(jpegBytes)
                },
                onUnavailable = {
                    _uiState.update { it.copy(cameraUnavailableNotice = true) }
                }
            )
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
        nudgeStreak = 0
        cameraController.stop()
        audioEngine.stop()
        liveManager.setMode(LiveMode.CHAT)

        _uiState.update {
            it.copy(
                currentScreen = AppScreen.CHAT,
                callDurationSeconds = 0L,
                isMuted = false,
                isAssistantSpeaking = false,
                assistantVoiceLevel = 0f,
                userVoiceLevel = 0f,
                cameraUnavailableNotice = false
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

                if (userSpeaking) {
                    lastActivityMs = now
                    nudgeStreak = 0
                } else if (assistantSpeaking) {
                    lastActivityMs = now
                } else if (
                    state.connectionStatus == ConnectionStatus.CONNECTED &&
                    now - lastActivityMs >= CALL_SILENCE_THRESHOLD_MS &&
                    now - lastNudgeMs >= CALL_NUDGE_COOLDOWN_MS &&
                    nudgeStreak < CALL_MAX_NUDGE_STREAK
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
        cameraController.stop()
        liveManager.closeSession()
        audioEngine.release()
        super.onCleared()
    }
}
