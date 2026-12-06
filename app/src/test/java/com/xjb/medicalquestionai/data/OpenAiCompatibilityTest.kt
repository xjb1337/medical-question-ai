package com.xjb.medicalquestionai.data

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.medicalquestionai.SettingsCoordinator
import com.xjb.medicalquestionai.ui.AuditKeyStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], shadows = [AuditKeyStore::class])
class OpenAiCompatibilityTest {

    @Test
    fun baseUrlNormalizationStripsAccidentalEndpointSuffixes() {
        assertEquals(
            "https://api.openai.com/v1",
            SettingsRepository.normalizeBaseUrl(" https://api.openai.com/v1/chat/completions/ ")
        )
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/openai",
            SettingsRepository.normalizeBaseUrl("https://generativelanguage.googleapis.com/v1beta/openai/models")
        )
        assertNull(SettingsRepository.validateBaseUrl("https://api.openai.com/v1/chat/completions"))
        assertNotNull(SettingsRepository.validateBaseUrl("https://api.openai.com/v1 with space"))
    }

    @Test
    fun apiKeySanitizationAndValidationPreventsInvalidHeaders() {
        assertEquals("sk-abc123", SecureKeyStore.sanitizeApiKey("  sk-abc\n123\u200B  "))
        assertNull(SecureKeyStore.validateApiKey("  sk-proj-xyz_123 \r\n"))
        assertNotNull(SecureKeyStore.validateApiKey(""))
        assertNotNull(SecureKeyStore.validateApiKey("sk-中文密钥"))
    }

    @Test
    fun payloadAdaptsToOpenAiReasoningAndStandardModels() {
        val o4Request = ChatRequest(
            baseUrl = "https://api.openai.com/v1",
            apiKey = "sk-test",
            model = "o4-mini",
            messages = listOf(ChatMessage("system", "sys"), ChatMessage("user", "q")),
            maxTokens = 4096,
            temperature = 0.1,
            thinking = ThinkingConfig(enabled = true, effort = "low"),
            sendThinkingParam = false,
            jsonMode = true,
            reasoningProtocol = ReasoningProtocol.OPENAI_REASONING_EFFORT,
            includeStreamUsage = true
        )
        val o4Payload = buildChatPayload(o4Request, stream = true)
        assertFalse(o4Payload.has("thinking"))
        assertFalse(o4Payload.has("max_tokens"))
        assertEquals(4096, o4Payload.getInt("max_completion_tokens"))
        assertEquals("low", o4Payload.getString("reasoning_effort"))
        assertFalse(o4Payload.has("temperature"))
        assertEquals("json_object", o4Payload.getJSONObject("response_format").getString("type"))
        assertTrue(o4Payload.getJSONObject("stream_options").getBoolean("include_usage"))

        val gpt4oRequest = ChatRequest(
            baseUrl = "https://api.openai.com/v1",
            apiKey = "sk-test",
            model = "gpt-4o",
            messages = listOf(ChatMessage("user", "q")),
            maxTokens = 2048,
            temperature = 0.1,
            thinking = ThinkingConfig(enabled = false),
            sendThinkingParam = false,
            jsonMode = false,
            reasoningProtocol = ReasoningProtocol.AUTO,
            includeStreamUsage = false
        )
        val gpt4oPayload = buildChatPayload(gpt4oRequest, stream = false)
        assertEquals(2048, gpt4oPayload.getInt("max_tokens"))
        assertFalse(gpt4oPayload.has("max_completion_tokens"))
        assertFalse(gpt4oPayload.has("thinking"))
        assertFalse(gpt4oPayload.has("reasoning_effort"))
        assertEquals(0.1, gpt4oPayload.getDouble("temperature"), 0.0)
        assertFalse(gpt4oPayload.has("response_format"))
        assertFalse(gpt4oPayload.has("stream_options"))
    }

    @Test
    fun chatOnceAutomaticallyDowngradesIncompatibleParametersOnHttp400() = runBlocking {
        val payloads = mutableListOf<JSONObject>()
        var attempt = 0
        val client = DeepSeekClient(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val buffer = Buffer()
            request.body!!.writeTo(buffer)
            payloads += JSONObject(buffer.readUtf8())
            attempt++
            if (attempt == 1) {
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(400).message("Bad Request")
                    .body("""{"error":{"message":"Unsupported parameter: response_format json_object is not supported"}}""".toResponseBody())
                    .build()
            } else {
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK")
                    .body("""{"choices":[{"message":{"content":"OK"},"finish_reason":"stop"}]}""".toResponseBody())
                    .build()
            }
        }.build())

        val res = client.chatOnce(
            ChatRequest(
                baseUrl = "https://gateway.example.test/v1",
                apiKey = "sk-test",
                model = "custom-model",
                messages = listOf(ChatMessage("user", "hi")),
                sendThinkingParam = false,
                jsonMode = true,
                reasoningProtocol = ReasoningProtocol.AUTO
            )
        )
        assertEquals(2, payloads.size)
        assertTrue(payloads[0].has("response_format"))
        assertFalse(payloads[1].has("response_format"))
        assertEquals("OK", res.content)
        assertEquals("stop", res.finishReason)
    }

    @Test
    fun thinkTagSplitterHandlesChunkedTagsAndResultParserStripsThinkBlocks() {
        val splitter = ThinkTagSplitter()
        val parts = listOf("<thi", "nk>推理{干扰}", "</thi", "nk>{\"status\":\"answered\"}")
        val reasoning = StringBuilder()
        val content = StringBuilder()
        parts.forEach { chunk ->
            val out = splitter.feed(chunk)
            reasoning.append(out.reasoning)
            content.append(out.content)
        }
        val flushed = splitter.flush()
        reasoning.append(flushed.reasoning)
        content.append(flushed.content)

        assertEquals("推理{干扰}", reasoning.toString())
        assertEquals("{\"status\":\"answered\"}", content.toString())

        val rawWithThink = "<think>我先用{假json}思考一下</think>\n```json\n" +
            """{"status":"answered","question_type":"short","recognized_question":"简述休克分类","question_count":1,"page_complete":true,"answer":[],"answer_text":"低血容量性、心源性、分布性、梗阻性","reasoning_steps":[{"title":"分类","detail":"按血流动力学分类"}],"key_points":["四类休克"],"pitfalls":["勿遗漏梗阻性"],"confidence":"high","warnings":[]}""" +
            "\n```"
        val parsed = AnalysisResultParser.parse(rawWithThink, QuestionDraft(questionType = QuestionType.SHORT))
        assertEquals("answered", parsed.status)
        assertEquals("低血容量性、心源性、分布性、梗阻性", parsed.answerText)
    }

    @Test
    fun streamSucceedsWithoutDoneSentinelWhenFinishReasonStopPresentAndHandlesArrayContent() = runBlocking {
        val sseBody = "data: {\"model\":\"gemini-2.5-flash\",\"choices\":[{\"delta\":{\"content\":[{\"type\":\"text\",\"text\":\"{\\\"status\\\":\\\"answered\\\"}\"}]}}]}\n\n" +
            "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5,\"total_tokens\":15}}\n\n"
        val client = DeepSeekClient(OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body(sseBody.toResponseBody())
                .build()
        }.build())

        val events = client.stream(
            ChatRequest(
                baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
                apiKey = "AIza-test",
                model = "gemini-2.5-flash",
                messages = listOf(ChatMessage("user", "hi")),
                sendThinkingParam = false,
                reasoningProtocol = ReasoningProtocol.OPENAI_REASONING_EFFORT
            )
        ).toList()

        assertTrue(events.any { it is ChatStreamEvent.ContentDelta && it.text.contains("answered") })
        assertTrue(events.any { it is ChatStreamEvent.Finished && it.finishReason == "stop" })
        assertTrue(events.any { it is ChatStreamEvent.StreamDone })
    }

    @Test
    fun streamWithoutFinishReasonAndWithoutDoneStillFails() = runBlocking {
        val sseBody = "data: {\"choices\":[{\"delta\":{\"content\":\"partial\"}}]}\n\n"
        val client = DeepSeekClient(OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body(sseBody.toResponseBody())
                .build()
        }.build())

        val events = client.stream(
            ChatRequest(
                baseUrl = "https://api.openai.com/v1",
                apiKey = "sk-test",
                model = "gpt-4o",
                messages = listOf(ChatMessage("user", "hi")),
                sendThinkingParam = false,
                reasoningProtocol = ReasoningProtocol.AUTO
            )
        ).toList()

        assertFalse(events.any { it is ChatStreamEvent.StreamDone })
        assertFalse(events.any { it is ChatStreamEvent.Finished })
    }

    @Test
    fun previewParserDoesNotAcceptUnterminatedPrimitiveAtEof() {
        val parser = PreviewJsonParser()
        val partial = "{\"status\":\"answered\",\"recognized_question\":\"测试题\",\"page_complete\":tru"
        val fields = parser.scanCompletedTopLevelFields(partial)
        assertTrue(fields.containsKey("status"))
        assertTrue(fields.containsKey("recognized_question"))
        assertFalse(fields.containsKey("page_complete"))
    }

    @Test
    fun serviceProfilesPersistSwitchAndDeleteSafely() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("app_settings", 0).edit().clear().commit()
        val repo = SettingsRepository(app, SecureKeyStore(app))

        val initial = repo.settings.value
        assertEquals(ProviderCatalog.PRESET_DEEPSEEK, initial.activeProfileId)
        assertEquals(1, initial.serviceProfiles.size)

        val openAi = ProviderCatalog.createDraftFromPreset(
            ProviderCatalog.findPreset(ProviderCatalog.PRESET_OPENAI)!!,
            uniqueId = "openai_work"
        )
        assertTrue(repo.upsertProfile(openAi, newApiKey = "sk-openai-1234", activate = true))

        val afterAdd = repo.settings.value
        assertEquals("openai_work", afterAdd.activeProfileId)
        assertEquals("https://api.openai.com/v1", afterAdd.baseUrl)
        assertEquals("gpt-4.1", afterAdd.model)
        assertTrue(afterAdd.modelSupportsImages)
        assertTrue(afterAdd.apiKeyConfigured)

        assertTrue(repo.selectProfile(ProviderCatalog.PRESET_DEEPSEEK))
        assertEquals(ProviderCatalog.PRESET_DEEPSEEK, repo.settings.value.activeProfileId)
        assertFalse(repo.settings.value.apiKeyConfigured)

        assertTrue(repo.deleteProfile("openai_work"))
        assertEquals(1, repo.settings.value.serviceProfiles.size)
        // Cannot delete the last remaining profile
        assertFalse(repo.deleteProfile(ProviderCatalog.PRESET_DEEPSEEK))
    }

    @Test
    fun imageInferenceRecognizesVisionModels() {
        assertEquals(true, ProviderCatalog.inferModelSupportsImages("gpt-4o-mini"))
        assertEquals(true, ProviderCatalog.inferModelSupportsImages("google/gemini-2.5-flash"))
        assertEquals(true, ProviderCatalog.inferModelSupportsImages("Qwen/Qwen2.5-VL-72B-Instruct"))
        assertEquals(false, ProviderCatalog.inferModelSupportsImages("deepseek-ai/DeepSeek-R1"))
        assertNull(ProviderCatalog.inferModelSupportsImages("some-proprietary-text-model"))
    }

    @Test
    fun coordinatorUpsertProfileSanitizesBearerPrefixAndNewlinesInApiKey() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("app_settings", 0).edit().clear().commit()
        val repo = SettingsRepository(app, SecureKeyStore(app))
        val coordinator = SettingsCoordinator(
            settingsRepository = repo,
            client = DeepSeekClient(OkHttpClient()),
            settings = repo.settings,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        )
        val gemini = ProviderCatalog.createDraftFromPreset(
            ProviderCatalog.findPreset(ProviderCatalog.PRESET_GEMINI)!!,
            uniqueId = "gemini_test"
        )
        var errorMsg: String? = null
        val saved = coordinator.upsertProfile(
            profile = gemini,
            newApiKey = "  Bearer AIzaTest\nKey9876  ",
            activate = true,
            onError = { errorMsg = it }
        )

        assertTrue("Expected upsertProfile to succeed, got error=$errorMsg", saved)
        assertNull(errorMsg)
        assertEquals("gemini_test", repo.settings.value.activeProfileId)
        assertEquals("AIzaTestKey9876", repo.apiKey("gemini_test"))
    }
}
