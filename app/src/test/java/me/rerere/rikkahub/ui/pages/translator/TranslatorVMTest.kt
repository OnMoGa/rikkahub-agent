package me.rerere.rikkahub.ui.pages.translator

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/**
 * Coverage for [translationTargetLocale], the pure tag->Locale decode backing the
 * persisted translation target language (#2). The VM itself needs a real Android
 * Context to construct, so this pins the extracted function directly, same pattern
 * as [me.rerere.rikkahub.ui.pages.imggen.ImgGenVMTest].
 */
class TranslatorVMTest {

    /**
     * Mirrors the private `Locales` list in TranslatorPage.kt: the picker only ever
     * writes these tags, and `getLanguageDisplayName` compares Locale equality against
     * the same constants, so a tag that does not round-trip would render the wrong
     * display name.
     */
    @Test
    fun `every selectable locale survives a language-tag round-trip`() {
        val locales = listOf(
            Locale.SIMPLIFIED_CHINESE,
            Locale.ENGLISH,
            Locale.TRADITIONAL_CHINESE,
            Locale.JAPANESE,
            Locale.KOREAN,
            Locale.FRENCH,
            Locale.GERMAN,
            Locale.ITALIAN,
            Locale.forLanguageTag("es-ES"),
            Locale.forLanguageTag("ar"),
            Locale.forLanguageTag("fa"),
            Locale.forLanguageTag("ur"),
        )
        locales.forEach { locale ->
            assertEquals(locale, translationTargetLocale(locale.toLanguageTag()))
        }
    }

    @Test
    fun `the default tag decodes to Simplified Chinese, the pre-persistence default`() {
        assertEquals(
            Locale.SIMPLIFIED_CHINESE,
            translationTargetLocale(
                me.rerere.rikkahub.data.datastore.DEFAULT_TRANSLATION_TARGET_LANGUAGE
            ),
        )
    }

    @Test
    fun `an empty or malformed tag falls back to Simplified Chinese`() {
        assertEquals(Locale.SIMPLIFIED_CHINESE, translationTargetLocale(""))
        assertEquals(Locale.SIMPLIFIED_CHINESE, translationTargetLocale("not a tag"))
    }
}