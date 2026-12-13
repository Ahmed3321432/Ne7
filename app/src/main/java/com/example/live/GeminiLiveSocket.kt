package com.example.live

import android.content.Context
import android.net.Uri
import android.provider.Settings
import android.util.Base64
import android.util.Log
import com.example.actions.DeviceActionsHelper
import com.example.calls.CallScheduler
import com.example.overlay.TapConfirmationBridge
import com.example.screen.ScreenReaderService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private const val TAG = "GeminiLiveSocket"
private const val WS_ENDPOINT =
    "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
private const val MODEL_RESOURCE = "models/gemini-4-live"

data class ServerContentEvent(
    val audioChunks: List<ByteArray>,
    val fallbackText: String,
    val outputTranscription: String,
    val inputTranscription: String,
    val turnComplete: Boolean,
    val generationComplete: Boolean,
    val interrupted: Boolean
)

class GeminiLiveSocket(
    context: Context,
    private val apiKey: String,
    private val systemPrompt: String,
    private val voiceName: String = "Puck",
    private val corrections: List<String> = emptyList(),
    private val memoryFacts: List<String> = emptyList(),
    private val onSetupComplete: () -> Unit,
    private val onServerContent: (ServerContentEvent) -> Unit,
    private val onGoAway: () -> Unit,
    private val onScheduledCallsChanged: () -> Unit,
    private val onMemoryChanged: () -> Unit,
    private val onRequestContactsPermission: () -> Unit = {},
    private val onFatalFailure: (errorMessage: String) -> Unit,
    private val onDisconnected: (reason: String?) -> Unit
) {
    private val appContext = context.applicationContext
    private val toolScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var setupCompleted = false

    @Volatile
    private var closedByClient = false

    @Volatile
    private var terminalReported = false

    val isSetupComplete: Boolean
        get() = setupCompleted

    fun connect() {
        closedByClient = false
        setupCompleted = false
        terminalReported = false

        val url = "$WS_ENDPOINT?key=${Uri.encode(apiKey.trim())}"
        val request = Request.Builder().url(url).build()

        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.d(TAG, "WebSocket opened; sending setup for $MODEL_RESOURCE")
                val setupPayload = buildSetupJson()
                webSocket.send(setupPayload)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleServerJson(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                handleServerJson(bytes.utf8())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                Log.w(TAG, "WebSocket closing ($code): $reason")
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                Log.w(TAG, "WebSocket closed ($code): $reason")
                if (closedByClient || terminalReported) return
                if (!setupCompleted) {
                    val fatal = classifyCloseBeforeSetup(code, reason)
                    if (fatal != null) {
                        terminalReported = true
                        onFatalFailure(fatal)
                        return
                    }
                }
                onDisconnected(reason.ifBlank { "WebSocket closed ($code)" })
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val httpCode = response?.code
                val msg = t.message ?: response?.message ?: "Connection failed"
                Log.e(TAG, "WebSocket failure (http=$httpCode): $msg", t)

                if (closedByClient || terminalReported) return

                if (!setupCompleted) {
                    val fatal = classifyHttpFailure(httpCode, msg)
                    if (fatal != null) {
                        terminalReported = true
                        onFatalFailure(fatal)
                        return
                    }
                }
                onDisconnected(msg)
            }
        })
    }

    private fun buildSetupJson(): String {
        val prebuiltVoice = JSONObject().put("voiceName", voiceName)
        val voiceConfig = JSONObject().put("prebuiltVoiceConfig", prebuiltVoice)
        val speechConfig = JSONObject().put("voiceConfig", voiceConfig)
        val generationConfig = JSONObject()
            .put("responseModalities", JSONArray().put("AUDIO"))
            .put("speechConfig", speechConfig)

        val newestFacts = memoryFacts.takeLast(40)
        val effectivePrompt = if (corrections.isEmpty() && newestFacts.isEmpty()) {
            systemPrompt
        } else {
            buildString {
                append(systemPrompt.trimEnd())
                append("\n\nحاجات تعرفها عن المستخدم:\n")
                if (corrections.isNotEmpty()) {
                    append("صحّح لي واتزم بيها ومتكررهاش:\n")
                    corrections.forEach { correction ->
                        append("- ").append(correction).append('\n')
                    }
                }
                newestFacts.forEach { fact ->
                    append("- ").append(fact).append('\n')
                }
            }.trimEnd()
        }

        val systemInstruction = JSONObject().put(
            "parts",
            JSONArray().put(JSONObject().put("text", effectivePrompt))
        )

        val scheduleCallDecl = JSONObject()
            .put("name", "schedule_call")
            .put("description", "جدول مكالمة من المندوب للمستخدم بعد عدد دقايق")
            .put(
                "parameters",
                JSONObject()
                    .put("type", "OBJECT")
                    .put(
                        "properties",
                        JSONObject()
                            .put(
                                "delayMinutes",
                                JSONObject()
                                    .put("type", "INTEGER")
                                    .put("description", "بعد كام دقيقة يرن")
                            )
                            .put(
                                "reason",
                                JSONObject()
                                    .put("type", "STRING")
                                    .put("description", "سبب المكالمة")
                            )
                    )
            )

        val saveCorrectionDecl = JSONObject()
            .put("name", "save_correction")
            .put("description", "احفظ تصحيح من المستخدم عشان متكررش الغلط تاني")
            .put(
                "parameters",
                JSONObject()
                    .put("type", "OBJECT")
                    .put(
                        "properties",
                        JSONObject().put(
                            "text",
                            JSONObject()
                                .put("type", "STRING")
                                .put("description", "نص التصحيح اللي المستخدم قاله")
                        )
                    )
            )

        val openAppDecl = JSONObject()
            .put("name", "open_app")
            .put("description", "افتح تطبيق على موبايل المستخدم بالاسم")
            .put(
                "parameters",
                JSONObject()
                    .put("type", "OBJECT")
                    .put(
                        "properties",
                        JSONObject().put(
                            "name",
                            JSONObject()
                                .put("type", "STRING")
                                .put("description", "اسم التطبيق المطلوب فتحه")
                        )
                    )
            )

        val dialContactDecl = JSONObject()
            .put("name", "dial_contact")
            .put("description", "دور على اسم في جهات الاتصال وافتح شاشة الاتصال برقمه")
            .put(
                "parameters",
                JSONObject()
                    .put("type", "OBJECT")
                    .put(
                        "properties",
                        JSONObject().put(
                            "name",
                            JSONObject()
                                .put("type", "STRING")
                                .put("description", "اسم الشخص المطلوب الاتصال به")
                        )
                    )
            )

        val readNotificationsDecl = JSONObject()
            .put("name", "read_notifications")
            .put("description", "اقرأ آخر الإشعارات والرسايل اللي وصلت على الموبايل")
            .put(
                "parameters",
                JSONObject()
                    .put("type", "OBJECT")
                    .put(
                        "properties",
                        JSONObject().put(
                            "count",
                            JSONObject()
                                .put("type", "INTEGER")
                                .put("description", "عدد الإشعارات المطلوبة")
                        )
                    )
            )

        val readScreenDecl = JSONObject()
            .put("name", "read_screen")
            .put("description", "اقرأ الكلام اللي ظاهر على شاشة الموبايل دلوقتي")
            .put(
                "parameters",
                JSONObject()
                    .put("type", "OBJECT")
                    .put("properties", JSONObject())
            )

        val tapOnScreenDecl = JSONObject()
            .put("name", "tap_on_screen")
            .put("description", "دوس على زرار على الشاشة بعد أخذ موافقة المستخدم")
            .put(
                "parameters",
                JSONObject()
                    .put("type", "OBJECT")
                    .put(
                        "properties",
                        JSONObject().put(
                            "label",
                            JSONObject()
                                .put("type", "STRING")
                                .put("description", "اسم أو نص الزرار المطلوب الضغط عليه")
                        )
                    )
            )

        val declarations = JSONArray()
            .put(scheduleCallDecl)
            .put(saveCorrectionDecl)
            .put(openAppDecl)
            .put(dialContactDecl)
            .put(readNotificationsDecl)
            .put(readScreenDecl)
            .put(tapOnScreenDecl)
        val toolsArray = JSONArray().put(
            JSONObject().put("functionDeclarations", declarations)
        )

        val setup = JSONObject()
            .put("model", MODEL_RESOURCE)
            .put("generationConfig", generationConfig)
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
            .put("systemInstruction", systemInstruction)
            .put("tools", toolsArray)

        return JSONObject().put("setup", setup).toString()
    }

    private fun handleServerJson(raw: String) {
        try {
            val root = JSONObject(raw)

            root.optJSONObject("error")?.let { err ->
                val code = err.optInt("code", 0)
                val message = err.optString("message", "Server error")
                Log.e(TAG, "Server error JSON ($code): $message")
                if (!setupCompleted && !terminalReported) {
                    val fatal = classifyHttpFailure(code, message)
                    if (fatal != null) {
                        terminalReported = true
                        onFatalFailure(fatal)
                        close()
                        return
                    }
                }
                onDisconnected(message)
                return
            }

            if (root.has("setupComplete")) {
                setupCompleted = true
                onSetupComplete()
                return
            }

            if (root.has("goAway")) {
                onGoAway()
            }

            root.optJSONObject("toolCall")?.let { toolCall ->
                handleToolCall(toolCall)
            }

            val serverContent = root.optJSONObject("serverContent") ?: return

            val audioChunks = mutableListOf<ByteArray>()
            val fallbackTextBuilder = StringBuilder()

            val modelTurn = serverContent.optJSONObject("modelTurn")
            val parts = modelTurn?.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    val inlineData = part.optJSONObject("inlineData")
                    if (inlineData != null) {
                        val mime = inlineData.optString("mimeType")
                        val b64 = inlineData.optString("data")
                        if (mime.startsWith("audio/") && b64.isNotEmpty()) {
                            val decoded = Base64.decode(b64, Base64.DEFAULT)
                            if (decoded.isNotEmpty()) {
                                audioChunks.add(decoded)
                            }
                        }
                    } else if (part.has("text") && !part.optBoolean("thought", false)) {
                        fallbackTextBuilder.append(part.optString("text"))
                    }
                }
            }

            val outputTranscript = serverContent
                .optJSONObject("outputTranscription")
                ?.optString("text")
                .orEmpty()

            val inputTranscript = serverContent
                .optJSONObject("inputTranscription")
                ?.optString("text")
                .orEmpty()

            val turnComplete = serverContent.optBoolean("turnComplete", false)
            val generationComplete = serverContent.optBoolean("generationComplete", false)
            val interrupted = serverContent.optBoolean("interrupted", false)

            onServerContent(
                ServerContentEvent(
                    audioChunks = audioChunks,
                    fallbackText = fallbackTextBuilder.toString(),
                    outputTranscription = outputTranscript,
                    inputTranscription = inputTranscript,
                    turnComplete = turnComplete,
                    generationComplete = generationComplete,
                    interrupted = interrupted
                )
            )
        } catch (e: Exception) {
            Log.w(TAG, "Failed parsing WebSocket JSON frame", e)
        }
    }

    private fun handleToolCall(toolCall: JSONObject) {
        val functionCalls = toolCall.optJSONArray("functionCalls") ?: return
        toolScope.launch {
            runCatching {
                val functionResponses = JSONArray()

                for (i in 0 until functionCalls.length()) {
                    val fc = functionCalls.optJSONObject(i) ?: continue
                    val callId = fc.optString("id")
                    val name = fc.optString("name")
                    val args = fc.optJSONObject("args")

                    val resultText: String? = runCatching {
                        when (name) {
                            "schedule_call" -> {
                                val rawDelay = args?.optDouble("delayMinutes", 1.0) ?: 1.0
                                val delayMinutes = if (rawDelay.isNaN()) 1 else rawDelay.toInt().coerceAtLeast(1)
                                val reason = args?.optString("reason", "").orEmpty()
                                CallScheduler.schedule(appContext, delayMinutes, reason)
                                onScheduledCallsChanged()
                                "تم جدولة المكالمة بعد $delayMinutes دقيقة"
                            }

                            "save_correction" -> {
                                val text = args?.optString("text", "").orEmpty().trim()
                                if (text.isNotEmpty()) {
                                    MemoryStore(appContext).addTagged(text, CORRECTION_TAG)
                                    onMemoryChanged()
                                }
                                "تم حفظ التصحيح"
                            }

                            "open_app" -> {
                                val appName = args?.optString("name", "").orEmpty()
                                DeviceActionsHelper.openApp(appContext, appName)
                            }

                            "dial_contact" -> {
                                val contactName = args?.optString("name", "").orEmpty()
                                DeviceActionsHelper.dialContact(
                                    context = appContext,
                                    rawName = contactName,
                                    onRequestContactsPermission = onRequestContactsPermission
                                )
                            }

                            "read_notifications" -> {
                                val rawCount = args?.optDouble("count", 5.0) ?: 5.0
                                val count = if (rawCount.isNaN()) 5 else rawCount.toInt()
                                DeviceActionsHelper.readNotifications(appContext, count)
                            }

                            "read_screen" -> {
                                val service = ScreenReaderService.instance
                                if (service == null) {
                                    "خدمة قراءة الشاشة مش متفعّلة من الإعدادات"
                                } else {
                                    val visible = service.readVisibleText()
                                    val screenshotJpeg = service.takeScreenBitmap()
                                    if (screenshotJpeg != null && screenshotJpeg.isNotEmpty()) {
                                        sendRealtimeVideo(screenshotJpeg)
                                    }
                                    visible.ifBlank { "مفيش كلام واضح على الشاشة، وبعت لك صورة للشاشة" }
                                }
                            }

                            "tap_on_screen" -> {
                                handleTapOnScreen(args?.optString("label", "").orEmpty())
                            }

                            else -> "مش عرفت أنفذ الطلب"
                        }
                    }.getOrElse { "مش عرفت أنفذ الطلب: ${it.message ?: "خطأ"}" }

                    val responseObj = JSONObject()
                        .put("id", callId)
                        .put("name", name)
                        .put("response", JSONObject().put("result", resultText))
                    functionResponses.put(responseObj)
                }

                if (functionResponses.length() > 0) {
                    val ws = webSocket ?: return@runCatching
                    val payload = JSONObject().put(
                        "toolResponse",
                        JSONObject().put("functionResponses", functionResponses)
                    ).toString()
                    ws.send(payload)
                }
            }.onFailure {
                Log.w(TAG, "Failed handling toolCall", it)
            }
        }
    }

    private suspend fun handleTapOnScreen(rawLabel: String): String {
        val label = rawLabel.trim()
        if (label.isEmpty()) {
            return "مش لاقي زرار بالاسم ده"
        }

        val lower = label.lowercase()
        val forbiddenTerms = listOf(
            "دفع",
            "شراء",
            "تحويل",
            "تأكيد الدفع",
            "تاكيد الدفع",
            "ارسال فلوس",
            "إرسال فلوس",
            "payment",
            "buy",
            "pay",
            "transfer",
            "purchase"
        )
        if (forbiddenTerms.any { lower.contains(it) }) {
            return "ده زرار فيه فلوس، دوسه انت"
        }

        val service = ScreenReaderService.instance
            ?: return "خدمة قراءة الشاشة مش متفعّلة من الإعدادات"

        val node = service.findNodeByText(label)
        if (node == null) {
            val visible = service.readVisibleText()
            return if (visible.isNotBlank()) {
                "مش لاقي زرار بالاسم ده. الكلام اللي ظاهر على الشاشة:\n$visible"
            } else {
                "مش لاقي زرار بالاسم ده"
            }
        }

        if (!Settings.canDrawOverlays(appContext)) {
            return "لازم تفعّل إذن الظهور فوق التطبيقات الأول"
        }

        val approved = TapConfirmationBridge.requestConfirmation(appContext, label)
        if (!approved) {
            return "المستخدم رفض"
        }

        val targetNode = service.findNodeByText(label) ?: node
        return if (service.performClickOn(targetNode)) {
            "تم الضغط على $label"
        } else {
            "مش لاقي زرار بالاسم ده"
        }
    }

    private fun classifyHttpFailure(code: Int?, message: String): String? {
        val lower = message.lowercase()
        return when {
            code == 401 || code == 403 ||
                "api key not valid" in lower ||
                "api_key_invalid" in lower ||
                "permission_denied" in lower ||
                "unauthenticated" in lower -> "المفتاح غلط أو مش شغال"

            code == 400 || code == 404 ||
                "not found" in lower ||
                "not_found" in lower ||
                "unsupported" in lower -> "الموديل مش متاح"

            else -> null
        }
    }

    private fun classifyCloseBeforeSetup(code: Int, reason: String): String? {
        val lower = reason.lowercase()
        return when {
            "401" in lower || "403" in lower ||
                "api key" in lower ||
                "permission" in lower ||
                "unauthorized" in lower ||
                "unauthenticated" in lower ||
                code == 1008 && ("key" in lower || "auth" in lower) ->
                "المفتاح غلط أو مش شغال"

            "400" in lower || "404" in lower ||
                "not found" in lower ||
                "model" in lower && ("invalid" in lower || "unknown" in lower || "not supported" in lower) ||
                code == 1007 ->
                "الموديل مش متاح"

            else -> null
        }
    }

    fun sendClientText(text: String): Boolean {
        val ws = webSocket ?: return false
        val part = JSONObject().put("text", text)
        val turn = JSONObject()
            .put("role", "user")
            .put("parts", JSONArray().put(part))
        val clientContent = JSONObject()
            .put("turns", JSONArray().put(turn))
            .put("turnComplete", true)
        val payload = JSONObject().put("clientContent", clientContent).toString()
        return ws.send(payload)
    }

    fun sendClientVoiceNote(wavBytes: ByteArray): Boolean {
        val ws = webSocket ?: return false
        val b64 = Base64.encodeToString(wavBytes, Base64.NO_WRAP)
        val inlineData = JSONObject()
            .put("mimeType", "audio/wav")
            .put("data", b64)
        val part = JSONObject().put("inlineData", inlineData)
        val turn = JSONObject()
            .put("role", "user")
            .put("parts", JSONArray().put(part))
        val clientContent = JSONObject()
            .put("turns", JSONArray().put(turn))
            .put("turnComplete", true)
        val payload = JSONObject().put("clientContent", clientContent).toString()
        return ws.send(payload)
    }

    fun sendRealtimeAudio(pcmBytes: ByteArray): Boolean {
        val ws = webSocket ?: return false
        val b64 = Base64.encodeToString(pcmBytes, Base64.NO_WRAP)
        val audioObj = JSONObject()
            .put("data", b64)
            .put("mimeType", "audio/pcm;rate=16000")
        val realtimeInput = JSONObject().put("audio", audioObj)
        val payload = JSONObject().put("realtimeInput", realtimeInput).toString()
        return ws.send(payload)
    }

    fun sendRealtimeVideo(jpegBytes: ByteArray): Boolean {
        val ws = webSocket ?: return false
        val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
        val videoObj = JSONObject()
            .put("data", b64)
            .put("mimeType", "image/jpeg")
        val realtimeInput = JSONObject().put("video", videoObj)
        val payload = JSONObject().put("realtimeInput", realtimeInput).toString()
        return ws.send(payload)
    }

    fun close() {
        closedByClient = true
        toolScope.cancel()
        try {
            webSocket?.close(1000, "Client closed")
        } catch (_: Exception) {}
        webSocket = null
        try {
            client.dispatcher.executorService.shutdown()
        } catch (_: Exception) {}
    }
}
