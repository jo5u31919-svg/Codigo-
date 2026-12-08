package com.personal.precios

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

data class ProductPrice(
    val code: String,
    val usd: Double?,
    val bs: Double?,
    val cop: Double?,
    val updatedAt: Long,
    val name: String = ""
)

class PriceStorage(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun get(code: String): ProductPrice? {
        val normalized = normalizeCode(code)
        if (normalized.isEmpty()) return null
        val raw = prefs.getString(normalized, null) ?: return null
        return parseEntry(normalized, raw)
    }

    /**
     * Saves or updates product prices (USD, Bs, COP) and optional name using JSONObject in SharedPreferences.
     * Returns true if the code already existed.
     */
    fun saveOrUpdate(
        code: String,
        usd: Double?,
        bs: Double?,
        cop: Double?,
        name: String = "",
        timestamp: Long = System.currentTimeMillis()
    ): Boolean {
        val normalized = normalizeCode(code)
        require(normalized.isNotEmpty()) { "Code cannot be empty" }
        require(usd != null || bs != null || cop != null) { "At least one price is required" }

        val normalizedName = normalizeName(name)
        val existed = prefs.contains(normalized)
        val json = JSONObject().apply {
            if (usd != null) put(KEY_USD, usd)
            if (bs != null) put(KEY_BS, bs)
            if (cop != null) put(KEY_COP, cop)
            put(KEY_UPDATED_AT, timestamp)
            if (normalizedName.isNotEmpty()) {
                put(KEY_NAME, normalizedName)
            }
        }
        prefs.edit().putString(normalized, json.toString()).apply()
        return existed
    }

    fun restore(item: ProductPrice) {
        saveOrUpdate(
            code = item.code,
            usd = item.usd,
            bs = item.bs,
            cop = item.cop,
            name = item.name,
            timestamp = item.updatedAt
        )
    }

    fun delete(code: String) {
        val normalized = normalizeCode(code)
        if (normalized.isNotEmpty()) {
            prefs.edit().remove(normalized).apply()
        }
    }

    fun getAll(): List<ProductPrice> {
        return prefs.all.mapNotNull { (key, value) ->
            val raw = value as? String ?: return@mapNotNull null
            parseEntry(key, raw)
        }.sortedByDescending { it.updatedAt }
    }

    fun exportAsPlainText(items: List<ProductPrice> = getAll()): String {
        return items.joinToString(separator = "\n") { item ->
            val pricesText = formatSummary(item)
            if (item.name.isNotEmpty()) {
                "${item.code} (${item.name}) - $pricesText"
            } else {
                "${item.code} - $pricesText"
            }
        }
    }

    private fun parseEntry(code: String, raw: String): ProductPrice? {
        return try {
            val json = JSONObject(raw)
            val hasMultiCurrency = json.has(KEY_USD) || json.has(KEY_BS) || json.has(KEY_COP)

            val usd = if (hasMultiCurrency) {
                readOptionalDouble(json, KEY_USD)
            } else {
                readOptionalDouble(json, KEY_LEGACY_PRICE)
            }
            val bs = readOptionalDouble(json, KEY_BS)
            val cop = readOptionalDouble(json, KEY_COP)

            if (usd == null && bs == null && cop == null) {
                return null
            }

            val updatedAt = json.optLong(KEY_UPDATED_AT, 0L)
            val name = normalizeName(json.optString(KEY_NAME, ""))
            ProductPrice(
                code = code,
                usd = usd,
                bs = bs,
                cop = cop,
                updatedAt = updatedAt,
                name = name
            )
        } catch (_: Exception) {
            val fallbackPrice = raw.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
            ProductPrice(
                code = code,
                usd = fallbackPrice,
                bs = null,
                cop = null,
                updatedAt = 0L,
                name = ""
            )
        }
    }

    private fun readOptionalDouble(json: JSONObject, key: String): Double? {
        if (!json.has(key) || json.isNull(key)) return null
        val value = json.optDouble(key, Double.NaN)
        return if (value.isFinite() && value >= 0.0) value else null
    }

    companion object {
        private const val PREFS_NAME = "precios_por_codigo_prefs"
        private const val KEY_USD = "usd"
        private const val KEY_BS = "bs"
        private const val KEY_COP = "cop"
        private const val KEY_LEGACY_PRICE = "price"
        private const val KEY_NAME = "name"
        private const val KEY_UPDATED_AT = "updatedAt"

        private val copFormatter = DecimalFormat("#,##0.##", DecimalFormatSymbols(Locale.US))

        fun normalizeCode(raw: String): String = raw.trim()

        fun normalizeName(raw: String): String = raw.trim()

        fun parsePriceInput(raw: String): Double? {
            val sanitized = raw.trim().replace(',', '.')
            if (sanitized.isEmpty()) return null
            val value = sanitized.toDoubleOrNull() ?: return null
            return if (value.isFinite() && value >= 0.0) value else null
        }

        fun formatUsdAmount(price: Double): String = String.format(Locale.US, "$%.2f", price)

        fun formatBsAmount(price: Double): String = String.format(Locale.US, "%.2f", price)

        fun formatCopAmount(price: Double): String = "$${copFormatter.format(price)}"

        fun formatSummary(item: ProductPrice): String {
            val parts = buildList {
                item.usd?.let { add("USD ${formatUsdAmount(it)}") }
                item.bs?.let { add("Bs ${formatBsAmount(it)}") }
                item.cop?.let { add("COP ${formatCopAmount(it)}") }
            }
            return parts.joinToString(" • ")
        }

        fun formatEditableDecimal(price: Double): String {
            return String.format(Locale.US, "%.2f", price)
        }

        fun formatEditableCop(price: Double): String {
            return if (price % 1.0 == 0.0) {
                String.format(Locale.US, "%.0f", price)
            } else {
                String.format(Locale.US, "%.2f", price)
            }
        }
    }
}
