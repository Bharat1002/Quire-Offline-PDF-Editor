package com.quire.pdf.baselineprofile

import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Measures real-device Cold Start TTID and Compose frame pacing (60/120 Hz)
 * comparing uncompiled vs Baseline-Profile-compiled execution on Android 15/16.
 *
 * Run via:
 *   .\gradlew.bat :baselineprofile:connectedBenchmarkReleaseAndroidTest
 */
@RunWith(AndroidJUnit4::class)
class StartupAndScrollBenchmark {

    @get:Rule
    val benchmarkRule = MacrobenchmarkRule()

    @Test
    fun startupColdCompilationNone() = measureColdStartup(CompilationMode.None())

    @Test
    fun startupColdCompilationBaselineProfile() = measureColdStartup(CompilationMode.Partial())

    @Test
    fun homeAndSettingsFramePacing() {
        benchmarkRule.measureRepeated(
            packageName = TARGET_PACKAGE,
            metrics = listOf(FrameTimingMetric()),
            compilationMode = CompilationMode.Partial(),
            iterations = 5,
            startupMode = StartupMode.WARM,
            setupBlock = {
                pressHome()
                startActivityAndWait()
                device.wait(Until.hasObject(By.text("Open PDF")), UI_TIMEOUT_MS)
            },
        ) {
            device.findObject(By.desc("Settings"))?.let { settingsButton ->
                settingsButton.click()
                device.waitForIdle()
                device.findObject(By.scrollable(true))?.let { list ->
                    list.setGestureMargin(device.displayWidth / 5)
                    list.fling(Direction.DOWN)
                    device.waitForIdle()
                    list.fling(Direction.UP)
                    device.waitForIdle()
                }
                device.pressBack()
                device.waitForIdle()
            }
        }
    }

    private fun measureColdStartup(compilationMode: CompilationMode) {
        benchmarkRule.measureRepeated(
            packageName = TARGET_PACKAGE,
            metrics = listOf(StartupTimingMetric()),
            compilationMode = compilationMode,
            iterations = 5,
            startupMode = StartupMode.COLD,
        ) {
            pressHome()
            startActivityAndWait()
            device.wait(Until.hasObject(By.text("Open PDF")), UI_TIMEOUT_MS)
        }
    }

    private companion object {
        const val TARGET_PACKAGE = "com.quire.pdf"
        const val UI_TIMEOUT_MS = 5_000L
    }
}
