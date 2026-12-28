package com.mastercompanion

import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.mastercompanion.data.Settings
import com.mastercompanion.data.spotify.Connection
import com.mastercompanion.data.spotify.Playback
import com.mastercompanion.data.spotify.Track
import com.mastercompanion.server.Page
import com.mastercompanion.ui.AppActions
import com.mastercompanion.ui.AppRoot
import com.mastercompanion.ui.AppState
import com.mastercompanion.ui.StartAt
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class FadeTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private var skipped = 0
    private val actions = object : AppActions { override fun next() { skipped++ } }

    private fun open(page: Page, fade: Boolean = true, connected: Boolean = true) {
        rule.mainClock.autoAdvance = false
        val state = AppState().apply {
            settings = Settings(fadeControls = fade, pixelShift = false)
            connection = if (connected) Connection.CONNECTED else Connection.DISCONNECTED
            playback = Playback(Track("spotify:track:1", "1", "Song", "Artist", "Album", null, null, 200_000), false, 0, 0, live = true)
        }
        rule.setContent { AppRoot(state, actions, start = StartAt(page)) }
        pass(500)
    }
    private fun pass(ms: Long) = rule.mainClock.advanceTimeBy(ms)
    private fun menu(count: Int) = rule.onAllNodesWithContentDescription("Settings").assertCountEquals(count)

    @Test fun `menu leaves the clock and a tap brings it back`() {
        open(Page.HOME)
        menu(1)
        pass(6_500)
        menu(0)
        rule.onRoot().performTouchInput { down(Offset(width / 2f, height / 2f)); up() }
        pass(1_000)
        menu(1)
    }

    @Test fun `first tap on faded music controls only shows them`() {
        open(Page.MUSIC)
        pass(6_500)
        menu(0)
        rule.onNodeWithContentDescription("Next").performClick()
        pass(1_000)
        assertEquals(0, skipped)
        menu(1)
        rule.onNodeWithContentDescription("Next").performClick()
        pass(100)
        assertEquals(1, skipped)
    }

    @Test fun `menu stays in settings and when fading is off`() {
        open(Page.POWER)
        pass(10_000)
        menu(1)
    }

    @Test fun `connect page never fades`() {
        open(Page.MUSIC, connected = false)
        pass(10_000)
        menu(1)
    }

    @Test fun `fading can be switched off`() {
        open(Page.HOME, fade = false)
        pass(10_000)
        menu(1)
    }
}
