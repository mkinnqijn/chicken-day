package com.nevoit.cresto.feature.recognition

import com.nevoit.cresto.data.utils.EventResponse
import com.nevoit.cresto.feature.settings.util.SettingsManager

class AiTodoExtractor {
    private val extractor = JvmAiTodoExtractor(object : AiTodoExtractorSettings {
        override val aiApiKey get() = SettingsManager.aiApiKey
        override val aiApiUrl get() = SettingsManager.aiApiUrl
        override val aiTextModel get() = SettingsManager.aiTextModel
        override val aiMultimodalModel get() = SettingsManager.aiMultimodalModel
    })

    suspend fun extractFromText(
        prompt: String,
        availableGroups: List<String> = emptyList()
    ): EventResponse = extractor.extractFromText(prompt, availableGroups)

    suspend fun extractFromImage(
        imageDataUrl: String,
        prompt: String = "请提取图片中的待办事项",
        availableGroups: List<String> = emptyList()
    ): EventResponse = extractor.extractFromImage(imageDataUrl, prompt, availableGroups)
}
