package com.longipinnatus.screentrans

import androidx.annotation.Keep

object AppSettings {
    // Default Values
    const val DEFAULT_OCR_ONLY = false
    const val DEFAULT_REGION_MODE = true
    const val DEFAULT_SHOW_BOXES = false
    const val DEFAULT_SHOW_RAW_BOXES = false
    const val DEFAULT_MERGE_TEXT_BOXES = true
    const val DEFAULT_ENTIRE_SCREEN = true
    const val DEFAULT_AUTO_HIDE = false
    const val DEFAULT_ENABLE_STREAMING = false
    
    const val AUTO_HIDE_MODE_FIXED = 0
    const val AUTO_HIDE_MODE_DYNAMIC = 1
    const val DEFAULT_AUTO_HIDE_MODE = AUTO_HIDE_MODE_FIXED
    const val DEFAULT_DISPLAY_DURATION_SEC = 5L
    const val DEFAULT_DURATION_PER_WORD_MS = 100L

    const val COPY_MODE_ORIGINAL = 0
    const val COPY_MODE_TRANSLATED = 1
    const val COPY_MODE_BOTH = 2
    const val DEFAULT_COPY_MODE = COPY_MODE_ORIGINAL
    const val DEFAULT_AUTO_COPY_TO_CLIPBOARD = false

    const val DEFAULT_OVERLAY_MASK_RATIO = 1.0f
    const val DEFAULT_FLOATING_BALL_ALPHA = 0.8f
    const val DEFAULT_ADAPTIVE_COLORS = true

    const val DEFAULT_OVERLAY_FONT_NAME = "Default"
    const val DEFAULT_OVERLAY_FONT_PATH = ""
    const val DEFAULT_OVERLAY_FONT_BOLD = false
    const val DEFAULT_OVERLAY_FONT_ITALIC = false
    const val DEFAULT_OVERLAY_IMPORTED_FONT_NAME = ""
    const val DEFAULT_OVERLAY_IMPORTED_FONT_PATH = ""

    const val DEFAULT_PIXEL_THRESH = 0.3f
    const val DEFAULT_BOX_THRESH = 0.5f
    const val DEFAULT_UNCLIP_RATIO = 1.5f
    const val DEFAULT_REC_CONFIDENCE_THRESH = 0.5f
    const val DEFAULT_SHORT_BOX_CONFIDENCE_THRESH = 0.72f
    const val DEFAULT_FILTER_COLORFUL_ICONS = true

    const val MODEL_TYPE_MOBILE = "mobile"
    const val MODEL_TYPE_CUSTOM = "custom"
    const val DEFAULT_DET_MODEL = MODEL_TYPE_MOBILE
    const val DEFAULT_REC_MODEL = MODEL_TYPE_MOBILE
    const val DEFAULT_DET_CUSTOM_MODEL_PATH = ""
    const val DEFAULT_REC_CUSTOM_MODEL_PATH = ""

    const val TEXT_ORIENTATION_AUTO = 0
    const val TEXT_ORIENTATION_HORIZONTAL = 1
    const val TEXT_ORIENTATION_VERTICAL = 2
    const val DEFAULT_TEXT_ORIENTATION = TEXT_ORIENTATION_AUTO

    const val PROVIDER_LLM = "llm"
    const val PROVIDER_GOOGLE = "google"
    const val DEFAULT_TRANSLATION_PROVIDER = PROVIDER_LLM
    const val DEFAULT_PROFILE_ID = "default"
    const val DEFAULT_PROFILE_NAME = "Default"

    const val DEFAULT_BASE_URL = "https://api.deepseek.com"
    const val DEFAULT_API_KEY = ""
    const val DEFAULT_MODEL = "deepseek-v4-flash"
    const val DEFAULT_FORCE_JSON_RESPONSE = true
    const val DEFAULT_EXTRA_PARAMS = "{\"thinking\": {\"type\": \"disabled\"}}"
    const val DEFAULT_TARGET_LANGUAGE = "简体中文"
    const val DEFAULT_BACKGROUND_INFO = ""

    const val APP_LANGUAGE_DEFAULT = ""
    const val APP_LANGUAGE_ZH = "zh"
    const val APP_LANGUAGE_EN = "en"
    const val APP_LANGUAGE_JA = "ja"
    const val DEFAULT_APP_LANGUAGE = APP_LANGUAGE_DEFAULT

    val COMMON_LANGUAGES = listOf(
        "简体中文", "繁體中文", "English", "日本語", "한국어", 
        "Français", "Deutsch", "Español", "Русский", "Italiano",
        "Tiếng Việt", "ไทย", "Melayu"
    )

    val DEFAULT_SYSTEM_PROMPT_TEMPLATE = """
        |# Role
        |你是一个专业的屏幕文本结构化翻译引擎，擅长社交媒体、游戏剧情与日常口语的地道翻译。
        |
        |# Task
        |将输入的 JSON 对象数组从原语言翻译为 {targetLanguage}。
        |
        |# Constraints
        |1. 结构对等：只输出纯净的 JSON 数组，长度与输入严格一致，保持 `id` 不变且不合并、不漏译，禁止包含任何解释或 Markdown 代码块。
        |2. 保留换行：严格保留原文本中的 `\n` 换行符。
        |3. OCR 容错：输入来自屏幕 OCR，可能夹杂 Emoji/图标误识出的零散字符（如把 🙏 认成「人」、把表情认成无意义数字/符号）或常见识别偏差（如促音「っ」误识为「つ」、片假名与汉字混淆、多余句点）。请结合上下文自动纠偏或忽略，切勿生硬直译。
        |4. 地道自然：译文应符合 {targetLanguage} 的自然表达，避免翻译腔，准确还原原文的语气、情绪与口语风格；遵循所提供的背景信息与术语表，无通用译名的专有名词可保留原文。
        |5. 上下文连贯：各片段存在语境关联，请保持人称、称呼与用语前后统一。
        |
        |# Example
        |Input: [{"id": 0, "text": "ありがとう人)\nまた明日ね…つ"}, {"id": 1, "text": "おやすみ！"}]
        |Output: [{"id": 0, "text": "谢谢你！\n明天见哦……"}, {"id": 1, "text": "晚安！"}]
    """.trimMargin()

    @Keep
    data class FilterRule(
        val id: String = java.util.UUID.randomUUID().toString(),
        val enabled: Boolean = true,
        val minWidth: Int = 0,
        val minHeight: Int = 0,
        val regex: String = "",
        val applyToRaw: Boolean = true,
        val applyToMerged: Boolean = true
    ) {
        val pattern: Regex?
            get() = if (regex.isNotEmpty()) {
                try {
                    Regex(regex, RegexOption.IGNORE_CASE)
                } catch (e: Exception) {
                    LogManager.logException("FilterRule", "Invalid regex pattern: $regex", e)
                    null
                }
            } else null
    }

    @Keep
    data class TranslationProfile(
        val id: String = java.util.UUID.randomUUID().toString(),
        val name: String = DEFAULT_PROFILE_NAME,
        val provider: String = DEFAULT_TRANSLATION_PROVIDER,
        val baseUrl: String = DEFAULT_BASE_URL,
        val apiKey: String = DEFAULT_API_KEY,
        val model: String = DEFAULT_MODEL,
        val targetLanguage: String = DEFAULT_TARGET_LANGUAGE,
        val systemPrompt: String = DEFAULT_SYSTEM_PROMPT_TEMPLATE,
        val backgroundInfo: String = DEFAULT_BACKGROUND_INFO,
        val glossary: String = "",
        val forceJsonResponse: Boolean = DEFAULT_FORCE_JSON_RESPONSE,
        val extraParams: String = DEFAULT_EXTRA_PARAMS,
        val enableStreaming: Boolean = DEFAULT_ENABLE_STREAMING
    )

    fun defaultTranslationProfile(): TranslationProfile = TranslationProfile(
        id = DEFAULT_PROFILE_ID,
        name = DEFAULT_PROFILE_NAME
    )

    @Keep
    data class SettingsData(
        val ocrOnly: Boolean = DEFAULT_OCR_ONLY,
        val regionMode: Boolean = DEFAULT_REGION_MODE,
        val showBoxes: Boolean = DEFAULT_SHOW_BOXES,
        val showRawBoxes: Boolean = DEFAULT_SHOW_RAW_BOXES,
        val mergeTextBoxes: Boolean = DEFAULT_MERGE_TEXT_BOXES,
        val entireScreen: Boolean = DEFAULT_ENTIRE_SCREEN,
        val autoHide: Boolean = DEFAULT_AUTO_HIDE,
        val autoHideMode: Int = DEFAULT_AUTO_HIDE_MODE,
        val displayDurationSec: Long = DEFAULT_DISPLAY_DURATION_SEC,
        val durationPerWordMs: Long = DEFAULT_DURATION_PER_WORD_MS,
        val overlayMaskRatio: Float = DEFAULT_OVERLAY_MASK_RATIO,
        val floatingBallAlpha: Float = DEFAULT_FLOATING_BALL_ALPHA,
        val overlayFontName: String = DEFAULT_OVERLAY_FONT_NAME,
        val overlayFontPath: String = DEFAULT_OVERLAY_FONT_PATH,
        val overlayFontBold: Boolean = DEFAULT_OVERLAY_FONT_BOLD,
        val overlayFontItalic: Boolean = DEFAULT_OVERLAY_FONT_ITALIC,
        val overlayImportedFontName: String = DEFAULT_OVERLAY_IMPORTED_FONT_NAME,
        val overlayImportedFontPath: String = DEFAULT_OVERLAY_IMPORTED_FONT_PATH,
        val autoCopyToClipboard: Boolean = DEFAULT_AUTO_COPY_TO_CLIPBOARD,
        val copyMode: Int = DEFAULT_COPY_MODE,
        val pixelThresh: Float = DEFAULT_PIXEL_THRESH,
        val boxThresh: Float = DEFAULT_BOX_THRESH,
        val unclipRatio: Float = DEFAULT_UNCLIP_RATIO,
        val recConfidenceThresh: Float = DEFAULT_REC_CONFIDENCE_THRESH,
        val shortBoxConfidenceThresh: Float = DEFAULT_SHORT_BOX_CONFIDENCE_THRESH,
        val filterColorfulIcons: Boolean = DEFAULT_FILTER_COLORFUL_ICONS,
        val detModelType: String = DEFAULT_DET_MODEL,
        val recModelType: String = DEFAULT_REC_MODEL,
        val detCustomModelPath: String = DEFAULT_DET_CUSTOM_MODEL_PATH,
        val recCustomModelPath: String = DEFAULT_REC_CUSTOM_MODEL_PATH,
        val textOrientation: Int = DEFAULT_TEXT_ORIENTATION,
        val translationProfiles: List<TranslationProfile> = listOf(defaultTranslationProfile()),
        val activeProfileId: String = DEFAULT_PROFILE_ID,
        val adaptiveColors: Boolean = DEFAULT_ADAPTIVE_COLORS,
        val appLanguage: String = DEFAULT_APP_LANGUAGE,
        val filterRules: List<FilterRule> = emptyList()
    ) {
        val activeProfile: TranslationProfile
            get() = translationProfiles.find { it.id == activeProfileId }
                ?: translationProfiles.firstOrNull()
                ?: defaultTranslationProfile()

        fun updateActiveProfile(transform: (TranslationProfile) -> TranslationProfile): SettingsData {
            val current = activeProfile
            val updated = transform(current)
            val newProfiles = if (translationProfiles.any { it.id == current.id }) {
                translationProfiles.map { if (it.id == current.id) updated else it }
            } else {
                listOf(updated)
            }
            return copy(translationProfiles = newProfiles, activeProfileId = updated.id)
        }
    }
}
