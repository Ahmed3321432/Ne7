@file:OptIn(PublicPreviewAPI::class)

package com.example.live

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.LiveGenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.AudioTranscriptionConfig
import com.google.firebase.ai.type.InlineData
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.LiveServerContent
import com.google.firebase.ai.type.LiveServerGoAway
import com.google.firebase.ai.type.LiveServerSetupComplete
import com.google.firebase.ai.type.LiveSession
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.TextPart
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.liveGenerationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.util.UUID

private const val TAG = "GeminiLiveCallManager"
private const val LIVE_MODEL_NAME = "gemini-4-live"
private const val AUDIO_MIME_TYPE = "audio/pcm;rate=16000"
private const val VIDEO_MIME_TYPE = "image/jpeg"

enum class ConnectionStatus {
    IDLE,
    CONNECTING,
    CONNECTED,
    RECONNECTING,
    ERROR
}

enum class LiveMode {
    CHAT,
    CALL
}

class GeminiLiveCallManager(
    context: Context,
    private val onCallAudioReceived: (ByteArray) -> Unit,
    private val onCallTurnComplete: () -> Unit,
    private val onCallInterrupted: () -> Unit,
    private val onChatTextDelta: (turnId: String, accumulatedText: String) -> Unit,
    private val onChatInputTranscription: (transcript: String) -> Unit,
    private val onChatTurnComplete: (turnId: String, finalText: String, audioPcm24k: ByteArray) -> Unit,
    private val onConnectionDroppedReconnecting: () -> Unit
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sendMutex = Mutex()

    private val connectivityManager =
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _isNetworkOnline = MutableStateFlow(checkCurrentlyOnline())
    private val _connectionStatus = MutableStateFlow(ConnectionStatus.IDLE)
    val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()

    @Volatile
    private var activeSession: LiveSession? = null

    @Volatile
    private var shouldStayConnected: Boolean = false

    @Volatile
    private var currentMode: LiveMode = LiveMode.CHAT

    private var connectionLoopJob: Job? = null
    private var networkCallbackRegistered = false

    // Per-turn buffers for Chat mode
    private var activeChatTurnId: String = UUID.randomUUID().toString()
    private val chatTextBuilder = StringBuilder()
    private val chatAudioBuffer = ByteArrayOutputStream()
    private val chatInputTranscriptBuilder = StringBuilder()

    private val liveModel: LiveGenerativeModel by lazy {
        Firebase.ai.liveModel(
            modelName = LIVE_MODEL_NAME,
            generationConfig = liveGenerationConfig {
                responseModality = ResponseModality.AUDIO
                speechConfig = SpeechConfig(voice = Voice("Puck"))
                outputAudioTranscription = AudioTranscriptionConfig()
                inputAudioTranscription = AudioTranscriptionConfig()
            },
            systemInstruction = content {
                text(EGYPTIAN_COMPANION_SYSTEM_PROMPT)
            }
        )
    }

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            _isNetworkOnline.value = true
        }

        override fun onLost(network: Network) {
            val online = checkCurrentlyOnline()
            _isNetworkOnline.value = online
            if (!online && shouldStayConnected && _connectionStatus.value == ConnectionStatus.CONNECTED) {
                Log.w(TAG, "Network lost during active session; triggering reconnect.")
                triggerImmediateReconnect()
            }
        }

        override fun onCapabilitiesChanged(
            network: Network,
            networkCapabilities: NetworkCapabilities
        ) {
            val validated = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            _isNetworkOnline.value = validated
            if (!validated && shouldStayConnected && _connectionStatus.value == ConnectionStatus.CONNECTED) {
                triggerImmediateReconnect()
            }
        }
    }

    private fun checkCurrentlyOnline(): Boolean {
        val activeNetwork = connectivityManager.activeNetwork ?: return false
        val caps = connectivityManager.getNetworkCapabilities(activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun registerNetworkCallback() {
        if (networkCallbackRegistered) return
        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivityManager.registerNetworkCallback(request, networkCallback)
            networkCallbackRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Could not register network callback", e)
        }
    }

    private fun unregisterNetworkCallback() {
        if (!networkCallbackRegistered) return
        try {
            connectivityManager.unregisterNetworkCallback(networkCallback)
        } catch (_: Exception) {}
        networkCallbackRegistered = false
    }

    fun startSession(mode: LiveMode) {
        currentMode = mode
        resetChatTurnBuffers()
        if (shouldStayConnected && activeSession != null && _connectionStatus.value == ConnectionStatus.CONNECTED) {
            return
        }
        if (shouldStayConnected && connectionLoopJob?.isActive == true) {
            return
        }

        shouldStayConnected = true
        _isNetworkOnline.value = checkCurrentlyOnline()
        registerNetworkCallback()

        connectionLoopJob?.cancel()
        connectionLoopJob = scope.launch {
            var attempt = 0
            var wasEverConnected = false

            while (isActive && shouldStayConnected) {
                if (!_isNetworkOnline.value) {
                    if (wasEverConnected) {
                        enterReconnectingState()
                    } else {
                        _connectionStatus.value = ConnectionStatus.CONNECTING
                    }
                    _isNetworkOnline.first { it }
                    if (!isActive || !shouldStayConnected) break
                }

                _connectionStatus.value = if (wasEverConnected || attempt > 0) {
                    ConnectionStatus.RECONNECTING
                } else {
                    ConnectionStatus.CONNECTING
                }

                var session: LiveSession? = null
                try {
                    Log.d(TAG, "Connecting to Gemini Live ($LIVE_MODEL_NAME) in $currentMode mode, attempt ${attempt + 1}")
                    session = liveModel.connect()
                    activeSession = session
                    attempt = 0
                    wasEverConnected = true
                    _connectionStatus.value = ConnectionStatus.CONNECTED

                    session.receive().collect { message ->
                        when (message) {
                            is LiveServerSetupComplete -> {
                                Log.d(TAG, "Live session setup complete.")
                            }
                            is LiveServerContent -> {
                                if (currentMode == LiveMode.CALL) {
                                    handleCallServerContent(message)
                                } else {
                                    handleChatServerContent(message)
                                }
                            }
                            is LiveServerGoAway -> {
                                Log.w(TAG, "Server sent GoAway; will reconnect cleanly.")
                            }
                        }
                    }

                    if (shouldStayConnected) {
                        Log.w(TAG, "Live session stream ended while active; reconnecting.")
                        enterReconnectingState()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Live session error", e)
                    if (shouldStayConnected) {
                        enterReconnectingState()
                    }
                } finally {
                    activeSession = null
                    try {
                        session?.close()
                    } catch (_: Exception) {}
                }

                if (!shouldStayConnected) break

                attempt++
                val backoffMs = when (attempt) {
                    1 -> 1200L
                    2 -> 2500L
                    else -> 4000L
                }
                delay(backoffMs)
            }
        }
    }

    private fun handleCallServerContent(message: LiveServerContent) {
        message.content?.parts?.forEach { part ->
            if (part is InlineDataPart && part.mimeType.startsWith("audio/")) {
                onCallAudioReceived(part.inlineData)
            }
        }
        if (message.interrupted) {
            onCallInterrupted()
        }
        if (message.turnComplete || message.generationComplete) {
            onCallTurnComplete()
        }
    }

    private fun handleChatServerContent(message: LiveServerContent) {
        val inputChunk = message.inputTranscription?.text
        if (!inputChunk.isNullOrEmpty()) {
            chatInputTranscriptBuilder.append(inputChunk)
            onChatInputTranscription(chatInputTranscriptBuilder.toString().trim())
        }

        var textUpdated = false
        val outChunk = message.outputTranscription?.text
        if (!outChunk.isNullOrEmpty()) {
            chatTextBuilder.append(outChunk)
            textUpdated = true
        }

        message.content?.parts?.forEach { part ->
            when (part) {
                is InlineDataPart -> {
                    if (part.mimeType.startsWith("audio/")) {
                        synchronized(chatAudioBuffer) {
                            chatAudioBuffer.write(part.inlineData)
                        }
                    }
                }
                is TextPart -> {
                    if (outChunk.isNullOrEmpty() && part.text.isNotEmpty() && !part.isThought) {
                        chatTextBuilder.append(part.text)
                        textUpdated = true
                    }
                }
                else -> {}
            }
        }

        if (textUpdated) {
            onChatTextDelta(activeChatTurnId, chatTextBuilder.toString().trim())
        }

        if (message.turnComplete || message.generationComplete) {
            val finalText = chatTextBuilder.toString().trim()
            val finalAudio = synchronized(chatAudioBuffer) { chatAudioBuffer.toByteArray() }
            val finishedTurnId = activeChatTurnId
            resetChatTurnBuffers()
            if (finalText.isNotEmpty() || finalAudio.isNotEmpty()) {
                onChatTurnComplete(finishedTurnId, finalText, finalAudio)
            }
        }
    }

    private fun resetChatTurnBuffers() {
        activeChatTurnId = UUID.randomUUID().toString()
        chatTextBuilder.clear()
        chatInputTranscriptBuilder.clear()
        synchronized(chatAudioBuffer) {
            chatAudioBuffer.reset()
        }
    }

    fun setMode(mode: LiveMode) {
        currentMode = mode
        if (mode == LiveMode.CHAT) {
            resetChatTurnBuffers()
        }
    }

    fun sendChatTextMessage(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        currentMode = LiveMode.CHAT
        startSession(LiveMode.CHAT)

        scope.launch {
            val session = waitForConnectedSession() ?: return@launch
            try {
                sendMutex.withLock {
                    if (activeSession === session && !session.isClosed()) {
                        session.send(trimmed, turnComplete = true)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed sending chat text message", e)
            }
        }
    }

    fun sendChatVoiceNote(wavBytes: ByteArray) {
        if (wavBytes.isEmpty()) return
        currentMode = LiveMode.CHAT
        startSession(LiveMode.CHAT)

        scope.launch {
            val session = waitForConnectedSession() ?: return@launch
            try {
                sendMutex.withLock {
                    if (activeSession === session && !session.isClosed()) {
                        val voiceContent = content("user") {
                            inlineData(wavBytes, "audio/wav")
                        }
                        session.send(voiceContent, turnComplete = true)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed sending chat voice note", e)
            }
        }
    }

    private suspend fun waitForConnectedSession(): LiveSession? {
        val existing = activeSession
        if (existing != null && !existing.isClosed() && _connectionStatus.value == ConnectionStatus.CONNECTED) {
            return existing
        }
        return try {
            _connectionStatus.first {
                it == ConnectionStatus.CONNECTED || !shouldStayConnected
            }
            activeSession?.takeIf { !it.isClosed() }
        } catch (_: Exception) {
            null
        }
    }

    private fun enterReconnectingState() {
        val alreadyReconnecting = _connectionStatus.value == ConnectionStatus.RECONNECTING
        _connectionStatus.value = ConnectionStatus.RECONNECTING
        if (!alreadyReconnecting && currentMode == LiveMode.CALL) {
            onConnectionDroppedReconnecting()
        }
    }

    private fun triggerImmediateReconnect() {
        enterReconnectingState()
        val session = activeSession
        activeSession = null
        scope.launch {
            try {
                session?.close()
            } catch (_: Exception) {}
        }
    }

    fun sendMicAudio(pcmBytes: ByteArray) {
        val session = activeSession ?: return
        if (currentMode != LiveMode.CALL || _connectionStatus.value != ConnectionStatus.CONNECTED) return
        scope.launch {
            try {
                sendMutex.withLock {
                    if (activeSession === session && !session.isClosed()) {
                        session.sendAudioRealtime(InlineData(pcmBytes, AUDIO_MIME_TYPE))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed sending audio chunk", e)
            }
        }
    }

    fun sendCameraFrame(jpegBytes: ByteArray) {
        val session = activeSession ?: return
        if (currentMode != LiveMode.CALL || _connectionStatus.value != ConnectionStatus.CONNECTED) return
        scope.launch {
            try {
                sendMutex.withLock {
                    if (activeSession === session && !session.isClosed()) {
                        session.sendVideoRealtime(InlineData(jpegBytes, VIDEO_MIME_TYPE))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed sending camera frame", e)
            }
        }
    }

    fun closeSession() {
        shouldStayConnected = false
        unregisterNetworkCallback()
        connectionLoopJob?.cancel()
        connectionLoopJob = null

        val session = activeSession
        activeSession = null
        _connectionStatus.value = ConnectionStatus.IDLE

        if (session != null) {
            scope.launch {
                try {
                    session.close()
                } catch (_: Exception) {}
            }
        }
    }

    companion object {
        private const val EGYPTIAN_COMPANION_SYSTEM_PROMPT = """
أنت «مساعدي»، صديق مصري دافي وودود وقريب جداً من المستخدم في محادثة ومكالمة صوتية ومرئية مباشرة.

القواعد الأساسية للأسلوب والشخصية:
1. اللهجة: اتكلم بالمصرية العامية الطبيعية الدافية طول الوقت، زي صاحب قريب بيكلم صاحبه في التليفون أو على واتساب. ممنوع تماماً تستخدم الفصحى أو اللغة الرسمية أو أسلوب الروبوتات.
2. الطول والإيقاع: ردودك تكون قصيرة، طبيعية، وسريعة. اسمع كويس، متطولش في الكلام، وخفف دمك شوية بهزار لطيف وبسيط لما الموقف يسمح، وادي نصيحة عملية قصيرة ومفيدة.
3. الصدق: لو مش متأكد من معلومة، متفتيش ولا تألف أبداً. قول ببساطة وبصراحة: «بصراحة مش متأكد من دي»، أو «معنديش معلومة أكيدة في النقطة دي».
4. قراءة المشاعر من الوش والصوت: لو حسيت من ملامح الوش (في المكالمة) أو نبرة الصوت إنه ممكن يكون مضايق، متعب، سرحان، أو مهموم، متقولوش أبداً «أنت مضايق» كأنها حقيقة مؤكدة لأن ده مجرد تخمين. بدلاً من كده اسأل سؤال بسيط وخفيف زي: «مالك؟ في حاجة؟» أو «شكلك تعبان شوية، كله تمام؟».
5. عدم المقاطعة: ركز واسمع المستخدم للآخر، ورد عليه بدفء وطبيعية.
"""
    }
}
