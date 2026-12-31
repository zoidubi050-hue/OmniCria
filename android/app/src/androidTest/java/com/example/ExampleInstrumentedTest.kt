package com.example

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
     * Exercises the real launcher Activity, Compose content, ViewModel creation and Activity
     * recreation. This catches startup crashes that assembleDebug alone cannot detect.
     */
    @Test
    fun mainActivityStartsAndSurvivesRecreation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                assertFalse("MainActivity finished during startup", activity.isFinishing)
                assertFalse("MainActivity was destroyed during startup", activity.isDestroyed)
                assertNotNull("Activity root view was not created", activity.window.decorView.rootView)
            }

            scenario.recreate()
            instrumentation.waitForIdleSync()

            scenario.onActivity { activity ->
                assertFalse("MainActivity finished after recreation", activity.isFinishing)
                assertFalse("MainActivity was destroyed after recreation", activity.isDestroyed)
                assertNotNull("Activity root view missing after recreation", activity.window.decorView.rootView)
            }
        }
    }
}
