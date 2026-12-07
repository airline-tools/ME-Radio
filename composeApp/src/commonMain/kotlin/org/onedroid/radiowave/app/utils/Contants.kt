package org.onedroid.radiowave.app.utils

sealed class WindowSize {
    data object Compact : WindowSize()
    data object Medium : WindowSize()
    data object Expanded : WindowSize()
}

data class WindowSizes(
    val isExpandedScreen: Boolean,
    val isMediumScreen: Boolean,
    val isCompactScreen: Boolean
)

const val DATA_STORE_FILE_NAME = "setting.preferences_pb"
const val SEARCH_TRIGGER_CHAR = 3
const val MAX_RADIO_TO_FETCH = 99
const val FORTY_EIGHT_HOURS_IN_MILLIS = 48 * 60 * 60 * 1000L
