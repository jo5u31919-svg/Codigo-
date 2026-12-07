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
  fun `save lookup update and delete product price with optional name`() {
    val existedInitial = storage.saveOrUpdate("7501055300075", 24.50, name = "Leche 1L", timestamp = 1000L)
    assertFalse(existedInitial)

    val loaded = storage.get("7501055300075")
    assertNotNull(loaded)
    assertEquals(24.50, loaded!!.price, 0.001)
    assertEquals("Leche 1L", loaded.name)

    val existedUpdate = storage.saveOrUpdate("7501055300075", 29.90, name = "Leche Entera 1L", timestamp = 2000L)
    assertTrue(existedUpdate)
    val updated = storage.get("7501055300075")!!
    assertEquals(29.90, updated.price, 0.001)
    assertEquals("Leche Entera 1L", updated.name)

    val plainText = storage.exportAsPlainText()
    assertEquals("7501055300075 (Leche Entera 1L) - $29.90", plainText)

    storage.delete("7501055300075")
    assertNull(storage.get("7501055300075"))
  }

  @Test
  fun `save without name and read legacy entry without name`() {
    storage.saveOrUpdate("SKU-01", 12.0, timestamp = 500L)
    val withoutName = storage.get("SKU-01")!!
    assertEquals("", withoutName.name)
    assertEquals(12.0, withoutName.price, 0.001)

    // Simulate legacy SharedPreferences JSON entry without "name" key
    context.getSharedPreferences("precios_por_codigo_prefs", Context.MODE_PRIVATE)
      .edit()
      .putString("LEGACY-1", """{"price":18.5,"updatedAt":400}""")
      .commit()

    val legacy = storage.get("LEGACY-1")!!
    assertEquals(18.5, legacy.price, 0.001)
    assertEquals("", legacy.name)
  }

  @Test
  fun `parsePriceInput handles comma and dot decimals`() {
    assertEquals(15.75, PriceStorage.parsePriceInput("15,75")!!, 0.001)
    assertEquals(15.75, PriceStorage.parsePriceInput("15.75")!!, 0.001)
    assertNull(PriceStorage.parsePriceInput(""))
    assertNull(PriceStorage.parsePriceInput("-5"))
  }
}
