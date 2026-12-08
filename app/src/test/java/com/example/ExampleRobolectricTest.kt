package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.personal.precios.PriceStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  private lateinit var context: Context
  private lateinit var storage: PriceStorage

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    context.getSharedPreferences("precios_por_codigo_prefs", Context.MODE_PRIVATE)
      .edit()
      .clear()
      .commit()
    storage = PriceStorage(context)
  }

  @Test
  fun `read string from context`() {
    val appName = context.getString(R.string.app_name)
    assertEquals("Precios por Código", appName)
  }

  @Test
  fun `save lookup update and delete product with three currencies`() {
    val existedInitial = storage.saveOrUpdate(
      code = "7501055300075",
      usd = 2.50,
      bs = 125.00,
      cop = 10500.0,
      name = "Leche 1L",
      timestamp = 1000L
    )
    assertFalse(existedInitial)

    val loaded = storage.get("7501055300075")
    assertNotNull(loaded)
    assertEquals(2.50, loaded!!.usd!!, 0.001)
    assertEquals(125.00, loaded.bs!!, 0.001)
    assertEquals(10500.0, loaded.cop!!, 0.001)
    assertEquals("Leche 1L", loaded.name)

    val existedUpdate = storage.saveOrUpdate(
      code = "7501055300075",
      usd = 2.75,
      bs = null,
      cop = 11000.0,
      name = "Leche Entera 1L",
      timestamp = 2000L
    )
    assertTrue(existedUpdate)
    val updated = storage.get("7501055300075")!!
    assertEquals(2.75, updated.usd!!, 0.001)
    assertNull(updated.bs)
    assertEquals(11000.0, updated.cop!!, 0.001)
    assertEquals("Leche Entera 1L", updated.name)

    val plainText = storage.exportAsPlainText()
    assertEquals("7501055300075 (Leche Entera 1L) - USD $2.75 • COP $11,000", plainText)

    storage.delete("7501055300075")
    assertNull(storage.get("7501055300075"))
  }

  @Test
  fun `read legacy single-price JSON and raw entries`() {
    val prefs = context.getSharedPreferences("precios_por_codigo_prefs", Context.MODE_PRIVATE)
    prefs.edit()
      .putString("LEGACY-JSON", """{"price":18.5,"updatedAt":400,"name":"Harina"}""")
      .putString("LEGACY-RAW", "9.25")
      .commit()

    val legacyJson = storage.get("LEGACY-JSON")!!
    assertEquals(18.5, legacyJson.usd!!, 0.001)
    assertNull(legacyJson.bs)
    assertNull(legacyJson.cop)
    assertEquals("Harina", legacyJson.name)

    val legacyRaw = storage.get("LEGACY-RAW")!!
    assertEquals(9.25, legacyRaw.usd!!, 0.001)
    assertNull(legacyRaw.bs)
    assertNull(legacyRaw.cop)
  }

  @Test
  fun `parsePriceInput handles comma and dot decimals`() {
    assertEquals(15.75, PriceStorage.parsePriceInput("15,75")!!, 0.001)
    assertEquals(15.75, PriceStorage.parsePriceInput("15.75")!!, 0.001)
    assertNull(PriceStorage.parsePriceInput(""))
    assertNull(PriceStorage.parsePriceInput("-5"))
  }

  @Test
  fun `parseLines extracts consultor name code usd bs and cop`() {
    val lines = listOf(
      "CONSULTOR DE PRECIOS",
      "HARINA PAN BLANCA 1KG",
      "Código: 7591001001012",
      "USD $1.66",
      "Bs 1.451,93",
      "COP$ 4.500,98"
    )
    val parsed = com.personal.precios.ConsultorOcrParser.parseLines(lines)
    assertEquals("7591001001012", parsed.code)
    assertEquals("HARINA PAN BLANCA 1KG", parsed.name)
    assertEquals(1.66, parsed.usd!!, 0.001)
    assertEquals(1451.93, parsed.bs!!, 0.001)
    assertEquals(4500.98, parsed.cop!!, 0.001)
  }

  @Test
  fun `parseLines handles standalone digits and split currency lines`() {
    val lines = listOf(
      "ACEITE VEGETAL 900ML",
      "7501055300075",
      "\$USD",
      "2,45",
      "Bs.",
      "1.890,50",
      "COP",
      "9.800"
    )
    val parsed = com.personal.precios.ConsultorOcrParser.parseLines(lines)
    assertEquals("7501055300075", parsed.code)
    assertEquals("ACEITE VEGETAL 900ML", parsed.name)
    assertEquals(2.45, parsed.usd!!, 0.001)
    assertEquals(1890.50, parsed.bs!!, 0.001)
    assertEquals(9800.0, parsed.cop!!, 0.001)
  }
}
