package org.onedroid.radiowave.presentation.news

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.onedroid.radiowave.app.player.PlayerRepository
import org.onedroid.radiowave.app.speech.NewsAudioController
import org.onedroid.radiowave.app.speech.NewsSpeechController
import org.onedroid.radiowave.data.news.NewsMatchesRepository
import org.onedroid.radiowave.data.news.RadioMatchItem
import org.onedroid.radiowave.data.news.RadioNewsItem
import radiowave.composeapp.generated.resources.Res

class NewsMatchesViewModel(
    private val repository: NewsMatchesRepository,
    private val playerRepository: PlayerRepository,
    private val speechController: NewsSpeechController,
    private val audioController: NewsAudioController
) : ViewModel() {
    var news by mutableStateOf<List<RadioNewsItem>>(emptyList())
        private set
    var matches by mutableStateOf<List<RadioMatchItem>>(emptyList())
        private set
    var isLoadingNews by mutableStateOf(false)
        private set
    var isLoadingMatches by mutableStateOf(false)
        private set
    var newsError by mutableStateOf<String?>(null)
        private set
    var matchesError by mutableStateOf<String?>(null)
        private set
    var selectedNewsIndex by mutableStateOf(0)
        private set
    var isReading by mutableStateOf(false)
        private set
    var isSpeechPaused by mutableStateOf(false)
        private set

    private enum class BulletinPhase { OPENING, INTRO, STORY, STINGER, OUTRO, CLOSING }
    private var phase = BulletinPhase.OPENING
    private var radioWasPlaying = false
    private var themeBytes: ByteArray? = null
    private var separatorBytes: ByteArray? = null
    private var lastSpokenCategory: String? = null

    fun refreshNews() {
        if (isLoadingNews) return
        viewModelScope.launch {
            isLoadingNews = true
            newsError = null
            try {
                val latest = repository.getNews()
                news = latest.take(30)
                selectedNewsIndex = selectedNewsIndex.coerceIn(0, (news.lastIndex).coerceAtLeast(0))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                newsError = error.message ?: "تعذر تحميل الأخبار"
            } finally {
                isLoadingNews = false
            }
        }
    }

    fun refreshMatches() {
        if (isLoadingMatches) return
        viewModelScope.launch {
            isLoadingMatches = true
            matchesError = null
            try {
                matches = repository.getMatches()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                matchesError = error.message ?: "تعذر تحميل المباريات"
            } finally {
                isLoadingMatches = false
            }
        }
    }

    fun selectNews(index: Int) {
        if (news.isNotEmpty()) selectedNewsIndex = index.coerceIn(news.indices)
    }

    @OptIn(ExperimentalResourceApi::class)
    private suspend fun loadThemeBytes(): ByteArray = Res.readBytes("files/news_theme.mp3")

    @OptIn(ExperimentalResourceApi::class)
    private suspend fun loadSeparatorBytes(): ByteArray = Res.readBytes("files/news_separator.mp3")

    fun startReading() {
        if (news.isEmpty()) return
        if (!isReading) {
            radioWasPlaying = playerRepository.pauseForAnnouncement()
            // The list is newest-first, so begin reading from its oldest (last) item.
            selectedNewsIndex = news.lastIndex
            lastSpokenCategory = null
        }
        speechController.stop()
        audioController.stop()
        isReading = true
        isSpeechPaused = false
        phase = BulletinPhase.OPENING
        viewModelScope.launch {
            try {
                val bytes = themeBytes ?: loadThemeBytes().also { themeBytes = it }
                separatorBytes = separatorBytes ?: loadSeparatorBytes()
                if (isReading && !isSpeechPaused) playOpening(bytes)
            } catch (error: Throwable) {
                isReading = false
                playerRepository.resumeAfterAnnouncement(radioWasPlaying)
                radioWasPlaying = false
                newsError = "تعذر تحميل موسيقى النشرة: " + (error.message ?: "خطأ غير معروف")
            }
        }
    }

    private fun playOpening(bytes: ByteArray? = themeBytes) {
        if (!isReading || isSpeechPaused) return
        val audioBytes = bytes ?: return
        phase = BulletinPhase.OPENING
        audioController.play(audioBytes, null) {
            viewModelScope.launch {
                if (isReading && !isSpeechPaused) speakBulletinIntro()
            }
        }
    }

    fun pauseReading() {
        if (!isReading || isSpeechPaused) return
        speechController.stop()
        audioController.stop()
        isSpeechPaused = true
    }

    fun resumeReading() {
        if (!isReading || !isSpeechPaused) return
        isSpeechPaused = false
        when (phase) {
            BulletinPhase.OPENING -> playOpening()
            BulletinPhase.INTRO -> speakBulletinIntro()
            BulletinPhase.STORY -> speakSelected()
            BulletinPhase.STINGER -> playStinger()
            BulletinPhase.OUTRO -> speakBulletinOutro()
            BulletinPhase.CLOSING -> playClosing()
        }
    }

    fun stopReading() {
        speechController.stop()
        audioController.stop()
        isReading = false
        isSpeechPaused = false
        playerRepository.resumeAfterAnnouncement(radioWasPlaying)
        radioWasPlaying = false
        lastSpokenCategory = null
    }

    fun nextNews() {
        if (news.isEmpty()) return
        selectedNewsIndex = (selectedNewsIndex + 1) % news.size
        if (isReading && !isSpeechPaused) {
            speechController.stop()
            audioController.stop()
            speakSelected()
        }
    }

    fun previousNews() {
        if (news.isEmpty()) return
        selectedNewsIndex = (selectedNewsIndex - 1 + news.size) % news.size
        if (isReading && !isSpeechPaused) {
            speechController.stop()
            audioController.stop()
            speakSelected()
        }
    }

    private fun speakBulletinIntro() {
        if (!isReading || isSpeechPaused || news.isEmpty()) return
        phase = BulletinPhase.INTRO
        val date = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).date
        val weekday = listOf("الِاثْنَيْنِ", "الثُّلَاثَاءِ", "الْأَرْبِعَاءِ", "الْخَمِيسِ", "الْجُمُعَةِ", "السَّبْتِ", "الْأَحَدِ")[date.dayOfWeek.ordinal]
        val gregorianMonths = listOf("يَنَايِرَ", "فِبْرَايِرَ", "مَارِسَ", "أَبْرِيلَ", "مَايُو", "يُونْيُو", "يُولْيُو", "أَغُسْطُسَ", "سِبْتَمْبَرَ", "أُكْتُوبَرَ", "نُوفَمْبَرَ", "دِيسَمْبَرَ")
        val hijri = toTabularHijri(date.toEpochDays() + 2_440_588)
        val intro = "إِلَيْكُمْ آخِرُ أَخْبَارِ الْيَوْمِ… $weekday، الْمُوَافِقِ ${date.dayOfMonth} مِنْ شَهْرِ ${gregorianMonths[date.monthNumber - 1]} لِعَامِ ${date.year} مِيلَادِيًّا، وَالْمُوَافِقِ ${hijri.third} مِنْ شَهْرِ ${hijri.second} لِعَامِ ${hijri.first} هِجْرِيًّا. … نَبْدَأُ الْآنَ نَشْرَتَنَا الْإِخْبَارِيَّةَ."
        speechController.speak(intro) {
            viewModelScope.launch { if (isReading && !isSpeechPaused) speakSelected() }
        }
    }

    private fun toTabularHijri(julianDay: Int): Triple<Int, String, Int> {
        val l0 = julianDay - 1_948_440 + 10_632
        val n = l0 / 10_631
        val l1 = l0 - 10_631 * n + 354
        val j = ((10_985 - l1) / 5_316) * ((50 * l1) / 17_719) + (l1 / 5_670) * ((43 * l1) / 15_238)
        val l2 = l1 - ((30 - j) / 15) * ((17_719 * j) / 50) - (j / 16) * ((15_238 * j) / 43) + 29
        val month = (24 * l2) / 709
        val day = l2 - (709 * month) / 24
        val year = 30 * n + j - 30
        val months = listOf("مُحَرَّم", "صَفَر", "رَبِيعُ الْأَوَّل", "رَبِيعُ الْآخِر", "جُمَادَى الْأُولَى", "جُمَادَى الْآخِرَة", "رَجَب", "شَعْبَان", "رَمَضَان", "شَوَّال", "ذُو الْقَعْدَة", "ذُو الْحِجَّة")
        return Triple(year, months[(month - 1).coerceIn(0, 11)], day)
    }

    private fun speakSelected() {
        if (!isReading || isSpeechPaused || news.isEmpty()) return
        phase = BulletinPhase.STORY
        val item = news[selectedNewsIndex]
        val category = item.category
        val previousCategory = lastSpokenCategory
        val transition = if (category.isNotBlank() && category != previousCategory) {
            lastSpokenCategory = category
            when (category) {
                "محلي" -> if (previousCategory == null) {
                    "نبدأ الآن بأبرز الأخبار المحلية…"
                } else {
                    "وننتقل الآن إلى الأخبار المحلية…"
                }
                "رياضي" -> if (previousCategory == null) {
                    "نبدأ الآن بأبرز الأخبار الرياضية…"
                } else {
                    "وننتقل الآن إلى الأخبار الرياضية…"
                }
                "إقليمي وعالمي" -> "وننتقل الآن إلى أبرز الأخبار الإقليمية والعالمية…"
                else -> ""
            }
        } else {
            ""
        }

        if (transition.isNotBlank()) {
            speechController.speak(transition) {
                viewModelScope.launch {
                    if (isReading && !isSpeechPaused) speakNewsItem(item)
                }
            }
        } else {
            speakNewsItem(item)
        }
    }

    private fun speakNewsItem(item: RadioNewsItem) {
        if (!isReading || isSpeechPaused) return
        phase = BulletinPhase.STORY
        val spokenText = buildString {
            // Natural pauses help the speech engine distinguish the headline from its details.
            append(item.title.trim().trimEnd('.', '،', ':', ';'))
            if (item.summary.isNotBlank() && item.summary != item.title) {
                append("… ")
                append(item.summary.trim())
            }
            append("…")
        }
        speechController.speak(spokenText) {
            viewModelScope.launch {
                if (!isReading || isSpeechPaused) return@launch
                // Read chronologically: move from the oldest item (last index)
                // toward the newest item (index zero) in the newest-first list.
                if (selectedNewsIndex > 0) {
                    selectedNewsIndex -= 1
                    playStinger()
                } else {
                    speakBulletinOutro()
                }
            }
        }
    }

    @OptIn(ExperimentalResourceApi::class)
    private fun playStinger() {
        if (!isReading || isSpeechPaused) return
        phase = BulletinPhase.STINGER
        // Play the dedicated Breaking News Intro 05 separator between stories.
        val bytes = separatorBytes ?: run {
            speakSelected()
            return
        }
        audioController.play(bytes, null) {
            viewModelScope.launch {
                if (isReading && !isSpeechPaused) speakSelected()
            }
        }
    }

    private fun speakBulletinOutro() {
        if (!isReading || isSpeechPaused) return
        phase = BulletinPhase.OUTRO
        speechController.speak("وَهَذِهِ أَهَمُّ الْأَخْبَارِ لِهَذِهِ الْفَتْرَةِ… شُكْرًا لِحُسْنِ اسْتِمَاعِكُمْ.") {
            viewModelScope.launch {
                if (isReading && !isSpeechPaused) playClosing()
            }
        }
    }

    private fun playClosing() {
        if (!isReading || isSpeechPaused) return
        phase = BulletinPhase.CLOSING
        val bytes = themeBytes ?: run {
            stopReading()
            return
        }
        audioController.play(bytes, null) {
            viewModelScope.launch { if (isReading && !isSpeechPaused) stopReading() }
        }
    }

    override fun onCleared() {
        speechController.stop()
        audioController.stop()
        playerRepository.resumeAfterAnnouncement(radioWasPlaying)
        super.onCleared()
    }
}
