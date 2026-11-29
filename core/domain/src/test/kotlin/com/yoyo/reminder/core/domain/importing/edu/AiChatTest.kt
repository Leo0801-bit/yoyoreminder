package com.yoyo.reminder.core.domain.importing.edu

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AiChatTest {
    @Test
    fun endpoints() {
        assertEquals("https://api.example.com/v1/chat/completions", AiChat.endpoint(" https://api.example.com/v1/ "))
        assertEquals("https://h/v1/chat/completions", AiChat.endpoint("https://h/v1/chat/completions"))
        assertTrue(AiConfig("u", "m", "k").complete)
        assertFalse(AiConfig("u", "m", " ").complete)
    }

    @Test
    fun `text and image request bodies`() {
        val text = Json.parseToJsonElement(AiChat.requestBody("m1", "sys", "hello")) as JsonObject
        assertEquals("m1", (text["model"] as JsonPrimitive).content)
        val msgs = text["messages"] as JsonArray
        assertEquals("sys", ((msgs[0] as JsonObject)["content"] as JsonPrimitive).content)
        assertEquals("hello", ((msgs[1] as JsonObject)["content"] as JsonPrimitive).content)

        val image = Json.parseToJsonElement(AiChat.requestBody("m2", "sys", "看图", listOf("QUJD"))) as JsonObject
        val parts = ((image["messages"] as JsonArray)[1] as JsonObject)["content"] as JsonArray
        assertEquals(2, parts.size)
        assertTrue(parts[1].toString().contains("data:image/jpeg;base64,QUJD"))
        assertNull(image["reasoning_effort"])

        val pages = Json.parseToJsonElement(AiChat.requestBody("m3", "sys", "PDF", listOf("AQ", "Ag"), effort = "low")) as JsonObject
        assertEquals(3, (((pages["messages"] as JsonArray)[1] as JsonObject)["content"] as JsonArray).size)
        assertEquals("low", (pages["reasoning_effort"] as JsonPrimitive).content)
    }

    @Test
    fun `answers and errors`() {
        assertEquals("{\"courses\":[]}", AiChat.answer("""{"choices":[{"message":{"role":"assistant","content":"{\"courses\":[]}"}}]}"""))
        assertEquals("ab", AiChat.answer("""{"choices":[{"message":{"content":[{"type":"text","text":"a"},{"text":"b"}]}}]}"""))
        assertNull(AiChat.answer("""{"choices":[]}"""))
        assertNull(AiChat.answer("""{"choices":[{"message":{"content":" "}}]}"""))
        assertNull(AiChat.answer("not json"))
        assertEquals("Invalid API key", AiChat.errorMessage("""{"error":{"message":"Invalid API key","type":"auth"}}"""))
        assertEquals("quota", AiChat.errorMessage("""{"error":"quota"}"""))
        assertEquals("Bad Gateway", AiChat.errorMessage("Bad Gateway"))
    }
}
