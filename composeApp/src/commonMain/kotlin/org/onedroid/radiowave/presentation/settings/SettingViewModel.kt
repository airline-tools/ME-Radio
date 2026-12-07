package org.onedroid.radiowave.presentation.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import org.onedroid.radiowave.app.utils.AppPreferences
import org.onedroid.radiowave.app.speech.SpeechEngineManager

class SettingViewModel(
    private val appPreferences: AppPreferences,
    private val speechEngineManager: SpeechEngineManager,
) : ViewModel() {

    var isSpeechEngineDialog by mutableStateOf(false)
        private set
    var speechEngineInstalled by mutableStateOf(speechEngineManager.isInstalled())
        private set
    var isSpeechEngineDownloading by mutableStateOf(false)
        private set
    var speechEngineProgress by mutableStateOf(0f)
        private set
    var speechEngineError by mutableStateOf<String?>(null)
        private set
    var newsSpeechVoice by mutableStateOf(appPreferences.getNewsSpeechVoiceSync())
        private set

    fun speechEngineDialogToggle() {
        isSpeechEngineDialog = !isSpeechEngineDialog
        speechEngineError = null
    }

    fun installSpeechEngine() {
        if (isSpeechEngineDownloading || speechEngineInstalled) return
        viewModelScope.launch {
            isSpeechEngineDownloading = true
            speechEngineProgress = 0f
            speechEngineError = null
            try {
                speechEngineManager.install { progress ->
                    speechEngineProgress = progress.coerceIn(0f, 1f)
                }
                speechEngineInstalled = speechEngineManager.isInstalled()
                if (!speechEngineInstalled) speechEngineError = "لم يكتمل تثبيت محرك الصوت"
            } catch (error: Throwable) {
                speechEngineError = error.message ?: "تعذر تنزيل محرك الصوت"
            } finally {
                isSpeechEngineDownloading = false
            }
        }
    }

    fun deleteSpeechEngine() {
        if (isSpeechEngineDownloading) return
        speechEngineManager.delete()
        speechEngineInstalled = false
        newsSpeechVoice = "nf2"
        viewModelScope.launch { appPreferences.changeNewsSpeechVoice("nf2") }
    }

    fun changeNewsSpeechVoice(value: String) {
        val safeValue = if (value == "nm2") "nm2" else "nf2"
        if (newsSpeechVoice == safeValue) return
        newsSpeechVoice = safeValue
        viewModelScope.launch { appPreferences.changeNewsSpeechVoice(safeValue) }
    }
}
