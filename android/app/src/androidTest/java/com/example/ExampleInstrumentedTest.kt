package com.example

import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.audio.AudioPlaybackController
import com.example.audio.VoiceSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
    /**
     * Reproduces the teardown race: Android's TTS service may still be binding when the
     * ViewModel is cleared. Releasing twice must stay safe, and a late onInit callback
     * must not restart the controller after it has been released.
     */
    @Test
    fun audioControllerCanBeReleasedWhileTtsIsInitializing() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val controller = AudioPlaybackController(appContext, scope)

        controller.toggleSpeakMessage(
            messageId = 42L,
            text = "Teste de inicializacao e encerramento do mecanismo de voz.",
            voiceSettings = VoiceSettings(),
        )
        controller.release()
        controller.release()

        // Let the asynchronous TextToSpeech service callback arrive while the test thread sleeps.
        SystemClock.sleep(1_500L)

        assertFalse("Released audio controller must not report active playback", controller.state.value.isPlaying)
        scope.cancel()
    }

}
