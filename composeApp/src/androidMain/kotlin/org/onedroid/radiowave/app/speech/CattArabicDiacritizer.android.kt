package org.onedroid.radiowave.app.speech

internal class CattArabicDiacritizer(
    private val runtime: OrtRuntimeBridge
) {
    fun diacritize(text: String): String {
        val arabicLetterCount = text.count { it in '\\u0621'..'\\u064A' }
        val harakatCount = text.count { it in HARAKAT }
        if (arabicLetterCount > 0 && harakatCount * 2 >= arabicLetterCount) return text
        val cleaned = cleanArabic(text)
        if (cleaned.isBlank()) return text

        val source = ArrayList<Long>(cleaned.length + 2)
        source += BOS_ID
        cleaned.forEach { character ->
            val buckwalter = ARABIC_TO_BUCKWALTER[character] ?: return@forEach
            val token = LETTER_TO_ID[buckwalter] ?: return@forEach
            source += token.toLong()
        }
        source += EOS_ID
        if (source.size <= 2) return text

        val sourceIds = source.toLongArray()
        val encoded = runtime.runCattEncoder(sourceIds)
        val target = ArrayList<Long>(sourceIds.size)
        target += BOS_ID

        for (step in 0 until sourceIds.size - 1) {
            val targetIds = target.toLongArray()
            val decoded = runtime.runCattDecoder(targetIds, encoded, sourceIds.size)
            val logits = decoded[0][targetIds.lastIndex]
            val nextToken = logits.indices.maxByOrNull { logits[it] } ?: NT_ID.toInt()
            target += nextToken.toLong()
            if (sourceIds[step] == SPACE_ID) target[step] = NT_ID
        }

        return decode(sourceIds, target.toLongArray())
    }

    private fun decode(source: LongArray, target: LongArray): String {
        val letters = source.map { LETTERS[it.toInt()] }
            .filterNot { it == PAD || it == BOS || it == EOS }
        val tags = target.mapIndexed { index, id ->
            when {
                index != 0 && id == BOS_ID -> NT_ID
                index != target.lastIndex && id == EOS_ID -> NT_ID
                else -> id
            }
        }.filterNot { it == BOS_ID || it == EOS_ID || it == 0L }

        return buildString {
            letters.zip(tags).forEach { (letter, tagId) ->
                append(BUCKWALTER_TO_ARABIC[letter] ?: letter)
                append(tagToArabic(tagId.toInt()))
            }
        }
    }

    private fun tagToArabic(id: Int): String = when (TASHKEEL.getOrNull(id)) {
        "<NT>", "<PAD>", "<BOS>", "<EOS>", null -> ""
        "<SD>" -> "ُّ"
        "<SDD>" -> "ٌّ"
        "<SF>" -> "َّ"
        "<SFF>" -> "ًّ"
        "<SK>" -> "ِّ"
        "<SKK>" -> "ٍّ"
        "F" -> "ً"
        "K" -> "ٍ"
        "N" -> "ٌ"
        "a" -> "َ"
        "i" -> "ِ"
        "o" -> "ْ"
        "u" -> "ُ"
        "~" -> "ّ"
        else -> ""
    }

    private fun cleanArabic(value: String): String {
        val normalized = value.replace("ـ", "").replace("ٱ", "ا")
        return normalized.filter { character ->
            character == ' ' ||
                character in '\u0621'..'\u063A' ||
                character in '\u0640'..'\u0652' ||
                character == '\u0670' ||
                character == '\u0671' ||
                character in '\uFEF5'..'\uFEFC'
        }.replace(Regex("\\s+"), " ").trim()
    }

    companion object {
        private const val PAD = "<PAD>"
        private const val BOS = "<BOS>"
        private const val EOS = "<EOS>"
        private const val NT_ID = 3L
        private const val SPACE_ID = 3L
        private const val BOS_ID = 1L
        private const val EOS_ID = 2L

        private val HARAKAT = setOf('َ', 'ُ', 'ِ', 'ْ', 'ّ', 'ً', 'ٌ', 'ٍ', 'ٰ')

        // CATT's Buckwalter character order is part of the published ONNX model contract.
        private val LETTERS = listOf(
            PAD, BOS, EOS, " ", "$", "&", "'", "*", "<", ">", "A", "D", "E", "H",
            "S", "T", "Y", "Z", "b", "d", "f", "g", "h", "j", "k", "l", "m", "n",
            "p", "q", "r", "s", "t", "v", "w", "x", "y", "z", "|", "}", "<MASK>"
        )
        private val LETTER_TO_ID = LETTERS.mapIndexed { index, value -> value to index.toLong() }.toMap()

        private val TASHKEEL = listOf(
            "<PAD>", "<BOS>", "<EOS>", "<NT>", "<SD>", "<SDD>", "<SF>", "<SFF>",
            "<SK>", "<SKK>", "F", "K", "N", "a", "i", "o", "u", "~"
        )

        private val ARABIC_TO_BUCKWALTER = mapOf(
            'ء' to "'", 'آ' to "|", 'أ' to ">", 'ؤ' to "&", 'إ' to "<", 'ئ' to "}",
            'ا' to "A", 'ب' to "b", 'ة' to "p", 'ت' to "t", 'ث' to "v", 'ج' to "j",
            'ح' to "H", 'خ' to "x", 'د' to "d", 'ذ' to "*", 'ر' to "r", 'ز' to "z",
            'س' to "s", 'ش' to "$", 'ص' to "S", 'ض' to "D", 'ط' to "T", 'ظ' to "Z",
            'ع' to "E", 'غ' to "g", 'ف' to "f", 'ق' to "q", 'ك' to "k", 'ل' to "l",
            'م' to "m", 'ن' to "n", 'ه' to "h", 'و' to "w", 'ى' to "Y", 'ي' to "y",
            ' ' to " "
        )

        private val BUCKWALTER_TO_ARABIC = mapOf(
            "'" to "ء", "|" to "آ", ">" to "أ", "&" to "ؤ", "<" to "إ", "}" to "ئ",
            "A" to "ا", "b" to "ب", "p" to "ة", "t" to "ت", "v" to "ث", "j" to "ج",
            "H" to "ح", "x" to "خ", "d" to "د", "*" to "ذ", "r" to "ر", "z" to "ز",
            "s" to "س", "$" to "ش", "S" to "ص", "D" to "ض", "T" to "ط", "Z" to "ظ",
            "E" to "ع", "g" to "غ", "f" to "ف", "q" to "ق", "k" to "ك", "l" to "ل",
            "m" to "م", "n" to "ن", "h" to "ه", "w" to "و", "Y" to "ى", "y" to "ي",
            " " to " "
        )
    }
}
