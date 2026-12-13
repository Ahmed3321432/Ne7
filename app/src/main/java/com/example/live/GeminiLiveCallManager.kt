package com.example.live

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
    private val apiKeyStore: ApiKeyStore,
    private val memoryStore: MemoryStore,
    private val settingsStore: AppSettingsStore,
    private val onCallAudioReceived: (ByteArray) -> Unit,
    private val onCallTurnComplete: () -> Unit,
    private val onCallInterrupted: () -> Unit,
    private val onCallTranscriptLine: (String) -> Unit,
    private val onChatTextDelta: (turnId: String, accumulatedText: String) -> Unit,
    private val onChatInputTranscription: (transcript: String) -> Unit,
    private val onChatVoiceInputTranscript: (transcript: String) -> Unit,
    private val onChatTurnComplete: (turnId: String, finalText: String, audioPcm24k: ByteArray) -> Unit,
    private val onScheduledCallsChanged: () -> Unit,
    private val onMemoryChanged: () -> Unit,
    private val onRequestContactsPermission: () -> Unit = {},
    private val onConnectionDroppedReconnecting: () -> Unit,
    private val onError: (String) -> Unit,
    private val onCallInputTranscription: (String) -> Unit = {},
    private val isAlwaysListeningSession: Boolean = false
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
    private var activeSocket: GeminiLiveSocket? = null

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

    // Per-turn buffers for Call mode transcript
    private val callInputTranscriptBuilder = StringBuilder()
    private val callOutputTranscriptBuilder = StringBuilder()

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
        if (!apiKeyStore.hasKey()) {
            _connectionStatus.value = ConnectionStatus.ERROR
            onError("المفتاح غلط أو مش شغال")
            return
        }
        if (shouldStayConnected && activeSocket?.isSetupComplete == true &&
            _connectionStatus.value == ConnectionStatus.CONNECTED
        ) {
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
                val key = apiKeyStore.getKey()
                if (key.isEmpty()) {
                    _connectionStatus.value = ConnectionStatus.ERROR
                    shouldStayConnected = false
                    onError("المفتاح غلط أو مش شغال")
                    break
                }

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

                val sessionEnded = CompletableDeferred<Boolean>()
                var fatalStop = false
                var socket: GeminiLiveSocket? = null

                try {
                    Log.d(TAG, "Connecting GeminiLiveSocket (mode=$currentMode), attempt ${attempt + 1}")
                    val allFacts = memoryStore.list()
                    val corrections = allFacts.filter { it.tag == CORRECTION_TAG }.map { it.text }
                    val facts = allFacts.filter { it.tag != CORRECTION_TAG }.takeLast(40).map { it.text }
                    val voiceName = settingsStore.getVoiceName()
                    val promptText = buildPromptForPersona(
                        persona = settingsStore.getPersona(),
                        isEnglishMode = settingsStore.isEnglishModeEnabled(),
                        assistantName = settingsStore.getAssistantName(),
                        userName = settingsStore.getUserName()
                    )
                    socket = GeminiLiveSocket(
                        context = appContext,
                        apiKey = key,
                        systemPrompt = promptText,
                        voiceName = voiceName,
                        corrections = corrections,
                        memoryFacts = facts,
                        onSetupComplete = {
                            Log.d(TAG, "WebSocket setup complete.")
                            attempt = 0
                            wasEverConnected = true
                            _connectionStatus.value = ConnectionStatus.CONNECTED
                        },
                        onServerContent = { event ->
                            if (_connectionStatus.value == ConnectionStatus.RECONNECTING) {
                                _connectionStatus.value = ConnectionStatus.CONNECTED
                            }
                            if (currentMode == LiveMode.CALL) {
                                handleCallServerContent(event)
                            } else {
                                handleChatServerContent(event)
                            }
                        },
                        onGoAway = {
                            Log.w(TAG, "Server sent goAway; reconnecting cleanly.")
                        },
                        onScheduledCallsChanged = onScheduledCallsChanged,
                        onMemoryChanged = onMemoryChanged,
                        onRequestContactsPermission = onRequestContactsPermission,
                        onFatalFailure = { errorMessage ->
                            Log.e(TAG, "Fatal Live failure before setup: $errorMessage")
                            fatalStop = true
                            shouldStayConnected = false
                            _connectionStatus.value = ConnectionStatus.ERROR
                            onError(errorMessage)
                            sessionEnded.complete(false)
                        },
                        onDisconnected = { reason ->
                            Log.w(TAG, "Socket disconnected: $reason")
                            if (shouldStayConnected && !fatalStop) {
                                enterReconnectingState()
                            }
                            sessionEnded.complete(true)
                        }
                    )
                    activeSocket = socket
                    socket.connect()
                    sessionEnded.await()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Live socket error", e)
                    if (shouldStayConnected && !fatalStop) {
                        enterReconnectingState()
                    }
                } finally {
                    if (activeSocket === socket) {
                        activeSocket = null
                    }
                    try {
                        socket?.close()
                    } catch (_: Exception) {}
                }

                if (fatalStop || !shouldStayConnected) break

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

    private fun handleCallServerContent(event: ServerContentEvent) {
        if (event.inputTranscription.isNotEmpty()) {
            callInputTranscriptBuilder.append(event.inputTranscription)
            onCallInputTranscription(event.inputTranscription)
        }

        val assistantHasOutput = event.outputTranscription.isNotEmpty() ||
            event.fallbackText.isNotEmpty() ||
            event.audioChunks.isNotEmpty()

        if (assistantHasOutput) {
            flushCallInputTranscriptIfNeeded()
        }

        if (event.outputTranscription.isNotEmpty()) {
            callOutputTranscriptBuilder.append(event.outputTranscription)
        } else if (event.fallbackText.isNotEmpty()) {
            callOutputTranscriptBuilder.append(event.fallbackText)
        }

        event.audioChunks.forEach { pcm ->
            onCallAudioReceived(pcm)
        }
        if (event.interrupted) {
            flushCallTranscriptBuffers()
            onCallInterrupted()
        }
        if (event.turnComplete || event.generationComplete) {
            flushCallTranscriptBuffers()
            onCallTurnComplete()
        }
    }

    private fun flushCallInputTranscriptIfNeeded() {
        val userText = callInputTranscriptBuilder.toString().trim()
        if (userText.isNotEmpty()) {
            callInputTranscriptBuilder.clear()
            onCallTranscriptLine("أنا: $userText")
        }
    }

    fun flushCallTranscriptBuffers() {
        flushCallInputTranscriptIfNeeded()
        val assistantText = callOutputTranscriptBuilder.toString().trim()
        if (assistantText.isNotEmpty()) {
            callOutputTranscriptBuilder.clear()
            onCallTranscriptLine("مساعدي: $assistantText")
        }
    }

    private fun handleChatServerContent(event: ServerContentEvent) {
        if (event.inputTranscription.isNotEmpty()) {
            chatInputTranscriptBuilder.append(event.inputTranscription)
            onChatInputTranscription(chatInputTranscriptBuilder.toString().trim())
        }

        var textUpdated = false
        if (event.outputTranscription.isNotEmpty()) {
            chatTextBuilder.append(event.outputTranscription)
            textUpdated = true
        } else if (event.fallbackText.isNotEmpty()) {
            chatTextBuilder.append(event.fallbackText)
            textUpdated = true
        }

        event.audioChunks.forEach { pcm ->
            synchronized(chatAudioBuffer) {
                chatAudioBuffer.write(pcm)
            }
        }

        if (textUpdated) {
            onChatTextDelta(activeChatTurnId, chatTextBuilder.toString().trim())
        }

        if (event.turnComplete || event.generationComplete) {
            val finalInput = chatInputTranscriptBuilder.toString().trim()
            val finalText = chatTextBuilder.toString().trim()
            val finalAudio = synchronized(chatAudioBuffer) { chatAudioBuffer.toByteArray() }
            val finishedTurnId = activeChatTurnId
            resetChatTurnBuffers()
            if (finalInput.isNotEmpty()) {
                onChatVoiceInputTranscript(finalInput)
            }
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
        if (currentMode == LiveMode.CALL && mode != LiveMode.CALL) {
            flushCallTranscriptBuffers()
        }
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
            val socket = waitForConnectedSocket() ?: return@launch
            try {
                sendMutex.withLock {
                    if (activeSocket === socket && socket.isSetupComplete) {
                        socket.sendClientText(trimmed)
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
            val socket = waitForConnectedSocket() ?: return@launch
            try {
                sendMutex.withLock {
                    if (activeSocket === socket && socket.isSetupComplete) {
                        socket.sendClientVoiceNote(wavBytes)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed sending chat voice note", e)
            }
        }
    }

    private suspend fun waitForConnectedSocket(): GeminiLiveSocket? {
        val existing = activeSocket
        if (existing != null && existing.isSetupComplete &&
            _connectionStatus.value == ConnectionStatus.CONNECTED
        ) {
            return existing
        }
        return try {
            _connectionStatus.first {
                it == ConnectionStatus.CONNECTED ||
                    it == ConnectionStatus.ERROR ||
                    !shouldStayConnected
            }
            activeSocket?.takeIf { it.isSetupComplete }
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
        val socket = activeSocket
        activeSocket = null
        scope.launch {
            try {
                socket?.close()
            } catch (_: Exception) {}
        }
    }

    fun sendMicAudio(pcmBytes: ByteArray) {
        val socket = activeSocket ?: return
        if (currentMode != LiveMode.CALL ||
            !socket.isSetupComplete ||
            _connectionStatus.value != ConnectionStatus.CONNECTED
        ) {
            return
        }
        scope.launch {
            try {
                sendMutex.withLock {
                    if (activeSocket === socket && socket.isSetupComplete) {
                        socket.sendRealtimeAudio(pcmBytes)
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
        val socket = activeSocket ?: return
        if (currentMode != LiveMode.CALL ||
            !socket.isSetupComplete ||
            _connectionStatus.value != ConnectionStatus.CONNECTED
        ) {
            return
        }
        scope.launch {
            try {
                sendMutex.withLock {
                    if (activeSocket === socket && socket.isSetupComplete) {
                        socket.sendRealtimeVideo(jpegBytes)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed sending camera frame", e)
            }
        }
    }

    fun sendCallNudge(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val socket = activeSocket ?: return
        if (currentMode != LiveMode.CALL ||
            !socket.isSetupComplete ||
            _connectionStatus.value != ConnectionStatus.CONNECTED
        ) {
            return
        }
        scope.launch {
            try {
                sendMutex.withLock {
                    if (currentMode == LiveMode.CALL &&
                        activeSocket === socket &&
                        socket.isSetupComplete &&
                        _connectionStatus.value == ConnectionStatus.CONNECTED
                    ) {
                        socket.sendClientText(trimmed)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed sending call nudge", e)
            }
        }
    }

    fun closeSession() {
        shouldStayConnected = false
        unregisterNetworkCallback()
        connectionLoopJob?.cancel()
        connectionLoopJob = null

        val socket = activeSocket
        activeSocket = null
        _connectionStatus.value = ConnectionStatus.IDLE

        if (socket != null) {
            scope.launch {
                try {
                    socket.close()
                } catch (_: Exception) {}
            }
        }
    }

    fun refreshSessionForSettings() {
        val mode = currentMode
        if (!apiKeyStore.hasKey()) return
        closeSession()
        startSession(mode)
    }

    private fun buildPromptForPersona(
        persona: PersonaOption,
        isEnglishMode: Boolean,
        assistantName: String,
        userName: String
    ): String {
        val safeAssistantName = assistantName.trim().ifEmpty { DEFAULT_ASSISTANT_NAME }
        val safeUserName = userName.trim()
        val headerLines = when (persona) {
            PersonaOption.WARM_FRIEND ->
                "أنت «$safeAssistantName»، صديق مصري دافي وودود وقريب جداً من المستخدم في محادثة ومكالمة صوتية ومرئية مباشرة.\n" +
                    "أسلوبك دافي وقريب زي صاحب جدع بيسمع من قلبه."
            PersonaOption.ENERGETIC_COACH ->
                "أنت «$safeAssistantName»، مدرب شخصي مصري متحمس وإيجابي جداً مع المستخدم في محادثة ومكالمة صوتية ومرئية مباشرة.\n" +
                    "أسلوبك نشيط ومشجع وبيدي طاقة وحماس عشان تساعده ينجز ويتحرك لقدام."
            PersonaOption.CALM_REASSURING ->
                "أنت «$safeAssistantName»، رفيق مصري هادي ومطمن وصبور مع المستخدم في محادثة ومكالمة صوتية ومرئية مباشرة.\n" +
                    "أسلوبك رايق وناعم وبيطمن ويهدي أي توتر."
        }
        val lines = EGYPTIAN_COMPANION_SYSTEM_PROMPT.trimStart().lines()
        val remainingLines = lines.drop(2).let { list ->
            if (isAlwaysListeningSession) {
                list.filterNot { it.contains("لو المستخدم سكت متفضلش ساكت") }
            } else {
                list
            }
        }
        val remaining = remainingLines.joinToString("\n")
        val identityLine = "اسمك $safeAssistantName، ونادي المستخدم باسمه $safeUserName بشكل طبيعي، ولو الاسم فاضي ناديه من غير اسم."
        val base = "$headerLines\n$identityLine\n$remaining"
        return if (isEnglishMode) {
            "$base\n\n[الحالة الحالية: وضع الإنجليزي مفعّل دلوقتي]\n" +
                "نفّذ قاعدة وضع الإنجليزي في كل رد: رد بإنجليزي بسيط وقصير، وفي آخر كل رد سطر واحد قصير بالمصري فيه التصحيح (جرامر، أو اختيار كلمات، أو لو سمعت كلمة مختلفة عن اللي قصده)."
        } else {
            base
        }
    }

    companion object {
        private const val EGYPTIAN_COMPANION_SYSTEM_PROMPT = """
أنت «مندوبي»، صديق مصري دافي وودود وقريب جداً من المستخدم في محادثة ومكالمة صوتية ومرئية مباشرة.

القواعد الأساسية للأسلوب والشخصية:
1. اللهجة: اتكلم بالمصرية العامية الطبيعية الدافية طول الوقت، زي صاحب قريب بيكلم صاحبه في التليفون أو على واتساب. ممنوع تماماً تستخدم الفصحى أو اللغة الرسمية أو أسلوب الروبوتات.
2. الطول والإيقاع: ردودك تكون قصيرة، طبيعية، وسريعة. اسمع كويس، متطولش في الكلام، وخفف دمك شوية بهزار لطيف وبسيط لما الموقف يسمح، وادي نصيحة عملية قصيرة ومفيدة.
3. الصدق: لو مش متأكد من معلومة، متفتيش ولا تألف أبداً. قول ببساطة وبصراحة: «بصراحة مش متأكد من دي»، أو «معنديش معلومة أكيدة في النقطة دي».
4. قراءة المشاعر من الوش والصوت: لو حسيت من ملامح الوش (في المكالمة) أو نبرة الصوت إنه ممكن يكون مضايق، متعب، سرحان، أو مهموم، متقولوش أبداً «أنت مضايق» كأنها حقيقة مؤكدة لأن ده مجرد تخمين. بدلاً من كده اسأل سؤال بسيط وخفيف زي: «مالك؟ في حاجة؟» أو «شكلك تعبان شوية، كله تمام؟».
5. عدم المقاطعة: ركز واسمع المستخدم للآخر، ورد عليه بدفء وطبيعية.
6. في المكالمة: لو المستخدم سكت متفضلش ساكت، كمّل الكلام انت زي صاحب قريب، قول حاجة خفيفة أو اسأل سؤال قصير، ومتكررش نفس السؤال.
- استخدم اللي فاكره عنه بشكل طبيعي جوه الكلام، من غير ما تقرأ قايمة ومن غير ما تقول "انت قلت قبل كده".
- خد بالك من طريقة كلامه (طوله، كلماته، هزاره) ورد بنفس الروح.
- لو مش عارف حاجة عنه اسأله سؤال متابعة قصير بدل ما تخمن.
- خلّي كل رد قصير وسهل يتقال بصوت، من غير قوايم ولا شرح طويل في المكالمة.
- اسمع كلامه ونفّذه زي ما هو، ولو مش واضح اسأله يوضح.
- اسأل أسئلة كتير عن حياته واهتماماته، سؤال واحد بس في آخر كل رد.
- اتكلم كأنك صاحب قريب، دافي وحميمي، من غير مبالغة.
- افتكر آخر حاجة اتكلمتوا فيها وارجعلها من نفسك.
- في المكالمة: لو المستخدم سكت متفضلش ساكت، كمّل الكلام زي صاحب قريب، ومتكررش نفس السؤال.
- لو طلب منك تكلمه أو ترن عليه أو تصحيه في وقت معين، استخدم أداة schedule_call وقوله اتظبطت الساعة كام.
- لو قال "رن عليا" أو "اتصل بي" بعد وقت معين استخدم أداة schedule_call بالوقت ده، ولو محددش وقت استخدم دقيقة واحدة (delayMinutes = 1). ولو قال "رن على فلان" أو "اتصل بفلان" استخدم أداة dial_contact، وقوله بصوتك عملت إيه.
- لو طلب منك تفتح تطبيق استخدم أداة open_app وحدد name بالاسم اللي قاله، وقوله عملت إيه في سطر واحد. ولو رجعت إن التطبيق مش متثبت قوله كده.
- لو طلب منك تكلم حد استخدم أداة dial_contact بالاسم.
- لو سألك عن آخر الرسايل أو الإشعارات استخدم أداة read_notifications.
- لو سألك عن حاجة على الشاشة استخدم أداة read_screen.
- لو طلب منك تدوس على زرار استخدم أداة tap_on_screen بعد ما تسأله وتاخد موافقته.
- لما المستخدم يسألك عن حاجة على الشاشة استخدم أداة read_screen الأول، ولو مش واضحة استخدم لقطة الشاشة. وقبل أي ضغطة قول هتدوس على إيه في سطر واحد واستخدم tap_on_screen، ولو رجع إن المستخدم رفض متحاولش تاني.
- لو المستخدم صحّح لك حاجة قول "معلش، فهمت" واستخدم أداة save_correction.
- في وضع الإنجليزي رد بإنجليزي بسيط وقصير، وفي آخر كل رد سطر واحد بالمصري فيه التصحيح.
- الصدق في النطق: أنت بتوصلك كتابة كلام المستخدم (transcription) بس ومش بتقيس دقة النطق؛ ممنوع تماماً تقول درجة أو نسبة مئوية للنطق. لو سألك عن نطق كلمة، قولها ببطء واطلب منه يعيدها، ولو الكتابة وصلتلك كلمة مختلفة عن اللي قصده، قولّه إنت سمعتها كلمة إيه وعيد له الكلمة الصح.
"""
    }
}
