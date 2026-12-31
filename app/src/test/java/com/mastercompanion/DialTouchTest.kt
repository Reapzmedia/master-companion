package com.mastercompanion

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.mastercompanion.data.Settings
import com.mastercompanion.data.spotify.Connection
import com.mastercompanion.data.spotify.Device
import com.mastercompanion.data.spotify.Playback
import com.mastercompanion.data.spotify.Track
import com.mastercompanion.server.Page
import com.mastercompanion.ui.AppActions
import com.mastercompanion.ui.AppRoot
import com.mastercompanion.ui.AppState
import com.mastercompanion.ui.StartAt
import java.time.LocalDateTime
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Really turns and presses the dial, first with nothing playing, because it must not keep that old state. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, qualifiers = "w760dp-h360dp-land-xhdpi")
class DialTouchTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val volumes = mutableListOf<Int>()
    private val night = mutableListOf<Boolean>()
    private val lyrics = mutableListOf<Boolean>()
    private val state = AppState().apply { settings = Settings(dialPlayer = true, pixelShift = false) }

    private fun open() {
        rule.setContent {
            AppRoot(state, object : AppActions {
                override fun setVolume(percent: Int) { volumes += percent }
                override fun setDialNight(on: Boolean) { night += on }
                override fun showLyrics(on: Boolean) { lyrics += on }
            }, start = StartAt(Page.HOME, LocalDateTime.of(2026, 1, 1, 10, 8)))
        }
        rule.runOnIdle {
            state.connection = Connection.CONNECTED
            state.playback = Playback(Track("spotify:track:1", "1", "Song", "Artist", durationMs = 200_000), device = Device("d", "PC", "Computer", true, 40, true), live = true)
        }
        rule.waitForIdle()
    }

    /** The page next to it is kept ready for swiping and has the same buttons. */
    private fun onScreen(label: String) = rule.onAllNodesWithContentDescription(label)[0]

    private fun turn(degrees: Int) = onScreen("Volume dial").performTouchInput {
        fun at(d: Int) = center + Offset(cos(d * PI / 180).toFloat(), sin(d * PI / 180).toFloat()) * (width * 0.32f)
        down(at(0))
        for (d in 5..degrees step 5) moveTo(at(d))
        up()
    }

    @Test fun `turning changes the volume`() {
        open()
        turn(75)
        rule.waitForIdle()
        assertEquals(50, volumes.last())
    }

    @Test fun `turning scrolls the menu and the middle picks`() {
        open()
        onScreen("Menu").performClick()
        turn(50) // Three rows down, with a little to spare.
        rule.waitForIdle()
        assertTrue(volumes.isEmpty())
        onScreen("Select").performClick()
        assertEquals(listOf(true), night)
    }

    @Test fun `the middle switches between cover and lyrics`() {
        open()
        onScreen("Show lyrics").performClick()
        rule.waitForIdle()
        assertEquals(true, lyrics.last())
        onScreen("Show the cover").performClick()
        rule.waitForIdle()
        assertEquals(false, lyrics.last())
        rule.onAllNodesWithText("Song")[0].assertIsDisplayed()
    }
}
