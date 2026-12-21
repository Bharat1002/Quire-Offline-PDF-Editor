package com.quire.pdf.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates AOT Baseline Profiles & Startup Profiles for Quire: Offline PDF Editor
 * on Android 15+ (API 35/36) devices.
 *
 * Run on a connected API 35/36 device or emulator via:
 *   .\gradlew.bat :app:generateReleaseBaselineProfile
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    @Test
    fun generateStartupAndCoreNavigationProfile() {
        rule.collect(
            packageName = TARGET_PACKAGE,
            includeInStartupProfile = true,
        ) {
            pressHome()
            startActivityAndWait()

            // Wait for Home dashboard primary CTA to settle
            device.wait(Until.hasObject(By.text("Open PDF")), UI_TIMEOUT_MS)

            // Exercise Quick Tools horizontal strip & Notes-to-PDF editor journey
            device.findObject(By.text("Notes to PDF"))?.let { notesTile ->
                notesTile.click()
                device.waitForIdle()
                device.pressBack()
                device.wait(Until.hasObject(By.text("Open PDF")), UI_TIMEOUT_MS)
            }

            // Exercise Settings & Live Privacy Proof Card journey
            device.findObject(By.desc("Settings"))?.let { settingsButton ->
                settingsButton.click()
                device.wait(Until.hasObject(By.text("Privacy Proof")), UI_TIMEOUT_MS)
                device.findObject(By.scrollable(true))?.fling(Direction.DOWN)
                device.waitForIdle()
                device.pressBack()
                device.wait(Until.hasObject(By.text("Open PDF")), UI_TIMEOUT_MS)
            }

            // Exercise Home vertical scroll & filter chips
            device.findObject(By.text("Favorites"))?.click()
            device.waitForIdle()
            device.findObject(By.text("All"))?.click()
            device.waitForIdle()
        }
    }

    private companion object {
        const val TARGET_PACKAGE = "com.quire.pdf"
        const val UI_TIMEOUT_MS = 5_000L
    }
}
