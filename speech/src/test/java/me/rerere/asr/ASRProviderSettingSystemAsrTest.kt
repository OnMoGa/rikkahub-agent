package me.rerere.asr

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ASRProviderSettingSystemAsrTest {
    @Test
    fun system_defaults_need_no_credentials() {
        val setting = ASRProviderSetting.SystemAsr()

        assertEquals("System ASR", setting.name)
        assertEquals(true, setting.useOnDevice)
        assertEquals("", setting.language)
    }

    @Test
    fun system_is_registered_in_provider_types() {
        assertTrue(ASRProviderSetting.Types.contains(ASRProviderSetting.SystemAsr::class))
    }

    @Test
    fun system_serialization_round_trip_preserves_fields() {
        val original = ASRProviderSetting.SystemAsr(useOnDevice = false, language = "zh-CN")
        val json = Json.encodeToString<ASRProviderSetting>(original)

        assertTrue(json.contains("\"system_asr\""))
        val decoded = Json.decodeFromString<ASRProviderSetting>(json) as ASRProviderSetting.SystemAsr
        assertEquals(original.id, decoded.id)
        assertEquals(original.name, decoded.name)
        assertEquals(false, decoded.useOnDevice)
        assertEquals("zh-CN", decoded.language)
    }

    @Test
    fun system_persisted_legacy_shape_uses_defaults() {
        // A previously persisted System provider without the newer fields keeps defaults.
        val old = Json.decodeFromString<ASRProviderSetting>("""{"type":"system_asr"}""") as ASRProviderSetting.SystemAsr
        assertEquals("System ASR", old.name)
        assertEquals(true, old.useOnDevice)
        assertEquals("", old.language)
    }

    @Test
    fun system_copy_provider_preserves_extra_fields() {
        val original = ASRProviderSetting.SystemAsr(useOnDevice = false, language = "en-US")
        val copied = original.copyProvider(name = "renamed")

        assertTrue(copied is ASRProviderSetting.SystemAsr)
        val system = copied as ASRProviderSetting.SystemAsr
        assertEquals("renamed", system.name)
        assertEquals(original.id, system.id)
        assertEquals(false, system.useOnDevice)
        assertEquals("en-US", system.language)
    }
}