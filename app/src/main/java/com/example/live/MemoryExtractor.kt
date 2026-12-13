package com.example.live

import android.net.Uri
import com.example.calls.ScheduledCall
import com.example.notifications.CapturedNotification
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

private const val HYDROGEN_ENDPOINT =
    "https://generativelanguage.googleapis.com/v1beta/models/gemini-4-hydrogen:generateContent"
private const val EXTRACT_PROMPT =
    "استخرج من المحادثة دي من 3 لـ 6 حقائق قصيرة عن المستخدم تستاهل تتفتكر، كل حقيقة في سطر لوحدها من غير ترقيم، بالمصري، عن طباعه، اللي بيحبه، أسماء، خططه، اللي طلبه، وإيه اللي ساعده."

class MemoryExtractor {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val leadingMarkerRegex = Regex("""^[\s\-*•]+|^\d+[.)\-:\s]+""")

    suspend fun extractFacts(
        apiKey: String,
        transcriptLines: List<String>
    ): List<String>? = withContext(Dispatchers.IO) {
        if (transcriptLines.isEmpty()) return@withContext null
        val fullText = buildString {
            append(EXTRACT_PROMPT)
            append("\n\n")
            transcriptLines.forEach { line ->
                append(line).append('\n')
            }
        }.trimEnd()

        val rawText = postGenerateContent(apiKey, fullText) ?: return@withContext null
        rawText
            .lines()
            .map { line -> line.replace(leadingMarkerRegex, "").trim() }
            .filter { it.isNotEmpty() }
    }

    suspend fun generateDailySummary(
        apiKey: String,
        todayFacts: List<MemoryFact>,
        todayTranscript: List<String>,
        pendingCalls: List<ScheduledCall>
    ): String? = withContext(Dispatchers.IO) {
        val timeFormatter = SimpleDateFormat("yyyy-MM-dd hh:mm a", Locale("ar", "EG"))
        val prompt = buildString {
            append("اكتب ملخص يومي دافي ومختصر بالعامية المصرية للمستخدم في 4 سطور قصيرة بالظبط عن اللي عمله النهارده واللي جاي بكرة، مناسب يتقال بصوت في مكالمة.")
            append("\nلو مفيش تفاصيل كفاية، قول ملخص لطيف وخفيف للي متاح واسأله يومه مشي إزاي.\n\n")

            append("حقائق النهارده المحفوظة:\n")
            if (todayFacts.isEmpty()) {
                append("- مفيش\n")
            } else {
                todayFacts.forEach { append("- ").append(it.text).append('\n') }
            }

            append("\nمحادثات النهارده:\n")
            if (todayTranscript.isEmpty()) {
                append("- مفيش\n")
            } else {
                todayTranscript.takeLast(40).forEach { append(it).append('\n') }
            }

            append("\nالمكالمات أو المواعيد الجاية:\n")
            val nonDailyCalls = pendingCalls.filterNot { it.reason == "ملخص اليوم" }
            if (nonDailyCalls.isEmpty()) {
                append("- مفيش\n")
            } else {
                nonDailyCalls.forEach { call ->
                    append("- ")
                        .append(timeFormatter.format(Date(call.triggerAtMillis)))
                        .append(if (call.reason.isNotBlank()) ": ${call.reason}" else "")
                        .append('\n')
                }
            }
        }.trim()

        postGenerateContent(apiKey, prompt)?.trim()?.takeIf { it.isNotEmpty() }
    }

    suspend fun summarizeImportantNotifications(
        apiKey: String,
        notifications: List<CapturedNotification>
    ): String? = withContext(Dispatchers.IO) {
        if (notifications.isEmpty()) return@withContext null
        val timeFormatter = SimpleDateFormat("hh:mm a", Locale("ar", "EG"))
        val prompt = buildString {
            append("دي آخر الإشعارات اللي وصلت على موبايل المستخدم. طلع منها بس الحاجات المهمة اللي محتاج يرد عليها أو ياخد باله منها النهارده، في سطرين أو 3 سطور قصار بالعامية المصرية من غير قوايم طويلة. ولو مفيش حاجة مهمة قول له باختصار إن كله تمام ومفيش حاجة مستعجلة.\n\n")
            notifications.forEach { n ->
                append("[")
                    .append(timeFormatter.format(Date(n.timeMillis)))
                    .append("] ")
                    .append(n.appName)
                if (n.title.isNotBlank()) append(" - ").append(n.title)
                if (n.text.isNotBlank()) append(": ").append(n.text)
                append('\n')
            }
        }.trim()

        postGenerateContent(apiKey, prompt)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun postGenerateContent(apiKey: String, promptText: String): String? {
        val cleanedKey = apiKey.trim()
        if (cleanedKey.isEmpty() || promptText.isBlank()) return null

        return try {
            val part = JSONObject().put("text", promptText)
            val content = JSONObject().put("parts", JSONArray().put(part))
            val bodyJson = JSONObject().put("contents", JSONArray().put(content)).toString()

            val url = "$HYDROGEN_ENDPOINT?key=${Uri.encode(cleanedKey)}"
            val request = Request.Builder()
                .url(url)
                .post(bodyJson.toRequestBody(jsonMediaType))
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val rawBody = response.body?.string() ?: return null
                parseTextFromResponse(rawBody)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun parseTextFromResponse(rawBody: String): String? {
        val root = JSONObject(rawBody)
        val candidates = root.optJSONArray("candidates") ?: return null
        if (candidates.length() == 0) return null

        val first = candidates.optJSONObject(0) ?: return null
        val content = first.optJSONObject("content") ?: return null
        val parts = content.optJSONArray("parts") ?: return null

        val collectedText = StringBuilder()
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            val t = part.optString("text")
            if (t.isNotBlank()) {
                if (collectedText.isNotEmpty()) collectedText.append('\n')
                collectedText.append(t)
            }
        }
        return collectedText.toString().takeIf { it.isNotBlank() }
    }
}
