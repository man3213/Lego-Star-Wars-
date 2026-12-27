package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.GraphicsSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertTrue("Expected non-blank app_name", appName.isNotBlank())
    assertEquals("Lego Star Wars III", appName)
  }

  @Test
  fun `default fps matches native lego star wars 3 psp 30 fps`() {
    val defaults = GraphicsSettings()
    assertEquals(30, defaults.targetFps)
    assertEquals("0", defaults.frameskip)
  }
}
