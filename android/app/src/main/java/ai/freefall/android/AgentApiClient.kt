package ai.freefall.android

import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal data class AgentAction(
    val type: String,
    val x: Int? = null,
    val y: Int? = null,
    val text: String? = null,
    val direction: String? = null,
    val waitMs: Long? = null
) {
    fun confirmationText(): String = when (type) {
        "tap" -> "স্ক্রিনে ট্যাপ: (${x ?: 0}, ${y ?: 0})"
        "type" -> "এই লেখাটি টাইপ হবে:\n${text.orEmpty()}"
        "scroll" -> "স্ক্রল ${if (direction == "down") "নিচে" else "উপরে"}"
        "back" -> "Android Back চাপা হবে"
        "home" -> "Android Home-এ যাওয়া হবে"
        "wait" -> "${waitMs ?: 700} ms অপেক্ষা"
        else -> "অসমর্থিত কাজ"
    }

    fun toAccessibilityCommand(): String? {
        return when (type) {
            "tap" -> "click ${x ?: return null} ${y ?: return null}"
            "type" -> {
                val encoded = Base64.encodeToString(text.orEmpty().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
                "type64 $encoded"
            }
            "scroll" -> "scroll ${direction ?: return null}"
            "back" -> "press back"
            "home" -> "press home"
            "wait" -> null
            else -> null
        }
    }
}

internal data class ModelTurn(val done: Boolean, val message: String, val action: AgentAction?)

/** Direct, no-proxy calls to xAI and Google. API keys are sent only in auth headers, never URLs/logs. */
internal class AgentApiClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(75, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    fun cancelActiveCalls() = client.dispatcher.cancelAll()

    fun nextTurn(
        provider: String,
        model: String,
        apiKey: String,
        goal: String,
        history: List<String>,
        jpeg: ByteArray,
        frameWidth: Int,
        frameHeight: Int
    ): ModelTurn {
        require(provider == "grok" || provider == "gemini") { "অজানা AI provider" }
        require(model.isNotBlank()) { "Model ID লিখুন" }
        val image64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)
        val historyText = if (history.isEmpty()) "এখনো কোনো action চালানো হয়নি।" else history.joinToString("\n")
        val prompt = """বর্তমান Android screen-এর জন্য এক ধাপের action পরিকল্পনা করুন।
মূল অনুরোধ: $goal
ইতোমধ্যে সম্পন্ন: $historyText
স্ক্রিনের মাপ: ${frameWidth}x${frameHeight} pixel.

নিরাপত্তা: একবারে সর্বোচ্চ একটি action দিন। Password/OTP/পেমেন্ট/মেসেজ পাঠানো/মুছে ফেলার মতো সংবেদনশীল কাজ করবেন না; প্রয়োজন হলে done=true দিয়ে ব্যবহারকারীকে নিজে করতে বলুন। স্ক্রিনে স্পষ্টভাবে দেখা যায় না এমন কিছু অনুমান করবেন না। কাজ শেষ হলে বা user-এর input লাগলে done=true দিন।

শুধু একটি JSON object দিন, Markdown নয়, এই schema অনুযায়ী:
{"done":false,"message":"সংক্ষিপ্ত বাংলা ব্যাখ্যা","action":{"type":"tap","x":100,"y":200}}
সমর্থিত action: tap (x,y), type (text), scroll (direction up/down), back, home, wait (ms 300-2000)। done=true হলে action=null দিন। Tap coordinate উপরের screen image-এর pixel coordinate হতে হবে।
""".trimIndent()

        val responseText = if (provider == "grok") {
            callGrok(model, apiKey, prompt, image64)
        } else {
            callGemini(model, apiKey, prompt, image64)
        }
        return parseTurn(responseText, frameWidth, frameHeight)
    }

    private fun callGrok(model: String, key: String, prompt: String, image64: String): String {
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$image64")))
        val body = JSONObject().apply {
            put("model", model)
            put("temperature", 0.2)
            put("max_tokens", 500)
            put("response_format", JSONObject().put("type", "json_object"))
            put("messages", JSONArray()
                .put(JSONObject().put("role", "user").put("content", content)))
        }
        return postText(
            "https://api.x.ai/v1/chat/completions",
            "Bearer $key",
            null,
            body
        ) { root ->
            val choice = root.optJSONArray("choices")?.optJSONObject(0)
                ?: throw IllegalStateException(apiError(root, "Grok response-এ choices নেই"))
            val message = choice.optJSONObject("message") ?: throw IllegalStateException("Grok-এর response খালি")
            extractText(message.opt("content"))
        }
    }

    private fun callGemini(model: String, key: String, prompt: String, image64: String): String {
        val safeModel = android.net.Uri.encode(model)
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$safeModel:generateContent"
        val parts = JSONArray()
            .put(JSONObject().put("text", prompt))
            .put(JSONObject().put("inline_data", JSONObject().put("mime_type", "image/jpeg").put("data", image64)))
        val body = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            put("generationConfig", JSONObject().put("temperature", 0.2).put("maxOutputTokens", 500).put("responseMimeType", "application/json"))
        }
        return postText(url, null, key, body) { root ->
            val candidate = root.optJSONArray("candidates")?.optJSONObject(0)
                ?: throw IllegalStateException(apiError(root, "Gemini response-এ candidate নেই"))
            val content = candidate.optJSONObject("content")
                ?: throw IllegalStateException("Gemini-এর response খালি")
            val partsOut = content.optJSONArray("parts") ?: throw IllegalStateException("Gemini response-এ text নেই")
            extractText(partsOut)
        }
    }

    private fun postText(
        url: String,
        authorization: String?,
        googleKey: String?,
        payload: JSONObject,
        extract: (JSONObject) -> String
    ): String {
        val builder = Request.Builder().url(url).post(payload.toString().toRequestBody(jsonMedia))
            .header("Accept", "application/json")
        if (authorization != null) builder.header("Authorization", authorization)
        if (googleKey != null) builder.header("x-goog-api-key", googleKey)
        val response = client.newCall(builder.build()).execute()
        response.use { res ->
            val body = res.body?.string().orEmpty()
            val root = runCatching { JSONObject(body) }.getOrElse {
                throw IllegalStateException("AI provider থেকে পড়া যায়নি এমন response এসেছে (HTTP ${res.code})")
            }
            if (!res.isSuccessful) throw IllegalStateException(apiError(root, "AI API error (HTTP ${res.code})"))
            return extract(root)
        }
    }

    private fun extractText(value: Any?): String = when (value) {
        is String -> value
        is JSONArray -> buildString {
            for (i in 0 until value.length()) {
                val item = value.optJSONObject(i) ?: continue
                append(item.optString("text"))
            }
        }
        else -> throw IllegalStateException("AI provider থেকে text পাওয়া যায়নি")
    }

    private fun apiError(root: JSONObject, fallback: String): String {
        val error = root.optJSONObject("error")
        val detail = error?.optString("message").orEmpty()
        return if (detail.isBlank() || detail == "null") fallback else detail.take(220)
    }

    private fun parseTurn(raw: String, frameWidth: Int, frameHeight: Int): ModelTurn {
        val cleaned = raw.trim()
            .removePrefix("```json").removePrefix("```")
            .removeSuffix("```").trim()
        val json = runCatching { JSONObject(cleaned) }.getOrElse {
            throw IllegalStateException("AI response JSON format-এ ছিল না; কাজ চালানো হয়নি।")
        }
        val done = json.optBoolean("done", false)
        val message = json.optString("message", "").take(500)
        if (done) return ModelTurn(true, message, null)
        val actionJson = json.optJSONObject("action") ?: throw IllegalStateException("AI কোনো নিরাপদ action দেয়নি")
        val type = actionJson.optString("type")
        val action = when (type) {
            "tap" -> {
                val x = actionJson.optInt("x", -1)
                val y = actionJson.optInt("y", -1)
                require(x in 0 until frameWidth && y in 0 until frameHeight) { "AI screen-এর বাইরে tap coordinate দিয়েছে; action বাতিল।" }
                AgentAction(type = type, x = x, y = y)
            }
            "type" -> {
                val text = actionJson.optString("text", "")
                require(text.isNotBlank() && text.length <= 500) { "AI text action গ্রহণযোগ্য নয়" }
                AgentAction(type = type, text = text)
            }
            "scroll" -> {
                val direction = actionJson.optString("direction")
                require(direction == "up" || direction == "down") { "Scroll direction অজানা" }
                AgentAction(type = type, direction = direction)
            }
            "back", "home" -> AgentAction(type = type)
            "wait" -> AgentAction(type = type, waitMs = actionJson.optLong("ms", 700L).coerceIn(300L, 2000L))
            else -> throw IllegalStateException("AI unsupported action দিয়েছে; কোনো action চালানো হয়নি।")
        }
        return ModelTurn(false, message, action)
    }
}
