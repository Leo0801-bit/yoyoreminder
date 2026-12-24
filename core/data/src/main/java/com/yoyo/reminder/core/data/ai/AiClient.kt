package com.yoyo.reminder.core.data.ai

import com.yoyo.reminder.core.domain.importing.edu.AiChat
import com.yoyo.reminder.core.domain.importing.edu.AiConfig
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** A failure the import pages show as is (network, auth, quota, empty answer). */
class AiException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Calls the AI chat endpoint (built-in DeepSeek or the user's OpenAI-compatible service) for timetable
 * recognition. Only what the user chose to recognise is sent (page text, a file, pasted text or pictures).
 */
class AiClient(private val io: CoroutineDispatcher) {
    suspend fun chat(
        config: AiConfig,
        system: String,
        user: String,
        imagesJpegBase64: List<String> = emptyList(),
    ): String =
        withContext(io) {
            if (!config.complete) throw AiException("AI 服务未配置：请在「AI 识别设置」里填写接口地址、模型和 API Key")
            // A whole semester as JSON can pass the 4096-token default of many services and get cut off mid-list, so ask
            // for more; a service that rejects the value is asked again with its own default.
            try {
                post(config, system, user, imagesJpegBase64, MAX_OUTPUT_TOKENS)
            } catch (e: TokenLimitRejected) {
                post(config, system, user, imagesJpegBase64, 0)
            }
        }

    /** Sends a pre-built OpenAI-compatible chat request (e.g. with tool schemas) and returns the raw JSON response body. */
    suspend fun rawChat(
        config: AiConfig,
        requestBodyJson: String,
    ): String =
        withContext(io) {
            if (!config.complete) throw AiException("AI 服务未配置：请在「AI 识别设置」里填写接口地址、模型和 API Key")
            postRaw(config, requestBodyJson.toByteArray(Charsets.UTF_8), maxTokens = 0)
        }

    private class TokenLimitRejected : Exception()

    private fun post(
        config: AiConfig,
        system: String,
        user: String,
        imagesJpegBase64: List<String>,
        maxTokens: Int,
    ): String {
        val body = AiChat.requestBody(config.model.trim(), system, user, imagesJpegBase64, config.effort, maxTokens).toByteArray(Charsets.UTF_8)
        val text = postRaw(config, body, maxTokens)
        return AiChat.answer(text) ?: throw AiException("AI 服务没有返回内容，请稍后重试")
    }

    private fun postRaw(
        config: AiConfig,
        body: ByteArray,
        maxTokens: Int,
    ): String {
        val conn =
            try {
                URL(AiChat.endpoint(config.baseUrl)).openConnection() as HttpURLConnection
            } catch (e: IOException) {
                throw AiException("接口地址无效：${e.message}", e)
            }
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = CONNECT_TIMEOUT_MS
            conn.readTimeout = READ_TIMEOUT_MS
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            // Built-in service: this bearer is the PocketBase token, so the proxy can tell who is asking
            // (no token = not signed in = 401). Own service: it is the provider key. Never send an empty one.
            if (config.apiKey.isNotBlank()) {
                conn.setRequestProperty("Authorization", "Bearer ${config.apiKey.trim()}")
            }
            conn.outputStream.use { it.write(body) }
            val code = conn.responseCode
            val stream = if (code in HTTP_OK) conn.inputStream else conn.errorStream
            val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
            if (code == HTTP_BAD_REQUEST && maxTokens > 0 && text.contains("token", ignoreCase = true)) throw TokenLimitRejected()
            if (code !in HTTP_OK) throw AiException("AI 服务返回 $code：${AiChat.errorMessage(text)}")
            if (AiChat.truncated(text)) throw AiException("AI 的回答超出长度上限被截断，课程会缺失。请分页截图或只导出课表部分后重试，或在「AI 识别设置」换用输出上限更大的模型")
            return text
        } catch (e: IOException) {
            throw AiException("连接 AI 服务失败：${e.message ?: e.javaClass.simpleName}", e)
        } finally {
            conn.disconnect()
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 180_000
        val HTTP_OK = 200..299
        const val HTTP_BAD_REQUEST = 400
        const val MAX_OUTPUT_TOKENS = 8192
    }
}
