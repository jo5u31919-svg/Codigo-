package com.personal.precios

import com.google.mlkit.vision.text.Text
import kotlin.math.abs
import kotlin.math.max

data class OcrConsultorResult(
    val code: String = "",
    val name: String = "",
    val usd: Double? = null,
    val bs: Double? = null,
    val cop: Double? = null
) {
    val hasAnyData: Boolean
        get() = code.isNotEmpty() || name.isNotEmpty() || usd != null || bs != null || cop != null
}

object ConsultorOcrParser {

    private val CODE_LABEL_REGEX = Regex(
        """(?i)(?:c[oó]digo|cod\.?|ean|upc|sku|barra)\s*[:=\-]?\s*([A-Za-z0-9-]{4,20})"""
    )
    private val CODE_LABEL_ONLY_REGEX = Regex(
        """(?i)^(?:c[oó]digo|cod\.?|ean|upc|sku|barra)\s*[:=\-]?$"""
    )
    private val DIGITS_6_TO_15_REGEX = Regex("""\b(\d{6,15})\b""")

    private val USD_REGEX = Regex(
        """(?i)(?:\$?\s*USD|\$\s*US|US\s*\$)\s*[:=\-]?\s*\$?\s*([0-9][0-9.,]*)"""
    )
    private val USD_TRAILING_REGEX = Regex(
        """\$?\s*([0-9][0-9.,]*)\s*(?i)(?:\$?\s*USD|US\$)"""
    )
    private val USD_LABEL_ONLY_REGEX = Regex("""(?i)^(?:\$?\s*USD|\$\s*US|US\$)\s*[:=\-]?$""")

    private val BS_REGEX = Regex(
        """(?i)(?:Bs\.?\s*S\.?|Bs\.?|VES|VEF)\s*[:=\-]?\s*\$?\s*([0-9][0-9.,]*)"""
    )
    private val BS_TRAILING_REGEX = Regex(
        """([0-9][0-9.,]*)\s*(?i)(?:Bs\.?\s*S\.?|Bs\.?|VES|VEF)\b"""
    )
    private val BS_LABEL_ONLY_REGEX = Regex("""(?i)^(?:Bs\.?\s*S\.?|Bs\.?|VES|VEF)\s*[:=\-]?$""")

    private val COP_REGEX = Regex(
        """(?i)(?:COP\s*\$?|\$\s*COP)\s*[:=\-]?\s*\$?\s*([0-9][0-9.,]*)"""
    )
    private val COP_TRAILING_REGEX = Regex(
        """\$?\s*([0-9][0-9.,]*)\s*(?i)(?:COP\s*\$?|\$\s*COP)"""
    )
    private val COP_LABEL_ONLY_REGEX = Regex("""(?i)^(?:COP\s*\$?|\$\s*COP)\s*[:=\-]?$""")

    private val STANDALONE_AMOUNT_REGEX = Regex("""^\s*[$]?\s*([0-9][0-9.,]*)\s*$""")
    private val PRODUCT_PREFIX_REGEX = Regex("""(?i)^(?:producto|nombre|art[ií]culo|descripci[oó]n)\s*[:=\-]\s*""")
    private val LETTERS_REGEX = Regex("""[A-Za-zÁÉÍÓÚÜÑáéíóúüñ]{2,}""")

    private val IGNORED_HEADERS = setOf(
        "CONSULTOR",
        "CONSULTOR DE PRECIOS",
        "CONSULTA DE PRECIO",
        "CONSULTA DE PRECIOS",
        "VERIFICADOR",
        "VERIFICADOR DE PRECIOS",
        "PRECIO",
        "PRECIOS",
        "BIENVENIDO",
        "ESCANEE EL CODIGO",
        "ESCANEE EL CÓDIGO"
    )

    fun parseVisionText(visionText: Text): OcrConsultorResult {
        val lines = extractLinesInVisualOrder(visionText)
        return parseLines(lines)
    }

    fun extractLinesInVisualOrder(visionText: Text): List<String> {
        val rawLines = visionText.textBlocks
            .flatMap { it.lines }
            .filter { it.text.isNotBlank() }

        if (rawLines.isEmpty()) {
            return visionText.text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        }

        val sorted = rawLines.sortedWith(
            compareBy<Text.Line>(
                { it.boundingBox?.top ?: Int.MAX_VALUE },
                { it.boundingBox?.left ?: Int.MAX_VALUE }
            )
        )

        val rows = mutableListOf<MutableList<Text.Line>>()
        for (line in sorted) {
            val box = line.boundingBox
            if (box == null || rows.isEmpty()) {
                rows.add(mutableListOf(line))
                continue
            }

            val lastRow = rows.last()
            val refBox = lastRow.first().boundingBox
            if (refBox == null) {
                rows.add(mutableListOf(line))
                continue
            }

            val lineCenterY = (box.top + box.bottom) / 2.0
            val refCenterY = (refBox.top + refBox.bottom) / 2.0
            val tolerance = max(box.height(), refBox.height()) * 0.55

            if (abs(lineCenterY - refCenterY) <= tolerance) {
                lastRow.add(line)
            } else {
                rows.add(mutableListOf(line))
            }
        }

        return rows.map { row ->
            row.sortedBy { it.boundingBox?.left ?: Int.MAX_VALUE }
                .joinToString(" ") { it.text.trim() }
                .trim()
        }.filter { it.isNotEmpty() }
    }

    fun parseLines(rawLines: List<String>): OcrConsultorResult {
        val lines = rawLines.map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return OcrConsultorResult()

        val (code, codeLineIndex) = extractCodeAndLineIndex(lines)
        val name = extractProductName(lines, codeLineIndex)
        val usd = extractCurrency(
            lines = lines,
            leadingRegex = USD_REGEX,
            trailingRegex = USD_TRAILING_REGEX,
            labelOnlyRegex = USD_LABEL_ONLY_REGEX,
            threeDigitsDotAsThousands = false
        )
        val bs = extractCurrency(
            lines = lines,
            leadingRegex = BS_REGEX,
            trailingRegex = BS_TRAILING_REGEX,
            labelOnlyRegex = BS_LABEL_ONLY_REGEX,
            threeDigitsDotAsThousands = true
        )
        val cop = extractCurrency(
            lines = lines,
            leadingRegex = COP_REGEX,
            trailingRegex = COP_TRAILING_REGEX,
            labelOnlyRegex = COP_LABEL_ONLY_REGEX,
            threeDigitsDotAsThousands = true
        )

        return OcrConsultorResult(
            code = code,
            name = name,
            usd = usd,
            bs = bs,
            cop = cop
        )
    }

    private fun extractCodeAndLineIndex(lines: List<String>): Pair<String, Int> {
        // 1) Explicit "Código:" / "EAN:" / "SKU:" label on same line
        for (i in lines.indices) {
            val line = lines[i]
            val match = CODE_LABEL_REGEX.find(line)
            if (match != null) {
                val candidate = match.groupValues[1].trim()
                if (candidate.isNotEmpty()) {
                    return candidate to i
                }
            }
            if (CODE_LABEL_ONLY_REGEX.matches(line) && i + 1 < lines.size) {
                val nextMatch = DIGITS_6_TO_15_REGEX.find(lines[i + 1])
                if (nextMatch != null) {
                    return nextMatch.groupValues[1] to (i + 1)
                }
            }
        }

        // 2) Standalone 6..15 digit sequence on non-currency lines
        for (i in lines.indices) {
            val line = lines[i]
            if (isCurrencyLine(line)) continue
            val match = DIGITS_6_TO_15_REGEX.find(line)
            if (match != null) {
                return match.groupValues[1] to i
            }
        }

        // 3) Fallback across all lines
        for (i in lines.indices) {
            val match = DIGITS_6_TO_15_REGEX.find(lines[i])
            if (match != null) {
                return match.groupValues[1] to i
            }
        }

        return "" to -1
    }

    private fun extractProductName(lines: List<String>, codeLineIndex: Int): String {
        val searchStart = if (codeLineIndex > 0) codeLineIndex - 1 else lines.lastIndex
        for (i in searchStart downTo 0) {
            val cleaned = lines[i]
                .replace(PRODUCT_PREFIX_REGEX, "")
                .trim()
            if (cleaned.isEmpty()) continue
            if (isCurrencyLine(cleaned)) continue
            if (CODE_LABEL_REGEX.containsMatchIn(cleaned) || CODE_LABEL_ONLY_REGEX.matches(cleaned)) continue
            if (DIGITS_6_TO_15_REGEX.matches(cleaned)) continue
            if (IGNORED_HEADERS.contains(cleaned.uppercase())) continue
            if (!LETTERS_REGEX.containsMatchIn(cleaned)) continue
            return cleaned
        }
        return ""
    }

    private fun extractCurrency(
        lines: List<String>,
        leadingRegex: Regex,
        trailingRegex: Regex,
        labelOnlyRegex: Regex,
        threeDigitsDotAsThousands: Boolean
    ): Double? {
        for (i in lines.indices) {
            val line = lines[i]

            leadingRegex.find(line)?.let { match ->
                parseFlexibleAmount(match.groupValues[1], threeDigitsDotAsThousands)?.let { return it }
            }

            trailingRegex.find(line)?.let { match ->
                parseFlexibleAmount(match.groupValues[1], threeDigitsDotAsThousands)?.let { return it }
            }

            if (labelOnlyRegex.matches(line) && i + 1 < lines.size) {
                val nextMatch = STANDALONE_AMOUNT_REGEX.find(lines[i + 1])
                if (nextMatch != null) {
                    parseFlexibleAmount(nextMatch.groupValues[1], threeDigitsDotAsThousands)?.let { return it }
                }
            }
        }
        return null
    }

    private fun isCurrencyLine(line: String): Boolean {
        return USD_REGEX.containsMatchIn(line) ||
            USD_TRAILING_REGEX.containsMatchIn(line) ||
            USD_LABEL_ONLY_REGEX.matches(line) ||
            BS_REGEX.containsMatchIn(line) ||
            BS_TRAILING_REGEX.containsMatchIn(line) ||
            BS_LABEL_ONLY_REGEX.matches(line) ||
            COP_REGEX.containsMatchIn(line) ||
            COP_TRAILING_REGEX.containsMatchIn(line) ||
            COP_LABEL_ONLY_REGEX.matches(line)
    }

    /**
     * Parses numbers formatted in US (1.66 / 1,451.93) or Spanish/LatAm (1,66 / 1.451,93 / 4.500,98).
     */
    fun parseFlexibleAmount(raw: String, threeDigitsDotAsThousands: Boolean = false): Double? {
        val cleaned = raw.trim().replace(" ", "")
        if (cleaned.isEmpty()) return null

        val lastDot = cleaned.lastIndexOf('.')
        val lastComma = cleaned.lastIndexOf(',')

        val normalized = when {
            lastDot >= 0 && lastComma >= 0 -> {
                if (lastComma > lastDot) {
                    // Format like 1.451,93 or 4.500,98
                    cleaned.replace(".", "").replace(',', '.')
                } else {
                    // Format like 1,451.93
                    cleaned.replace(",", "")
                }
            }
            lastComma >= 0 -> {
                val commaCount = cleaned.count { it == ',' }
                if (commaCount > 1 || (cleaned.length - lastComma - 1 == 3 && !cleaned.startsWith("0,"))) {
                    // Format like 4,500 or 1,250,000
                    cleaned.replace(",", "")
                } else {
                    // Format like 1,66 or 1451,93
                    cleaned.replace(',', '.')
                }
            }
            lastDot >= 0 -> {
                val dotCount = cleaned.count { it == '.' }
                if (dotCount > 1) {
                    // Format like 1.451.930
                    cleaned.replace(".", "")
                } else if (threeDigitsDotAsThousands && cleaned.length - lastDot - 1 == 3) {
                    // Format like 4.500 in COP or Bs
                    cleaned.replace(".", "")
                } else {
                    // Format like 1.66
                    cleaned
                }
            }
            else -> cleaned
        }

        val value = normalized.toDoubleOrNull() ?: return null
        return if (value.isFinite() && value >= 0.0) value else null
    }
}
