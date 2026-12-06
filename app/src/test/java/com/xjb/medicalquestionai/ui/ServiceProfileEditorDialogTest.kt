package com.xjb.medicalquestionai.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.xjb.medicalquestionai.data.ServiceProfile
import com.xjb.medicalquestionai.ui.components.ServiceProfileEditorDialog
import com.xjb.medicalquestionai.ui.theme.MedicalQuestionAiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w390dp-h844dp-xxhdpi", shadows = [AuditKeyStore::class])
class ServiceProfileEditorDialogTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun providerChip(label: String) =
        compose.onNode(hasText(label) and isSelectable())

    @Test
    fun newProfileDialogAllowsSwitchingProvidersWithoutResetting() {
        compose.setContent {
            CompositionLocalProvider(LocalContext provides AuditContext(compose.activity)) {
                MedicalQuestionAiTheme(darkTheme = false) {
                    ServiceProfileEditorDialog(
                        initialProfile = null,
                        isTesting = false,
                        onTestConnection = { _, _, _, _, _, _ -> },
                        onSave = { _, _, _ -> },
                        onDismiss = {}
                    )
                }
            }
        }
        compose.waitForIdle()

        providerChip("OpenAI").performScrollTo().assertIsDisplayed().assertIsSelected()

        providerChip("Google Gemini").performScrollTo().performClick()
        compose.waitForIdle()
        providerChip("Google Gemini").performScrollTo().assertIsSelected()
        compose.onNodeWithText("https://generativelanguage.googleapis.com/v1beta/openai").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("gemini-2.5-flash").performScrollTo().assertIsDisplayed()

        providerChip("OpenRouter").performScrollTo().performClick()
        compose.waitForIdle()
        providerChip("OpenRouter").performScrollTo().assertIsSelected()
        compose.onNodeWithText("https://openrouter.ai/api/v1").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("google/gemini-2.5-flash").performScrollTo().assertIsDisplayed()

        providerChip("阿里百炼 / 通义千问").performScrollTo().performClick()
        compose.waitForIdle()
        providerChip("阿里百炼 / 通义千问").performScrollTo().assertIsSelected()
        compose.onNodeWithText("https://dashscope.aliyuncs.com/compatible-mode/v1").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("qwen-vl-max").performScrollTo().assertIsDisplayed()

        providerChip("自定义 OpenAI 兼容").performScrollTo().performClick()
        compose.waitForIdle()
        providerChip("自定义 OpenAI 兼容").performScrollTo().assertIsSelected()
        compose.onNode(hasText("https://") and hasSetTextAction()).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun newProfileDialogRetainsTypedFieldsAndSavesSelectedProvider() {
        var savedProfile: ServiceProfile? = null
        var savedKey: String? = null

        compose.setContent {
            CompositionLocalProvider(LocalContext provides AuditContext(compose.activity)) {
                MedicalQuestionAiTheme(darkTheme = false) {
                    ServiceProfileEditorDialog(
                        initialProfile = null,
                        isTesting = false,
                        onTestConnection = { _, _, _, _, _, _ -> },
                        onSave = { profile, newKey, _ ->
                            savedProfile = profile
                            savedKey = newKey
                        },
                        onDismiss = {}
                    )
                }
            }
        }
        compose.waitForIdle()

        providerChip("Google Gemini").performScrollTo().performClick()
        compose.waitForIdle()

        compose.onNodeWithText("API Key").performScrollTo().performTextInput("Bearer AIzaTestKey123456")
        compose.waitForIdle()

        // Ensure typing into API Key did not reset the chosen provider back to OpenAI.
        providerChip("Google Gemini").assertIsSelected()

        compose.onNodeWithText("保存配置").assertIsDisplayed().performClick()
        compose.waitForIdle()

        assertNotNull(savedProfile)
        assertEquals("gemini", savedProfile!!.presetId)
        assertEquals("Google Gemini", savedProfile!!.name)
        assertEquals("https://generativelanguage.googleapis.com/v1beta/openai", savedProfile!!.baseUrl)
        assertEquals("gemini-2.5-flash", savedProfile!!.model)
        assertEquals("Bearer AIzaTestKey123456", savedKey)
    }
}
