package org.onedroid.radiowave.app.speech

internal object ArabicNumberExpander {
    private val ones = listOf("صفر", "واحد", "اثنان", "ثلاثة", "أربعة", "خمسة", "ستة", "سبعة", "ثمانية", "تسعة")
    private val teens = listOf(
        "عشرة", "أحد عشر", "اثنا عشر", "ثلاثة عشر", "أربعة عشر",
        "خمسة عشر", "ستة عشر", "سبعة عشر", "ثمانية عشر", "تسعة عشر"
    )
    private val tens = listOf("", "", "عشرون", "ثلاثون", "أربعون", "خمسون", "ستون", "سبعون", "ثمانون", "تسعون")
    private val hundreds = listOf(
        "", "مائة", "مئتان", "ثلاثمائة", "أربعمائة",
        "خمسمائة", "ستمائة", "سبعمائة", "ثمانمائة", "تسعمائة"
    )
    private data class Scale(val value: Long, val singular: String, val dual: String, val plural: String)
    private val scales = listOf(
        Scale(1_000_000_000L, "مليار", "ملياران", "مليارات"),
        Scale(1_000_000L, "مليون", "مليونان", "ملايين"),
        Scale(1_000L, "ألف", "ألفان", "آلاف")
    )
    private val numberPattern = Regex("(-?)([0-9]{1,3}(?:[,٬][0-9]{3})+|[0-9]+)(?:[.٫]([0-9]+))?([ \\t]*[%٪])?")
    private val digitMap = mapOf(
        '٠' to '0', '١' to '1', '٢' to '2', '٣' to '3', '٤' to '4',
        '٥' to '5', '٦' to '6', '٧' to '7', '٨' to '8', '٩' to '9',
        '۰' to '0', '۱' to '1', '۲' to '2', '۳' to '3', '۴' to '4',
        '۵' to '5', '۶' to '6', '۷' to '7', '۸' to '8', '۹' to '9'
    )

    fun expand(text: String): String {
        val normalized = buildString(text.length) {
            text.forEach { append(digitMap[it] ?: it) }
        }
        return numberPattern.replace(normalized) { match ->
            val sign = match.groupValues[1]
            val whole = match.groupValues[2].replace(",", "").replace("٬", "")
            val fraction = match.groupValues[3]
            val percent = match.groupValues[4]
            var spoken = numberWords(whole.toLongOrNull() ?: 0L)
            if (fraction.isNotEmpty()) {
                val fractionWords = if (fraction.startsWith('0')) {
                    fraction.map { ones[it.digitToInt()] }.joinToString(" ")
                } else {
                    numberWords(fraction.toLongOrNull() ?: 0L)
                }
                spoken += " فاصلة $fractionWords"
            }
            if (sign.isNotEmpty()) spoken = "سالب $spoken"
            if (percent.isNotEmpty()) spoken += " في المائة"
            " $spoken "
        }.replace(Regex("[ \\t]+"), " ").trim()
    }

    private fun belowThousand(value: Int): String {
        val parts = mutableListOf<String>()
        val hundredsDigit = value / 100
        val remainder = value % 100
        if (hundredsDigit > 0) parts += hundreds[hundredsDigit]
        if (remainder > 0) {
            when {
                remainder < 10 -> parts += ones[remainder]
                remainder < 20 -> parts += teens[remainder - 10]
                else -> {
                    val tensDigit = remainder / 10
                    val onesDigit = remainder % 10
                    parts += if (onesDigit > 0) "${ones[onesDigit]} و${tens[tensDigit]}" else tens[tensDigit]
                }
            }
        }
        return parts.joinToString(" و")
    }

    private fun numberWords(value: Long): String {
        if (value == 0L) return ones[0]
        if (value >= 1_000_000_000_000L) {
            return value.toString().map { ones[it.digitToInt()] }.joinToString(" ")
        }
        var remainder = value
        val parts = mutableListOf<String>()
        for (scale in scales) {
            val amount = remainder / scale.value
            remainder %= scale.value
            if (amount == 0L) continue
            val scaleWord = when {
                amount == 1L -> scale.singular
                amount == 2L -> scale.dual
                amount <= 10L -> "${belowThousand(amount.toInt())} ${scale.plural}"
                else -> "${belowThousand(amount.toInt())} ${scale.singular}"
            }
            parts += scaleWord
        }
        if (remainder > 0L) parts += belowThousand(remainder.toInt())
        return parts.joinToString(" و")
    }
}
