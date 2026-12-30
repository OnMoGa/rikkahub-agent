package me.rerere.rikkahub.ui.pages.translator

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.rerere.rikkahub.data.ai.TranslationHandler
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.SettingsStore
import java.util.Locale

private const val TAG = "TranslatorVM"

/**
 * 将持久化的 BCP-47 标签解析为 Locale (#2)。无效/空标签回退到默认简体中文,
 * 与 [me.rerere.rikkahub.data.datastore.DEFAULT_TRANSLATION_TARGET_LANGUAGE] 一致。
 */
internal fun translationTargetLocale(tag: String): Locale =
    Locale.forLanguageTag(tag).takeIf { it.language.isNotEmpty() } ?: Locale.SIMPLIFIED_CHINESE

class TranslatorVM(
    private val settingsStore: SettingsStore,
    private val translationHandler: TranslationHandler,
) : ViewModel() {
    val settings: StateFlow<Settings> = settingsStore.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Lazily, Settings.dummy())

    // 翻译状态
    private val _translating = MutableStateFlow(false)
    val translating: StateFlow<Boolean> = _translating

    // 输入文本
    private val _inputText = MutableStateFlow("")
    val inputText: StateFlow<String> = _inputText

    // 翻译结果
    private val _translatedText = MutableStateFlow("")
    val translatedText: StateFlow<String> = _translatedText

    // 翻译目标语言:初始为旧的硬编码默认值,真实设置到达后在 init 中应用持久化的默认语言 (#2)
    private val _targetLanguage = MutableStateFlow(Locale.SIMPLIFIED_CHINESE)
    val targetLanguage: StateFlow<Locale> = _targetLanguage

    // 本次会话中用户是否已手动选择语言,防止持久化默认值覆盖用户的选择
    private var languagePickedByUser = false

    init {
        viewModelScope.launch {
            // settingsFlow 先发射 dummy 占位,等真实设置到达后应用持久化的默认目标语言
            settings.filter { !it.init }
                .first()
                .let { persisted ->
                    if (!languagePickedByUser) {
                        _targetLanguage.value =
                            translationTargetLocale(persisted.translationTargetLanguage)
                    }
                }
        }
    }

    // 错误流
    val errorFlow = MutableSharedFlow<Throwable>()

    // 当前任务
    private var currentJob: Job? = null

    fun updateSettings(settings: Settings) {
        viewModelScope.launch {
            settingsStore.update(settings)
        }
    }

    fun updateInputText(text: String) {
        _inputText.value = text
    }

    fun updateTargetLanguage(language: Locale) {
        languagePickedByUser = true
        _targetLanguage.value = language
        // 持久化选择 (#2),下次打开翻译页面时作为默认语言
        updateSettings(settings.value.copy(translationTargetLanguage = language.toLanguageTag()))
    }

    fun translate() {
        val inputText = _inputText.value
        if (inputText.isBlank()) return

        // 取消当前任务
        currentJob?.cancel()

        // 设置翻译中状态
        _translating.value = true
        _translatedText.value = ""

        currentJob = viewModelScope.launch {
            runCatching {
                translationHandler.translateText(
                    settings = settings.value,
                    sourceText = inputText,
                    targetLanguage = targetLanguage.value
                ) { translatedText ->
                    // Update translation in real-time
                    _translatedText.value = translatedText
                }.collect { /* Final translation already handled in onStreamUpdate */ }
            }.onFailure {
                it.printStackTrace()
                errorFlow.emit(it)
            }

            _translating.value = false
        }
    }

    fun cancelTranslation() {
        currentJob?.cancel()
        _translating.value = false
    }
}
