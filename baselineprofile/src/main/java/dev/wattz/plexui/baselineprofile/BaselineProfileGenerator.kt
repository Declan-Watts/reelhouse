package dev.wattz.plexui.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates app-specific Startup + Baseline Profiles on a signed-in TV emulator or device:
 *   JAVA_HOME=$HOME/tools/jdk-21 ./gradlew :app:generatePreviewBaselineProfile
 *
 * Split into two journeys so `startup-prof.txt` stays surgical (cold start only) while
 * `baseline-prof.txt` covers Home, Detail/Title, and Browse hot paths without polluting DEX startup layout.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    private val targetPackage: String
        get() = InstrumentationRegistry.getArguments()
            .getString("targetAppId")
            ?: "dev.wattz.reelhouse"

    @Test
    fun generateStartup() {
        rule.collect(
            packageName = targetPackage,
            includeInStartupProfile = true,
        ) {
            pressHome()
            startActivityAndWait()
            device.waitForIdle(5_000)
        }
    }

    @Test
    fun generateJourney() {
        rule.collect(
            packageName = targetPackage,
            includeInStartupProfile = false,
        ) {
            pressHome()
            startActivityAndWait()
            device.waitForIdle(5_000)

            // Browse Home rows vertically and horizontally.
            device.pressDPadDown()
            device.waitForIdle(600)
            repeat(4) {
                device.pressDPadRight()
                device.waitForIdle(250)
            }
            device.pressDPadDown()
            device.waitForIdle(600)

            // Open a title page and return to Home.
            device.pressDPadCenter()
            device.waitForIdle(2_000)
            device.pressBack()
            device.waitForIdle(1_000)

            // Move to TopTabs, switch to Browse, and open a genre grid.
            device.pressBack()
            device.waitForIdle(500)
            device.pressDPadRight()
            device.waitForIdle(2_500)
            device.pressDPadDown()
            device.waitForIdle(400)
            device.pressDPadDown()
            device.waitForIdle(400)
            device.pressDPadCenter()
            device.waitForIdle(2_000)
            device.pressBack()
            device.waitForIdle(800)
        }
    }
}
