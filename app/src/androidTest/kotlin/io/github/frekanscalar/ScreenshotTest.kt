package io.github.frekanscalar

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.frekanscalar.convert.ConvertState
import io.github.frekanscalar.convert.Item
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runners.model.Statement
import org.junit.runner.RunWith
import java.io.File

/** Sekmelerin ekran görüntüsünü alır (CI çıktısı olarak indirilir). */
@RunWith(AndroidJUnit4::class)
class ScreenshotTest {
    // İzin penceresi arayüzü örtmesin diye etkinlikten önce verilir.
    @get:Rule(order = 0)
    val permissions = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                grantPermissions()
                base.evaluate()
            }
        }
    }

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private fun shot(name: String) {
        compose.waitForIdle()
        Thread.sleep(800)
        val folder = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
        val label = InstrumentationRegistry.getArguments().getString("screen") ?: "telefon"
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(folder, "$label-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun tabs() {
        compose.runOnUiThread {
            ConvertState.items.clear()
            ConvertState.items.add(Item(Uri.parse("content://ornek/1"), "Örnek Parça.mp3", 215_000))
        }
        shot("1-cevir")
        compose.onNodeWithText("Müzik").performClick()
        shot("2-muzik")
        compose.onNodeWithText("Çevrilenler").performClick()
        shot("3-cevrilenler")
        compose.runOnUiThread { ConvertState.items.clear() }
    }
}
