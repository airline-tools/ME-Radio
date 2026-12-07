package org.onedroid.radiowave.app.speech

import java.text.Normalizer

internal data class ArabicPhonemized(
    val symbols: List<String>,
    val ids: LongArray,
    val stress: LongArray
)

internal class ArabicPhonemizer(
    private val diacritizer: CattArabicDiacritizer
) {
    fun phonemize(text: String): List<ArabicPhonemized> {
        val output = mutableListOf<ArabicPhonemized>()
        splitPhrases(text).forEach { part ->
            val chunks = splitLongPhrase(part.text)
            chunks.forEachIndexed { index, chunk ->
                val punctuation = if (index == chunks.lastIndex) part.punctuation else ""
                phonemizePhrase(chunk, punctuation)?.let(output::add)
            }
        }
        return output
    }

    private fun splitLongPhrase(value: String): List<String> {
        if (value.length <= MAX_PHRASE_CHARACTERS) return listOf(value)
        val words = value.split(Regex("\\s+")).filter { it.isNotBlank() }
        val chunks = mutableListOf<String>()
        var current = StringBuilder()
        words.forEach { word ->
            if (current.isNotEmpty() && current.length + word.length + 1 > MAX_PHRASE_CHARACTERS) {
                chunks += current.toString()
                current = StringBuilder()
            }
            if (current.isNotEmpty()) current.append(' ')
            current.append(word)
        }
        if (current.isNotEmpty()) chunks += current.toString()
        return chunks.ifEmpty { listOf(value) }
    }

    private fun phonemizePhrase(phrase: String, punctuation: String): ArabicPhonemized? {
        val diacritized = diacritizer.diacritize(phrase)
        val words = diacritized.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return null

        val wordResults = words.mapIndexed { index, word ->
            val result = wordPhones(word, index == 0, index == words.lastIndex)
            WordResult(result.first.toMutableList(), result.second)
        }.toMutableList()

        for (index in 1 until wordResults.size) {
            if (!wordResults[index].startsWithWasl || wordResults[index - 1].parts.isEmpty()) continue
            val previous = wordResults[index - 1].parts
            val last = previous.last().phoneme
            when {
                last in LONG -> previous[previous.lastIndex] = previous.last().copy(
                    phoneme = when (last) {
                        "aː" -> "a"
                        "iː" -> "i"
                        "uː" -> "u"
                        else -> "ɑ"
                    },
                    optional = false
                )
                last !in VOWELS -> {
                    val previousBare = stripMarks(words[index - 1])
                    val helper = when (previousBare) {
                        "هم", "أنتم", "لكم", "عليهم", "بكم", "منهم" -> "u"
                        "من" -> "a"
                        else -> "i"
                    }
                    previous += PhonePart(helper, false)
                }
                previous.last().optional -> previous[previous.lastIndex] = previous.last().copy(optional = false)
            }
        }

        for (index in 1 until wordResults.size) {
            if (stripMarks(words[index]) == "الله" &&
                wordResults[index - 1].parts.lastOrNull()?.phoneme == "i"
            ) {
                wordResults[index].parts.indices.forEach { partIndex ->
                    val part = wordResults[index].parts[partIndex]
                    if (part.phoneme == "lˤ") {
                        wordResults[index].parts[partIndex] = part.copy(phoneme = "l")
                    }
                }
            }
        }

        val symbols = mutableListOf(BOS)
        val stresses = mutableListOf(0L)
        for ((wordIndex, wordResult) in wordResults.withIndex()) {
            if (wordResult.parts.isEmpty()) continue
            val emphasized = applyEmphasis(wordResult.parts.map { it.phoneme })
            val stressIndex = syllableStress(emphasized)
            if (wordIndex > 0) {
                symbols += SPACE
                stresses += 0L
            }
            emphasized.forEachIndexed { phoneIndex, phoneme ->
                symbols += phoneme
                stresses += if (phoneIndex == stressIndex) 1L else 0L
            }
        }

        val punctuationToken = PUNCTUATION_MAP[punctuation]
        if (!punctuationToken.isNullOrBlank()) {
            if (symbols.lastOrNull() == SPACE) {
                symbols.removeAt(symbols.lastIndex)
                stresses.removeAt(stresses.lastIndex)
            }
            symbols += punctuationToken
            stresses += 0L
        }
        symbols += EOS
        stresses += 0L

        if (symbols.none { it in PHONE_SET }) return null
        val ids = symbols.map { (SYMBOL_TO_ID[it] ?: SYMBOL_TO_ID[UNK]!!).toLong() }.toLongArray()
        return ArabicPhonemized(symbols, ids, stresses.toLongArray())
    }

    private fun wordPhones(
        word: String,
        firstInPhrase: Boolean,
        lastInPhrase: Boolean
    ): Pair<List<PhonePart>, Boolean> {
        val bare = stripMarks(word)
        LEXICON[bare]?.let { lexicon ->
            var sequence = LEXICON_PHONE_PATTERN.findAll(lexicon).map { it.value }.toList()
            if (bare.startsWith("ال") && !firstInPhrase) sequence = sequence.drop(2)
            if (!lastInPhrase && (lexicon.endsWith('a') || lexicon.endsWith('i') || lexicon.endsWith('u')) && sequence.size > 1) {
                return sequence.mapIndexed { index, phone ->
                    PhonePart(phone, index == sequence.lastIndex)
                } to bare.startsWith("ال")
            }
            return sequence.map { PhonePart(it, false) } to bare.startsWith("ال")
        }

        val letters = splitLetters(word)
        if (letters.isEmpty()) return emptyList<PhonePart>() to false
        val output = mutableListOf<PhonePart>()
        var wasl = false
        var index = 0
        val proclitics = mutableListOf<LetterMarks>()

        while (
            index < letters.size - 2 &&
            letters[index].letter in "وفبك" &&
            letters[index + 1].letter == 'ا' &&
            letters[index + 2].letter == 'ل' &&
            index == 0
        ) {
            proclitics += letters[index]
            index++
            break
        }

        var articleLam = false
        if (
            index == 0 && letters.size > 2 &&
            letters[0].letter == 'ل' && letters[1].letter == 'ل' &&
            SUKUN !in letters[0].marks
        ) {
            output += PhonePart("l", false)
            output += PhonePart("i", false)
            index = 1
            articleLam = true
        } else {
            for (prefix in proclitics) {
                val vowel = prefix.marks.firstOrNull { it in SHORT.keys }
                    ?: if (prefix.letter == 'ب') KASRA else FATHA
                output += PhonePart(CONS[prefix.letter] ?: "b", false)
                output += PhonePart(SHORT[vowel] ?: "a", false)
            }
        }

        if (!articleLam && index < letters.size - 1 &&
            letters[index].letter in "اٱ" && letters[index + 1].letter == 'ل'
        ) {
            val next = letters.getOrNull(index + 2)?.letter
            if (proclitics.isEmpty()) {
                wasl = true
                if (firstInPhrase) {
                    output += PhonePart("ʔ", false)
                    output += PhonePart("a", false)
                }
            }
            index++
            if (next != null && next in SUN_LETTERS) {
                index++
                if (index < letters.size && letters[index].letter != 'ل' &&
                    SHADDA !in letters[index].marks
                ) {
                    letters[index].marks += SHADDA
                }
            } else {
                output += PhonePart("l", false)
                index++
            }
        } else if (articleLam) {
            index = 1
            val next = letters.getOrNull(2)?.letter
            if (next != null && next in SUN_LETTERS && next != 'ل') {
                index = 2
                if (SHADDA !in letters[2].marks) letters[2].marks += SHADDA
            } else {
                output += PhonePart("l", false)
                index = 2
            }
        } else if (index == 0 && letters[0].letter in "اٱ") {
            wasl = true
            val vowel = letters[0].marks.firstOrNull { it in SHORT.keys } ?: KASRA
            if (firstInPhrase) {
                output += PhonePart("ʔ", false)
                output += PhonePart(SHORT[vowel] ?: "i", false)
            }
            index = 1
        }

        val count = letters.size
        while (index < count) {
            val current = letters[index]
            val character = current.letter
            val marks = current.marks
            val isLast = index == count - 1
            val next = letters.getOrNull(index + 1)
            val previousVowel = output.lastOrNull()?.phoneme

            if (character == 'ا') {
                when {
                    previousVowel == "a" || previousVowel == "ɑ" ->
                        output[output.lastIndex] = PhonePart("aː", false)
                    index == count - 1 && index > 0 && letters[index - 1].letter == 'و' -> Unit
                    index > 0 && FATHATAN in letters[index - 1].marks -> Unit
                    else -> output += PhonePart("aː", false)
                }
                index++
                continue
            }
            if (character == 'آ') {
                output += PhonePart("ʔ", false)
                output += PhonePart("aː", false)
                index++
                continue
            }
            if (character == 'ى') {
                when {
                    previousVowel == "a" || previousVowel == "ɑ" || previousVowel == null -> {
                        if (output.isNotEmpty()) output[output.lastIndex] = PhonePart("aː", false)
                        else output += PhonePart("aː", false)
                    }
                    previousVowel == "i" -> output[output.lastIndex] = PhonePart("iː", false)
                    else -> output += PhonePart("aː", false)
                }
                index++
                continue
            }

            if (character in "وي" && marks.none { it in SHORT.keys || it in TANWEEN.keys || it == SHADDA }) {
                val shortLong = if (character == 'و') "u" to "uː" else "i" to "iː"
                when {
                    previousVowel == shortLong.first -> {
                        output[output.lastIndex] = PhonePart(shortLong.second, false)
                        index++
                        continue
                    }
                    (previousVowel == "a" || previousVowel == "ɑ") && SUKUN in marks -> {
                        output += PhonePart(CONS[character] ?: "w", false)
                        index++
                        continue
                    }
                    previousVowel == null || previousVowel in VOWELS -> {
                        if (SUKUN !in marks && marks.isEmpty() && (previousVowel == null || previousVowel !in VOWELS)) {
                            output += PhonePart(shortLong.second, false)
                            index++
                            continue
                        }
                    }
                }
            }

            val consonant = when {
                character == 'ة' && lastInPhrase -> null
                character == 'ة' -> "t"
                else -> CONS[character]
            }
            if (consonant == null) {
                index++
                continue
            }
            output += PhonePart(consonant, false)

            var effectiveMarks: Set<Char> = marks
            if (
                character in "أإ" &&
                effectiveMarks.none { it in SHORT.keys || it in TANWEEN.keys || it == SUKUN } &&
                next != null && next.letter !in "اوي"
            ) {
                effectiveMarks = effectiveMarks + if (character == 'إ') KASRA else FATHA
            }
            if (SHADDA in effectiveMarks) output += PhonePart(consonant, false)
            if (DAGGER in effectiveMarks) output += PhonePart("aː", false)

            val tanween = effectiveMarks.firstOrNull { it in TANWEEN.keys }
            val shortVowel = effectiveMarks.firstOrNull { it in SHORT.keys }
            if (tanween != null) {
                val vowel = TANWEEN[tanween] ?: "a"
                if (lastInPhrase) {
                    if (vowel == "a" && character != 'ة') output += PhonePart("aː", false)
                } else {
                    output += PhonePart(vowel, true)
                    output += PhonePart("n", true)
                }
            } else if (shortVowel != null) {
                val vowel = SHORT[shortVowel] ?: "a"
                if (!(isLast && lastInPhrase)) output += PhonePart(vowel, isLast)
            }
            index++
        }
        return output to wasl
    }

    private fun splitLetters(word: String): MutableList<LetterMarks> {
        val result = mutableListOf<LetterMarks>()
        word.forEach { character ->
            when {
                character in MARKS && result.isNotEmpty() -> result.last().marks += character
                character in '\u0621'..'\u064A' || character == 'ٱ' ->
                    result += LetterMarks(character, mutableSetOf())
            }
        }
        return result
    }

    private fun stripMarks(value: String): String = value.filterNot { it in MARKS }

    private fun applyEmphasis(phones: List<String>): List<String> {
        val output = phones.toMutableList()
        output.forEachIndexed { index, phone ->
            if (phone != "a" && phone != "aː") return@forEachIndexed
            val previous = output.getOrNull(index - 1).orEmpty()
            val next = output.getOrNull(index + 1).orEmpty()
            if (previous in EMPHATIC || previous in BACKING_BEFORE || next in EMPHATIC) {
                output[index] = if (phone == "a") "ɑ" else "ɑː"
            }
        }
        return output
    }

    private fun syllableStress(phones: List<String>): Int? {
        val vowelIndices = phones.indices.filter { phones[it] in VOWELS }
        if (vowelIndices.isEmpty()) return null
        val weights = vowelIndices.mapIndexed { index, phoneIndex ->
            val nextVowel = vowelIndices.getOrNull(index + 1)
            val coda = maxOf(
                if (nextVowel != null) nextVowel - phoneIndex - 2 else phones.size - phoneIndex - 1,
                0
            )
            val isLong = phones[phoneIndex] in LONG
            val weight = when {
                !isLong && coda == 0 -> 1
                (if (isLong) 1 else 0) + coda == 1 -> 2
                else -> 3
            }
            phoneIndex to weight
        }
        if (weights.size == 1) return weights.last().first
        if (weights.last().second == 3) return weights.last().first
        if (weights[weights.lastIndex - 1].second >= 2 || weights.size == 2) {
            return weights[weights.lastIndex - 1].first
        }
        return weights[weights.lastIndex - 2].first
    }

    private fun splitPhrases(value: String): List<PhrasePart> {
        val normalized = normalize(value)
        val chunks = Regex("([،,.؟?!:;؛…]+)").split(normalized)
        val matches = Regex("[،,.؟?!:;؛…]+").findAll(normalized).map { it.value }.toList()
        val output = mutableListOf<PhrasePart>()
        chunks.forEachIndexed { index, chunk ->
            val phrase = chunk.trim()
            val punctuation = matches.getOrNull(index)?.firstOrNull()?.toString().orEmpty()
            if (phrase.isNotEmpty()) {
                output += PhrasePart(phrase, punctuation)
            } else if (punctuation.isNotEmpty() && output.isNotEmpty() &&
                output.last().punctuation.isEmpty()
            ) {
                output[output.lastIndex] = output.last().copy(punctuation = punctuation)
            }
        }
        return output
    }

    private fun normalize(value: String): String {
        var text = Normalizer.normalize(value, Normalizer.Form.NFC).replace("ـ", "")
        text = text.replace(Regex("[\\\"'«»“”()\\[\\]{}<>*_~`]"), " ")
        text = text.replace(Regex("\\s*-\\s*"), " ")
        return text.replace(Regex("\\s+"), " ").trim()
    }

    private data class PhrasePart(val text: String, val punctuation: String)
    private data class LetterMarks(val letter: Char, val marks: MutableSet<Char>)
    private data class PhonePart(val phoneme: String, val optional: Boolean)
    private data class WordResult(val parts: MutableList<PhonePart>, val startsWithWasl: Boolean)

    companion object {
        private const val BOS = "<bos>"
        private const val EOS = "<eos>"
        private const val SPACE = "<sp>"
        private const val UNK = "<unk>"
        private const val MAX_PHRASE_CHARACTERS = 150

        private const val FATHA = 'َ'
        private const val DAMMA = 'ُ'
        private const val KASRA = 'ِ'
        private const val SUKUN = 'ْ'
        private const val SHADDA = 'ّ'
        private const val FATHATAN = 'ً'
        private const val DAMMATAN = 'ٌ'
        private const val KASRATAN = 'ٍ'
        private const val DAGGER = 'ٰ'

        private val MARKS = setOf(FATHA, DAMMA, KASRA, SUKUN, SHADDA, FATHATAN, DAMMATAN, KASRATAN, DAGGER)
        private val SHORT = mapOf(FATHA to "a", DAMMA to "u", KASRA to "i")
        private val TANWEEN = mapOf(FATHATAN to "a", DAMMATAN to "u", KASRATAN to "i")
        private val CONS = mapOf(
            'ء' to "ʔ", 'أ' to "ʔ", 'إ' to "ʔ", 'ؤ' to "ʔ", 'ئ' to "ʔ",
            'ب' to "b", 'ت' to "t", 'ث' to "θ", 'ج' to "dʒ", 'ح' to "ħ",
            'خ' to "x", 'د' to "d", 'ذ' to "ð", 'ر' to "r", 'ز' to "z",
            'س' to "s", 'ش' to "ʃ", 'ص' to "sˤ", 'ض' to "dˤ", 'ط' to "tˤ",
            'ظ' to "ðˤ", 'ع' to "ʕ", 'غ' to "ɣ", 'ف' to "f", 'ق' to "q",
            'ك' to "k", 'ل' to "l", 'م' to "m", 'ن' to "n", 'ه' to "h",
            'و' to "w", 'ي' to "j", 'ة' to "t"
        )
        private val SUN_LETTERS = "تثدذرزسشصضطظلن".toSet()
        private val EMPHATIC = setOf("sˤ", "dˤ", "tˤ", "ðˤ", "q", "lˤ")
        private val BACKING_BEFORE = setOf("x", "ɣ", "r")
        private val CONSONANTS = listOf(
            "b", "d", "dʒ", "dˤ", "f", "h", "j", "k", "l", "lˤ", "m", "n", "q",
            "r", "s", "sˤ", "t", "tˤ", "w", "x", "z", "ð", "ðˤ", "ħ", "ɣ", "ʃ",
            "ʔ", "ʕ", "θ"
        )
        private val VOWELS = listOf("a", "i", "u", "aː", "iː", "uː", "ɑ", "ɑː")
        private val LONG = setOf("aː", "iː", "uː", "ɑː")
        private val PUNCTUATION = listOf(",", ".", "?", "!", ";", ":", "…")
        private val SYMBOLS = listOf("<pad>", "<bos>", "<eos>", "<sp>", "<unk>") +
            PUNCTUATION + CONSONANTS + VOWELS
        private val SYMBOL_TO_ID = SYMBOLS.mapIndexed { index, value -> value to index }.toMap()
        private val PHONE_SET = (CONSONANTS + VOWELS).toSet()
        private val PUNCTUATION_MAP = mapOf(
            "،" to ",", "," to ",", "." to ".", "؟" to "?", "?" to "?",
            "!" to "!", "؛" to ";", ";" to ";", ":" to ":", "…" to "…"
        )
        private val LEXICON_PHONE_PATTERN = Regex("dʒ|sˤ|dˤ|tˤ|ðˤ|lˤ|[a-zʔʕħθðʃɣχ]ː?")
        private val LEXICON = mapOf(
            "هذا" to "haːðaː", "هذه" to "haːðihi", "هذان" to "haːðaːni",
            "هذين" to "haːðajni", "هؤلاء" to "haːʔulaːʔi", "ذلك" to "ðaːlika",
            "ذلكم" to "ðaːlikum", "تلك" to "tilka", "لكن" to "laːkin",
            "لكنه" to "laːkinnahu", "لكنها" to "laːkinnahaː", "لكنني" to "laːkinnaniː",
            "لكني" to "laːkinniː", "أولئك" to "ʔulaːʔika", "هكذا" to "haːkaðaː",
            "الله" to "ʔallˤaːh", "والله" to "wallˤaːhi", "بالله" to "billaːhi",
            "لله" to "lillaːhi", "الرحمن" to "ʔarraħmaːn", "إله" to "ʔilaːh",
            "طه" to "tˤaːhaː", "داود" to "daːwuːd", "عمرو" to "ʕamr",
            "مئة" to "miʔa", "مائة" to "miʔa"
        )
    }
}
