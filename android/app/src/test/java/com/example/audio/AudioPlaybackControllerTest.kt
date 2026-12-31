package com.example.audio

import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33, 35])
class AudioPlaybackControllerTest {

    @Test
    fun releaseIsIdempotentAndDisablesFuturePlaybackRequests() {
        val app = RuntimeEnvironment.getApplication()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = AudioPlaybackController(app, scope)

        controller.release()
        controller.release()
        controller.togglePlayFile("/definitely/not/a/real/audio-file.mp3")
        controller.toggleSpeakMessage(
            messageId = 1L,
            text = "This request must be ignored after release.",
        )

        assertFalse(controller.state.value.isPlaying)
        assertNull(controller.state.value.activePath)
        assertNull(controller.state.value.activeTtsMessageId)
        scope.cancel()
    }

    @Test
    fun releaseWhileTextToSpeechIsBindingDoesNotLeaveActiveState() {
        val app = RuntimeEnvironment.getApplication()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = AudioPlaybackController(app, scope)

        controller.toggleSpeakMessage(
            messageId = 42L,
            text = "Startup and teardown race regression test.",
        )
        controller.release()

        // Deliver any main-looper callback queued by the mocked TTS service after release.
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        controller.release()

        assertFalse(controller.state.value.isPlaying)
        assertNull(controller.state.value.activeTtsMessageId)
        assertNull(controller.state.value.loadingVoiceMessageId)
        scope.cancel()
    }
}
