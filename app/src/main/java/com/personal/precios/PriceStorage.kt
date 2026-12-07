package com.personal.precios

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject
import java.util.Locale

data class ProductPrice(
    val code: String,
    val price: Double,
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
     * Saves or updates a product price and optional name using JSONObject in SharedPreferences.
     * Returns true if the code already existed.
     */
    fun saveOrUpdate(
        code: String,
        price: Double,
        name: String = "",
        timestamp: Long = System.currentTimeMillis()
    ): Boolean {
        val normalized = normalizeCode(code)
        require(normalized.isNotEmpty()) { "Code cannot be empty" }
        val normalizedName = normalizeName(name)
        val existed = prefs.contains(normalized)
        val json = JSONObject().apply {
            put(KEY_PRICE, price)
            put(KEY_UPDATED_AT, timestamp)
            if (normalizedName.isNotEmpty()) {
                put(KEY_NAME, normalizedName)
            }
        }
        prefs.edit().putString(normalized, json.toString()).apply()
        return existed
    }

    fun restore(item: ProductPrice) {
        saveOrUpdate(item.code, item.price, item.name, item.updatedAt)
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
            if (item.name.isNotEmpty()) {
                "${item.code} (${item.name}) - ${formatCurrency(item.price)}"
            } else {
                "${item.code} - ${formatCurrency(item.price)}"
            }
        }
    }

    private fun parseEntry(code: String, raw: String): ProductPrice? {
        return try {
            val json = JSONObject(raw)
            val price = json.getDouble(KEY_PRICE)
            val updatedAt = json.optLong(KEY_UPDATED_AT, 0L)
            val name = normalizeName(json.optString(KEY_NAME, ""))
            ProductPrice(code = code, price = price, updatedAt = updatedAt, name = name)
        } catch (_: Exception) {
            val fallbackPrice = raw.toDoubleOrNull() ?: return null
            ProductPrice(code = code, price = fallbackPrice, updatedAt = 0L, name = "")
        }
    }

    companion object {
        private const val PREFS_NAME = "precios_por_codigo_prefs"
        private const val KEY_PRICE = "price"
        private const val KEY_NAME = "name"
        private const val KEY_UPDATED_AT = "updatedAt"

        fun normalizeCode(raw: String): String = raw.trim()

        fun normalizeName(raw: String): String = raw.trim()

        fun parsePriceInput(raw: String): Double? {
            val sanitized = raw.trim().replace(',', '.')
            if (sanitized.isEmpty()) return null
            val value = sanitized.toDoubleOrNull() ?: return null
            return if (value.isFinite() && value >= 0.0) value else null
        }

        fun formatCurrency(price: Double): String {
            return String.format(Locale.US, "$%.2f", price)
        }

        fun formatEditablePrice(price: Double): String {
            return String.format(Locale.US, "%.2f", price)
        }
    }
}
