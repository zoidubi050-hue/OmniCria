package com.example

import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExampleInstrumentedTest {

    @Test
    fun useAppContext() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals(BuildConfig.APPLICATION_ID, appContext.packageName)
    }

    /**
     * Launches the actual app Activity, lets startup work execute without blocking the main
     * Looper on waitForIdleSync(), then verifies the Activity survives both startup and recreation.
     * Compose may continuously schedule frame work, so waiting for a completely idle main Looper
     * is not a reliable readiness signal.
     */
    @Test
    fun mainActivityStartsAndSurvivesRecreation() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // Keep the application main thread free while startup coroutines and Compose settle.
            SystemClock.sleep(2_000L)

            scenario.onActivity { activity ->
                assertFalse("MainActivity finished during startup", activity.isFinishing)
                assertFalse("MainActivity was destroyed during startup", activity.isDestroyed)
                assertNotNull("Activity root view was not created", activity.window.decorView.rootView)
            }

            scenario.recreate()
            SystemClock.sleep(2_000L)

            scenario.onActivity { activity ->
                assertFalse("MainActivity finished after recreation", activity.isFinishing)
                assertFalse("MainActivity was destroyed after recreation", activity.isDestroyed)
                assertNotNull("Activity root view missing after recreation", activity.window.decorView.rootView)
            }
        }
    }
}
