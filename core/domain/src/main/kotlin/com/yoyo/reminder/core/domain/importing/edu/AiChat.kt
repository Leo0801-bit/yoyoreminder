package com.yoyo.reminder.core.domain.importing.edu

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The AI service used for timetable recognition: the built-in service by default (proxied by our own server so the
 * provider key never ships in the APK), or any OpenAI-compatible chat-completions endpoint the user configured
 * (通义千问, Kimi, 智谱, a gateway …). Screenshots and PDF pages need a model that accepts images.
 * [effort] is sent as `reasoning_effort` when set; [serverKey] means the server adds the credential, so no key here.
 */
data class AiConfig(
    val baseUrl: String,
    val model: String,
    val apiKey: String,
    val effort: String = "",
    val serverKey: Boolean = false,
) {
    val complete: Boolean
        get() = baseUrl.isNotBlank() && model.isNotBlank() && (serverKey || apiKey.isNotBlank())
}

/** Request and response bodies of the OpenAI-compatible `chat/completions` API; the HTTP call lives in :core-data. */
object AiChat {
    private const val PATH = "/chat/completions"

    /** Accepts "https://host/v1", "https://host/v1/" or the full ".../chat/completions" URL. */
    fun endpoint(baseUrl: String): String {
        val base = baseUrl.trim().trimEnd('/')
        return if (base.endsWith(PATH)) base else base + PATH
    }

    fun requestBody(
        model: String,
        system: String,
        user: String,
        imagesJpegBase64: List<String> = emptyList(),
        effort: String = "",
        maxTokens: Int = 0,
    ): String {
        val userContent =
            if (imagesJpegBase64.isEmpty()) {
                JsonPrimitive(user)
            } else {
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("type", "text")
                            put("text", user)
                        },
                    )
                    imagesJpegBase64.forEach { image ->
                        add(
                            buildJsonObject {
                                put("type", "image_url")
                                put("image_url", buildJsonObject { put("url", "data:image/jpeg;base64,$image") })
                            },
                        )
                    }
                }
            }
        return buildJsonObject {
            put("model", model)
            put("temperature", 0)
            put("stream", false)
            if (effort.isNotBlank()) put("reasoning_effort", effort.trim())
            if (maxTokens > 0) put("max_tokens", maxTokens)
            put(
                "messages",
                buildJsonArray {
                    add(message("system", JsonPrimitive(system)))
                    add(message("user", userContent))
                },
            )
        }.toString()
    }

    /** The assistant text of a response, or null when the body has none (the caller reports the raw error). */
    fun answer(responseBody: String): String? {
        val root = EduParsers.json(responseBody) as? JsonObject ?: return null
        val message = ((root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("message") as? JsonObject
        return when (val content = message?.get("content")) {
            is JsonPrimitive -> content.content.takeIf { it.isNotBlank() }
            is JsonArray -> content.mapNotNull { (it as? JsonObject)?.get("text") as? JsonPrimitive }.joinToString("") { it.content }
            else -> null
        }
    }

    /** True when the model stopped at its output limit (`finish_reason` "length"): the course list is cut off. */
    fun truncated(responseBody: String): Boolean {
        val root = EduParsers.json(responseBody) as? JsonObject ?: return false
        val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return false
        return (choice["finish_reason"] as? JsonPrimitive)?.content == "length"
    }

    /** A short human-readable reason from an error body (`{"error":{"message":…}}`), falling back to the raw text. */
    fun errorMessage(body: String): String {
        val root = EduParsers.json(body) as? JsonObject
        val error = root?.get("error")
        val text = ((error as? JsonObject)?.get("message") as? JsonPrimitive)?.content ?: (error as? JsonPrimitive)?.content ?: body
        return text.take(MAX_ERROR_CHARS)
    }

    private const val MAX_ERROR_CHARS = 200

    private fun message(
        role: String,
        content: JsonElement,
    ) = buildJsonObject {
        put("role", role)
        put("content", content)
    }
}
