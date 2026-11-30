package org.onedroid.radiowave.data.news

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.headers
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.toInstant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

data class RadioNewsItem(
    val id: String,
    val title: String,
    val source: String,
    val url: String,
    val publishedAt: String = "",
    val summary: String = "",
    val imageUrl: String = "",
    val category: String = ""
)

data class RadioMatchItem(
    val id: String,
    val home: String,
    val away: String,
    val time: String,
    val status: String,
    val competition: String,
    val url: String,
    val competitionImageUrl: String = "",
    val homeScore: String = "",
    val awayScore: String = "",
    val homeImageUrl: String = "",
    val awayImageUrl: String = ""
)

class NewsMatchesRepository(
    private val client: HttpClient
) {
    suspend fun getNews(): List<RadioNewsItem> = withTimeout(30_000L) {
        val feeds = coroutineScope {
            listOf(
                async { safeNews { fetchCairoNews() } },
                async { safeNews { fetchAhramNews() } },
                async { safeNews { fetchAkhbarElYomLocal() } },
                async { safeNews { fetchAkhbarElYomSports() } },
                async { safeNews { fetchGomhuriaNews() } },
                async { safeNews { fetchGomhuriaSports() } }
            ).awaitAll()
        }

        val allEgyptian = feeds.drop(1).flatten()
        val local = allEgyptian
            .filter { it.category == LOCAL_CATEGORY }
            .distinctNews()
            .sortedByDescending { publishedOrder(it.publishedAt) ?: Long.MIN_VALUE }
        val sports = allEgyptian
            .filter { it.category == SPORTS_CATEGORY }
            .distinctNews()
            .sortedByDescending { publishedOrder(it.publishedAt) ?: Long.MIN_VALUE }
        val cairo = feeds[0]
            .distinctNews()
            .sortedByDescending { publishedOrder(it.publishedAt) ?: Long.MIN_VALUE }
            .take(10)

        // Aim for 10 local + 10 sports. If one category is short,
        // let the other category fill the remaining places up to 20.
        var localTarget = minOf(10, local.size)
        var sportsTarget = minOf(10, sports.size)
        if (local.size < 10) {
            sportsTarget = minOf(20 - localTarget, sports.size)
        } else if (sports.size < 10) {
            localTarget = minOf(20 - sportsTarget, local.size)
        }

        // Keep the bulletin sections in a fixed editorial order:
        // local first, then sports, then regional/international.
        // Each section selects its newest available stories, then reads
        // them from oldest to newest. Unknown dates are placed last.
        val localSection = local.take(localTarget)
            .sortedBy { publishedOrder(it.publishedAt) ?: Long.MAX_VALUE }
        val sportsSection = sports.take(sportsTarget)
            .sortedBy { publishedOrder(it.publishedAt) ?: Long.MAX_VALUE }
        val regional = cairo
            .map { it.copy(category = REGIONAL_CATEGORY) }
            .sortedBy { publishedOrder(it.publishedAt) ?: Long.MAX_VALUE }

        val bulletin = localSection + sportsSection + regional

        if (bulletin.isEmpty()) {
            throw IllegalStateException("تعذر تحميل الأخبار من المصادر المتاحة")
        }
        bulletin
    }

    private fun publishedOrder(value: String): Long? {
        val text = value.trim()
        if (text.isBlank()) return null

        // Cairo News publishes ISO timestamps; the newspapers commonly use
        // RFC-822 dates such as "Mon, 30 Nov 2026 12:30:00 GMT".
        try {
            return kotlinx.datetime.Instant.parse(text).toEpochMilliseconds()
        } catch (_: Throwable) {
            // Try the RFC-822 form below.
        }

        val match = Regex(
            """(?:[A-Za-z]{3},?\s*)?(\d{1,2})\s+([A-Za-z]{3})\s+(\d{4})\s+(\d{2}):(\d{2})(?::(\d{2}))?""",
            RegexOption.IGNORE_CASE
        ).find(text) ?: return null
        val months = mapOf(
            "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4,
            "may" to 5, "jun" to 6, "jul" to 7, "aug" to 8,
            "sep" to 9, "oct" to 10, "nov" to 11, "dec" to 12
        )
        val month = months[match.groupValues[2].lowercase()] ?: return null
        return try {
            kotlinx.datetime.LocalDateTime(
                match.groupValues[3].toInt(),
                month,
                match.groupValues[1].toInt(),
                match.groupValues[4].toInt(),
                match.groupValues[5].toInt(),
                match.groupValues[6].ifBlank { "0" }.toInt()
            ).toInstant(kotlinx.datetime.TimeZone.UTC).toEpochMilliseconds()
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun safeNews(
        request: suspend () -> List<RadioNewsItem>
    ): List<RadioNewsItem> = try {
        request()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Throwable) {
        emptyList()
    }

    private suspend fun fetchCairoNews(): List<RadioNewsItem> = withTimeout(12_000L) {
        val body = client.get(CAIRO_NEWS_URL) {
            headers {
                append("User-Agent", BROWSER_USER_AGENT)
                append("Accept", "application/json")
                append("Accept-Language", "ar-EG,ar;q=0.9,en;q=0.8")
                append("Referer", "https://alqaheranews.net/breaking-news")
            }
        }.bodyAsText()

        withContext(Dispatchers.Default) {
            val root = Json.parseToJsonElement(body).jsonObject
            val posts = root["posts"] as? JsonArray ?: return@withContext emptyList()
            posts.mapNotNull { element ->
                val item = element as? JsonObject ?: return@mapNotNull null
                val title = item.string("title").trim()
                if (title.isBlank()) return@mapNotNull null
                val related = item["relatedPost"] as? JsonObject
                val relatedId = related?.string("id").orEmpty()
                val slug = related?.string("slug").orEmpty()
                val articleUrl = if (relatedId.isNotBlank() && slug.isNotBlank()) {
                    "https://alqaheranews.net/news/$relatedId/$slug"
                } else {
                    ""
                }
                RadioNewsItem(
                    id = item.string("id").ifBlank { title + item.string("createdAtUTC") },
                    title = title,
                    source = "القاهرة الإخبارية",
                    url = articleUrl,
                    publishedAt = item.string("createdAtUTC").ifBlank { item.string("createdAt") },
                    summary = item.firstString("summary", "excerpt", "description", "content")
                        .ifBlank { related?.firstString("summary", "excerpt", "description", "content").orEmpty() },
                    imageUrl = item.firstString("image", "imageUrl", "thumbnail", "cover")
                        .ifBlank { related?.firstString("image", "imageUrl", "thumbnail", "cover").orEmpty() },
                    category = REGIONAL_CATEGORY
                )
            }
        }
    }

    private suspend fun fetchAhramNews(): List<RadioNewsItem> =
        fetchRss(AHRAM_RSS_URL, "الأهرام")

    private suspend fun fetchAkhbarElYomLocal(): List<RadioNewsItem> =
        fetchHtmlCategory(AKHBAR_EL_YOM_LOCAL_URL, "أخبار اليوم", LOCAL_CATEGORY)

    private suspend fun fetchAkhbarElYomSports(): List<RadioNewsItem> =
        fetchHtmlCategory(AKHBAR_EL_YOM_SPORTS_URL, "أخبار اليوم", SPORTS_CATEGORY)

    private suspend fun fetchGomhuriaNews(): List<RadioNewsItem> =
        fetchRss(GOMHURIA_RSS_URL, "أخبار الجمهورية")

    private suspend fun fetchGomhuriaSports(): List<RadioNewsItem> =
        fetchRss(GOMHURIA_SPORTS_RSS_URL, "أخبار الجمهورية", SPORTS_CATEGORY)

    private suspend fun fetchRss(
        url: String,
        source: String,
        forcedCategory: String? = null
    ): List<RadioNewsItem> = withTimeout(12_000L) {
        val body = client.get(url) {
            headers {
                append("User-Agent", BROWSER_USER_AGENT)
                append("Accept", "application/rss+xml, application/xml, text/xml, */*")
                append("Accept-Language", "ar-EG,ar;q=0.9,en;q=0.8")
            }
        }.bodyAsText()

        withContext(Dispatchers.Default) {
            val itemRegex = Regex(
                """<item\b[^>]*>(.*?)</item>""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
            )
            itemRegex.findAll(body).mapNotNull { match ->
                val block = match.groupValues[1]
                val title = cleanHtml(rssTag(block, "title"))
                if (title.isBlank()) return@mapNotNull null
                val summary = cleanHtml(
                    rssTag(block, "description").ifBlank { rssTag(block, "content:encoded") }
                ).take(700)
                val link = cleanHtml(rssTag(block, "link"))
                    .ifBlank { cleanHtml(rssTag(block, "guid")) }
                val published = cleanHtml(
                    rssTag(block, "pubDate").ifBlank { rssTag(block, "dc:date") }
                )
                val category = forcedCategory ?: classifyNews(title, summary)
                if (category.isBlank()) return@mapNotNull null
                val image = Regex(
                    """<(?:enclosure|media:content)\b[^>]*url=["']([^"']+)["']""",
                    RegexOption.IGNORE_CASE
                ).find(block)?.groupValues?.get(1).orEmpty()
                RadioNewsItem(
                    id = link.ifBlank { normalizeNewsTitle(title) },
                    title = title,
                    source = source,
                    url = link,
                    publishedAt = published,
                    summary = summary,
                    imageUrl = image,
                    category = category
                )
            }.toList().take(50)
        }
    }

    private suspend fun fetchHtmlCategory(
        url: String,
        source: String,
        category: String
    ): List<RadioNewsItem> = withTimeout(12_000L) {
        val html = client.get(url) {
            headers {
                append("User-Agent", BROWSER_USER_AGENT)
                append("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                append("Accept-Language", "ar-EG,ar;q=0.9,en;q=0.8")
            }
        }.bodyAsText()

        withContext(Dispatchers.Default) {
            val anchorRegex = Regex(
                """<a\b[^>]*href=["']([^"']+)["'][^>]*>(.*?)</a>""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
            )
            anchorRegex.findAll(html).mapNotNull { match ->
                val href = match.groupValues[1].trim()
                if (!href.contains("/news/newdetails/", ignoreCase = true)) {
                    return@mapNotNull null
                }
                val title = cleanHtml(match.groupValues[2])
                if (title.length !in 14..220) return@mapNotNull null
                val articleUrl = when {
                    href.startsWith("https://", true) || href.startsWith("http://", true) -> href
                    href.startsWith("//") -> "https:$href"
                    href.startsWith("/") -> "https://akhbarelyom.com$href"
                    else -> "https://akhbarelyom.com/$href"
                }
                val afterAnchor = html.substring(
                    match.range.last + 1,
                    (match.range.last + 1 + 1200).coerceAtMost(html.length)
                )
                val paragraph = Regex(
                    """<p\b[^>]*>(.*?)</p>""",
                    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
                ).find(afterAnchor)?.groupValues?.get(1).orEmpty()
                val summary = cleanHtml(paragraph).take(500)
                val publishedAt = Regex(
                    """<(?:time|meta)\b[^>]*(?:datetime|content)=["']([^"']+)["']""",
                    RegexOption.IGNORE_CASE
                ).find(afterAnchor)?.groupValues?.get(1).orEmpty()
                RadioNewsItem(
                    id = articleUrl,
                    title = title,
                    source = source,
                    url = articleUrl,
                    publishedAt = publishedAt,
                    summary = summary,
                    category = category
                )
            }.toList().distinctNews().take(40)
        }
    }

    private fun rssTag(block: String, tag: String): String {
        val escapedTag = Regex.escape(tag)
        val match = Regex(
            "<" + escapedTag + "(?:\\s[^>]*)?>([\\s\\S]*?)</" + escapedTag + ">",
            RegexOption.IGNORE_CASE
        ).find(block) ?: return ""
        return match.groupValues[1]
            .replace("<![CDATA[", "")
            .replace("]]>", "")
            .trim()
    }

    private fun classifyNews(title: String, summary: String): String {
        val text = title + " " + summary
        val sportsPattern = Regex(
            "الأهلي|الزمالك|بيراميدز|منتخب|الدوري|مباراة|مباريات|كرة القدم|كرة السلة|كرة اليد|كرة الطائرة|لاعب|لاعبة|مدرب|مدير فني|كأس|بطولة|فيفا|اتحاد الكرة|المونديال|الكونفدرالية|أبطال أفريقيا|أبطال أوروبا|رافينيا|محمد صلاح|تنس|سباحة|جمباز",
            RegexOption.IGNORE_CASE
        )
        if (sportsPattern.containsMatchIn(text)) return SPORTS_CATEGORY

        val localPattern = Regex(
            "مصر|المصري|المصرية|القاهرة|الجيزة|الإسكندرية|بورسعيد|مطروح|سوهاج|أسوان|المنيا|الفيوم|دمياط|الشرقية|الدقهلية|القليوبية|المنوفية|كفر الشيخ|البحيرة|بني سويف|قنا|الأقصر|أسيوط|الوادي الجديد|شمال سيناء|جنوب سيناء|البحر الأحمر|الإسماعيلية|السويس|المنصورة|طنطا|بنها|الزقازيق|العريش|رفح|محافظة|محافظ|وزارة|وزير|رئيس الوزراء|مجلس الوزراء|مجلس النواب|البرلمان|الحكومة|الداخلية|الصحة|التعليم|التموين|النقل|الأرصاد|البورصة المصرية|الجنيه المصري|الطرق|المياه|الكهرباء|المستشفيات|المواطنين",
            RegexOption.IGNORE_CASE
        )
        return if (localPattern.containsMatchIn(text)) LOCAL_CATEGORY else ""
    }

    private fun normalizeNewsTitle(value: String): String = value
        .lowercase()
        .replace(Regex("""[\u064B-\u065F\u0670]"""), "")
        .replace("ـ", "")
        .replace(Regex("""[^\p{L}\p{N}]"""), "")

    private fun List<RadioNewsItem>.distinctNews(): List<RadioNewsItem> =
        distinctBy { normalizeNewsTitle(it.title) }

    suspend fun getMatches(): List<RadioMatchItem> = withTimeout(20_000L) {
        val html = client.get(MATCHES_URL) {
            headers {
                append("User-Agent", MATCHES_USER_AGENT)
                append("Accept-Language", "ar-EG,ar;q=0.9,en;q=0.8")
            }
        }.bodyAsText()

        withContext(Dispatchers.Default) {
            val cardRegex = Regex(
                """<a[^>]*href=["']([^"']*/match/[^"']*)["'][^>]*>(.*?)</a>""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
            )
            val timeRegex = Regex("""([01]?[0-9]|2[0-3]):[0-5][0-9]""")
            val minuteRegex = Regex("""([0-9]{1,3})[ ]*(?:′|’|'|دقيقة|دقائق)""")
            val statusOptions = listOf(
                "لم تبدأ بعد", "الشوط الأول", "الشوط الثاني", "بين الشوطين",
                "استراحة", "وقت إضافي", "ركلات الترجيح", "لم تبدأ",
                "مباشر", "انتهت", "تأجيل", "ملغاة"
            )
            val output = mutableListOf<RadioMatchItem>()

            // Parse tournament headings once, instead of rescanning the full
            // HTML prefix for every match card.
            val tourRegex = Regex(
                """<a[^>]*href=["']([^"']*/tour/[^"']*)["'][^>]*>(.*?)</a>""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
            )
            val ignoredCompetitions = setOf(
                "المباريات", "الأخبار", "المزيد", "نتائج المباريات", "ترتيب الفرق"
            )
            val tourAnchors = tourRegex.findAll(html).mapNotNull { anchor ->
                val label = cleanHtml(anchor.groupValues[2])
                if (label.isBlank() || label in ignoredCompetitions) {
                    null
                } else {
                    val image = Regex(
                        """<img[^>]+(?:src|data-src)=["']([^"']+)["']""",
                        RegexOption.IGNORE_CASE
                    ).find(anchor.groupValues[2])?.groupValues?.get(1).orEmpty()
                    val absoluteImage = when {
                        image.startsWith("//") -> "https:$image"
                        image.startsWith("/") -> "https://www.yallakora.com$image"
                        image.startsWith("http") -> image
                        else -> ""
                    }
                    Triple(anchor.range.first, label, absoluteImage)
                }
            }.toList()

            cardRegex.findAll(html).take(100).forEach { match ->
                val href = match.groupValues[1]
                var text = cleanHtml(match.groupValues[2])
                if (text.isBlank()) return@forEach
                text = text.replace("التفاصيل", " ").replace("توقع النتيجة", " ")
                val timeMatch = timeRegex.find(text) ?: return@forEach
                val time = timeMatch.value
                val timeIndex = timeMatch.range.first
                val statusEntry = statusOptions.mapNotNull { candidate ->
                    val index = text.indexOf(candidate)
                    if (index >= 0 && index < timeIndex) {
                        Triple(candidate, index, candidate.length)
                    } else null
                }.minByOrNull { it.second }

                var status = statusEntry?.first ?: "لم تبدأ"
                val minuteMatch = minuteRegex.find(text)
                val isInProgress = status.contains("الشوط") ||
                    status.contains("مباشر") ||
                    status.contains("وقت إضافي") ||
                    status.contains("ركلات الترجيح")
                if (minuteMatch != null && isInProgress) {
                    status += " · ${minuteMatch.groupValues[1]}′"
                }

                val homeStart = statusEntry?.let { it.second + it.third } ?: 0
                val home = text.substring(homeStart, timeIndex).trim()
                var away = text.substring(timeMatch.range.last + 1).trim()
                val stadiumIndex = away.indexOf("استاد")
                if (stadiumIndex >= 0) away = away.substring(0, stadiumIndex).trim()
                if (home.isBlank() || away.isBlank() || home.length > 80 || away.length > 80) {
                    return@forEach
                }

                // A scheduled kickoff time such as 19:30 must never be parsed as a score.
                // Only live or completed fixtures can have a displayed score.
                val canHaveScore = isInProgress || status.contains("انتهت")
                val scoreMatch = if (canHaveScore) {
                    Regex("""(?<![0-9])([0-9]{1,2})\s*[-:]\s*([0-9]{1,2})(?![0-9])""")
                        .findAll(text)
                        .firstOrNull { it.range != timeMatch.range }
                } else {
                    null
                }
                val homeScore = scoreMatch?.groupValues?.get(1).orEmpty()
                val awayScore = scoreMatch?.groupValues?.get(2).orEmpty()
                // YallaKora uses different lazy-loading attributes across match cards.
                // Read common image URL attributes and prefer images tagged with each team.
                val imageTags = Regex(
                    """<img\b[^>]*>""",
                    RegexOption.IGNORE_CASE
                ).findAll(match.groupValues[2]).map { it.value }.toList()

                fun normalizedTeamName(value: String): String = value
                    .lowercase()
                    .replace(Regex("""[\u064B-\u065F\u0670]"""), "")
                    .replace("ـ", "")
                    .replace(Regex("""[^\p{L}\p{N}]"""), "")

                fun attribute(tag: String, name: String): String =
                    Regex("""\b${name}\s*=\s*["']([^"']*)["']""", RegexOption.IGNORE_CASE)
                        .find(tag)?.groupValues?.get(1).orEmpty()

                fun imageUrl(tag: String): String {
                    // Prefer real/lazy image sources over placeholders and srcset fallbacks.
                    val direct = listOf(
                        "data-src", "data-original", "data-lazy-src", "data-image", "src"
                    ).firstNotNullOfOrNull { name ->
                        attribute(tag, name).takeIf { it.isNotBlank() }
                    }.orEmpty()
                    val responsive = listOf("data-srcset", "srcset")
                        .firstNotNullOfOrNull { name ->
                            attribute(tag, name).takeIf { it.isNotBlank() }
                        }
                        .orEmpty()
                        .substringBefore(",")
                        .trim()
                        .substringBefore(" ")
                    val raw = direct.ifBlank { responsive }.trim()
                    return when {
                        raw.startsWith("//") -> "https:$raw"
                        raw.startsWith("https://", ignoreCase = true) ||
                            raw.startsWith("http://", ignoreCase = true) -> raw
                        raw.startsWith("/") -> "https://www.yallakora.com$raw"
                        raw.isNotBlank() && !raw.startsWith("data:", ignoreCase = true) &&
                            !raw.startsWith("blob:", ignoreCase = true) ->
                            "https://www.yallakora.com/$raw"
                        else -> ""
                    }
                }

                val homeKey = normalizedTeamName(home)
                val awayKey = normalizedTeamName(away)
                val imageCandidates = imageTags.mapNotNull { tag ->
                    val url = imageUrl(tag)
                    if (url.isBlank()) return@mapNotNull null
                    val alt = listOf("alt", "title", "aria-label", "data-team", "data-team-name")
                        .firstNotNullOfOrNull { name ->
                            attribute(tag, name).takeIf { it.isNotBlank() }
                        }.orEmpty()
                    val classes = attribute(tag, "class").lowercase()
                    Triple(url, normalizedTeamName(alt), classes)
                }

                fun teamImage(teamKey: String, side: String): String {
                    if (teamKey.isBlank()) return ""
                    return imageCandidates
                        .mapNotNull { candidate ->
                            val alt = candidate.second
                            val classes = candidate.third
                            val nameMatch = alt.isNotBlank() &&
                                (alt == teamKey || alt.contains(teamKey) || teamKey.contains(alt))
                            val sideMatch = when (side) {
                                "home" -> classes.contains("home") || classes.contains("team-home")
                                else -> classes.contains("away") || classes.contains("team-away")
                            }
                            val teamClass = classes.contains("team") ||
                                classes.contains("crest") || classes.contains("flag") ||
                                classes.contains("logo")
                            val score = (if (nameMatch) 100 else 0) +
                                (if (sideMatch) 40 else 0) +
                                (if (teamClass) 10 else 0)
                            if (score > 0) score to candidate.first else null
                        }
                        .maxByOrNull { it.first }
                        ?.second.orEmpty()
                }

                // Never assign the first two arbitrary images: they may be ads,
                // competition artwork, or unrelated page decoration.
                val resolvedHomeImage = teamImage(homeKey, "home")
                val resolvedAwayImage = teamImage(awayKey, "away")

                val tournament = tourAnchors.lastOrNull { it.first <= match.range.first }
                val competition = tournament?.second?.ifBlank { competitionFromUrl(href) }
                    ?: competitionFromUrl(href)
                val competitionImageUrl = tournament?.third.orEmpty()
                val absoluteUrl = if (href.startsWith("http")) {
                    href
                } else {
                    "https://www.yallakora.com" + href
                }
                output += RadioMatchItem(
                    id = "$home|$away|$time",
                    home = home,
                    away = away,
                    time = time,
                    status = status,
                    competition = competition,
                    url = absoluteUrl,
                    competitionImageUrl = competitionImageUrl,
                    homeScore = homeScore,
                    awayScore = awayScore,
                    homeImageUrl = resolvedHomeImage,
                    awayImageUrl = resolvedAwayImage
                )
            }
            output.distinctBy { it.id }.take(100)
        }
    }

    private fun competitionFromUrl(url: String): String {
        val labels = mapOf(
            "egyptian-league" to "الدوري المصري",
            "egyptian-league-cup" to "كأس رابطة الأندية",
            "uefa-champions-league" to "دوري أبطال أوروبا",
            "uefa-europa-league" to "الدوري الأوروبي",
            "uefa-conference-league" to "دوري المؤتمر الأوروبي",
            "english-premier-league" to "الدوري الإنجليزي",
            "spanish-league" to "الدوري الإسباني",
            "italian-league" to "الدوري الإيطالي",
            "german-league" to "الدوري الألماني",
            "french-league" to "الدوري الفرنسي",
            "saudi-league" to "الدوري السعودي",
            "uae-league" to "الدوري الإماراتي",
            "qatar-stars-league" to "دوري نجوم قطر",
            "moroccan-league" to "الدوري المغربي",
            "tunisian-league" to "الدوري التونسي",
            "caf-world-cup-qualifiers" to "تصفيات كأس العالم - أفريقيا",
            "afcon-qualifiers" to "تصفيات أمم أفريقيا"
        )
        val lower = url.lowercase()
        return labels.entries.firstOrNull { lower.contains(it.key) }?.value ?: "يلاكورة"
    }

    private fun cleanHtml(value: String): String = decodeHtmlEntities(
        value
            .replace(Regex("""(?is)<script.*?</script>"""), " ")
            .replace(Regex("""(?is)<style.*?</style>"""), " ")
            .replace(Regex("""<[^>]+>"""), " ")
            .replace(Regex("[ ]+"), " ")
            .trim()
    )

    // Decode named and numeric HTML entities, including double-encoded feed text.
    private fun decodeHtmlEntities(input: String): String {
        var decoded = input
        val entityRegex = Regex(
            """&(#(?:x[0-9a-fA-F]+|[0-9]+)|amp|lt|gt|quot|apos|nbsp|ndash|mdash|hellip);""",
            RegexOption.IGNORE_CASE
        )
        repeat(2) {
            decoded = entityRegex.replace(decoded) { match ->
                val entity = match.groupValues[1]
                when {
                    entity.equals("amp", true) -> "&"
                    entity.equals("lt", true) -> "<"
                    entity.equals("gt", true) -> ">"
                    entity.equals("quot", true) -> "\\\""
                    entity.equals("apos", true) -> "'"
                    entity.equals("nbsp", true) -> " "
                    entity.equals("ndash", true) -> "–"
                    entity.equals("mdash", true) -> "—"
                    entity.equals("hellip", true) -> "…"
                    entity.startsWith("#x", true) -> entity.substring(2).toIntOrNull(16)?.let(::unicodeCodePoint) ?: match.value
                    entity.startsWith("#") -> entity.substring(1).toIntOrNull()?.let(::unicodeCodePoint) ?: match.value
                    else -> match.value
                }
            }
        }
        return decoded
    }

    private fun unicodeCodePoint(codePoint: Int): String {
        if (codePoint !in 0..0x10FFFF || codePoint in 0xD800..0xDFFF) return ""
        return if (codePoint <= 0xFFFF) {
            codePoint.toChar().toString()
        } else {
            val value = codePoint - 0x10000
            val high = ((value shr 10) + 0xD800).toChar()
            val low = ((value and 0x3FF) + 0xDC00).toChar()
            "$high$low"
        }
    }

    private fun JsonObject.string(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    private fun JsonObject.firstString(vararg keys: String): String =
        keys.firstNotNullOfOrNull { key ->
            string(key).takeIf { it.isNotBlank() }
        }.orEmpty()

    companion object {
        private const val LOCAL_CATEGORY = "محلي"
        private const val SPORTS_CATEGORY = "رياضي"
        private const val REGIONAL_CATEGORY = "إقليمي وعالمي"
        private const val CAIRO_NEWS_URL =
            "https://api.alqaheranews.net/api/urgent-posts/published?page=1&perPage=30"
        private const val AHRAM_RSS_URL =
            "https://www.ahram.org.eg/rss/OuterMore/1/0.aspx"
        private const val AKHBAR_EL_YOM_LOCAL_URL =
            "https://akhbarelyom.com/Tags/NewsTagList/11597/1/محلية"
        private const val AKHBAR_EL_YOM_SPORTS_URL =
            "https://akhbarelyom.com/news/newssection/274/1/"
        private const val GOMHURIA_RSS_URL =
            "https://akhbaralgomhuria.com/feed/"
        private const val GOMHURIA_SPORTS_RSS_URL =
            "https://akhbaralgomhuria.com/category/3/feed/"
        private const val MATCHES_URL = "https://www.yallakora.com/Match-Center/"
        private const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/154.0 Safari/537.36"
        private const val MATCHES_USER_AGENT =
            "Mozilla/5.0 (compatible; HorusTravel/1.0)"
    }
}
