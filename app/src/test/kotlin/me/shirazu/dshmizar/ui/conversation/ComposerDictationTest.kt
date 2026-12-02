package me.shirazu.dshmizar.ui.conversation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposerDictationTest {
    @Test
    fun `a language is ready only when an on-device model is available now`() {
        assertTrue(
            ComposerDictation.supportsLanguage(
                requestedLanguage = "zh-CN",
                installed = listOf("zh-Hans-CN"),
                pending = emptyList(),
                supported = emptyList(),
            ),
        )
        assertTrue(
            ComposerDictation.supportsLanguage(
                requestedLanguage = "en-US",
                installed = emptyList(),
                pending = listOf("zh-Hans-CN"),
                supported = listOf("en-US", "zh-Hans-CN"),
            ),
        )
    }

    @Test
    fun `downloadable and unsupported languages stay on the IME path`() {
        assertFalse(
            ComposerDictation.supportsLanguage(
                requestedLanguage = "zh-CN",
                installed = listOf("en-US"),
                pending = listOf("zh-Hans-CN"),
                supported = listOf("en-US", "zh-Hans-CN"),
            ),
        )
        assertFalse(
            ComposerDictation.supportsLanguage(
                requestedLanguage = "fr-FR",
                installed = listOf("en-US"),
                pending = emptyList(),
                supported = listOf("en-US", "zh-Hans-CN"),
            ),
        )
    }
}
