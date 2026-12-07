package org.onedroid.radiowave.app.speech

/**
 * Manages the optional offline Arabic speech engine package.
 * Model and runtime files live only in the app's private files directory.
 */
expect class SpeechEngineManager(context: Any) {
    fun isInstalled(): Boolean
    fun engineRootPath(): String
    fun runtimePath(): String?
    suspend fun install(onProgress: (Float) -> Unit)
    fun delete()
}
