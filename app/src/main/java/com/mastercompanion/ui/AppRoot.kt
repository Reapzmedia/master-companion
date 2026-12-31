package com.mastercompanion.ui

import androidx.activity.compose.BackHandler
import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mastercompanion.data.update.UpdateState
import com.mastercompanion.data.spotify.Connection
import com.mastercompanion.server.Page
import com.mastercompanion.ui.common.BarHeight
import com.mastercompanion.ui.common.Chrome
import com.mastercompanion.ui.common.LocalChrome
import com.mastercompanion.ui.common.LocalPageActive
import com.mastercompanion.ui.common.RailWidth
import com.mastercompanion.ui.common.clearOfNotch
import com.mastercompanion.ui.common.isWide
import com.mastercompanion.ui.dial.DialScreen
import com.mastercompanion.ui.dial.DialView
import com.mastercompanion.ui.home.HomeScreen
import com.mastercompanion.ui.music.MusicPanel
import com.mastercompanion.ui.music.MusicScreen
import com.mastercompanion.ui.power.PowerScreen
import com.mastercompanion.ui.settings.Section
import com.mastercompanion.ui.settings.SettingsScreen
import com.mastercompanion.ui.theme.CompanionTheme
import com.mastercompanion.ui.theme.Type
import com.mastercompanion.ui.theme.lookOf
import com.mastercompanion.ui.theme.pageBackground
import com.mastercompanion.ui.theme.palette
import com.mastercompanion.ui.theme.rounded
import java.time.LocalDateTime
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

/** Lets tests open a specific screen at a fixed time. */
class StartAt(
    val page: Page = Page.HOME,
    val time: LocalDateTime? = null,
    val quiet: Boolean = false,
    val panel: MusicPanel = MusicPanel.NONE,
    val section: Section = Section.BACKGROUND,
    val dial: DialView = DialView.SONG,
)

@Composable
fun AppRoot(
    state: AppState,
    actions: AppActions,
    messages: Flow<String> = emptyFlow(),
    pages: Flow<Page> = emptyFlow(),
    onPageShown: (Page) -> Unit = {},
    start: StartAt = StartAt(),
) {
    val pager = rememberPagerState(start.page.ordinal) { Page.entries.size }
    val scope = rememberCoroutineScope()
    var quiet by remember { mutableStateOf(start.quiet) }
    var touches by remember { mutableIntStateOf(0) }
    /** A panel is open, so nothing may fade underneath it. */
    var busy by remember { mutableStateOf(false) }
    val page = Page.entries[pager.currentPage]
    /** The dial player has its own menu and never hides its buttons. */
    val dial = state.settings.dialPlayer && (page == Page.HOME || page == Page.MUSIC)
    val fades = !dial && page.fades(state)
    val canFade = state.settings.fadeControls && !rememberTalkBack()

    fun go(to: Page) {
        touches++
        quiet = false
        scope.launch { pager.animateScrollToPage(to.ordinal, animationSpec = tween(420, easing = FastOutSlowInEasing)) }
    }

    LaunchedEffect(pages) { pages.collect { go(it) } }
    LaunchedEffect(page) { onPageShown(page) }
    LaunchedEffect(touches, page, fades, canFade, busy) {
        if (!fades || !canFade || busy) { quiet = quiet && fades && canFade; return@LaunchedEffect }
        delay(5_000)
        quiet = true
    }
    BackHandler(page != Page.HOME) { go(Page.HOME) }

    CompanionTheme(lookOf(state.settings.theme)) {
        BoxWithConstraints(
            Modifier.fillMaxSize().pageBackground().pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    touches++
                    // The first touch only brings the buttons back; it must not press one that can't be seen.
                    if (quiet && pager.currentPage == Page.MUSIC.ordinal) {
                        quiet = false
                        down.consume()
                    }
                }
            },
        ) {
            val wide = isWide(maxWidth, maxHeight)
            val visible = !quiet || !fades
            val shown = animateFloatAsState(if (visible) 1f else 0f, tween(if (visible) 260 else 700), label = "controls")
            val chrome = remember(wide) { Chrome(shown, wide) }
            CompositionLocalProvider(LocalChrome provides chrome) {
                // The neighbouring pages are prepared in advance, so a swipe never waits for them.
                HorizontalPager(pager, Modifier.fillMaxSize(), beyondBoundsPageCount = 1) { index ->
                    Box(
                        Modifier.fillMaxSize().graphicsLayer {
                            val distance = abs(pager.currentPage - index + pager.currentPageOffsetFraction).coerceAtMost(1f)
                            alpha = 1 - distance * 0.7f
                            scaleX = 1 - distance * 0.08f
                            scaleY = scaleX
                        },
                    ) {
                        val besideMenu = Modifier.clearOfNotch().padding(start = if (wide) RailWidth else 0.dp, bottom = if (wide) 0.dp else BarHeight)
                        CompositionLocalProvider(LocalPageActive provides (index == pager.currentPage)) {
                            when (Page.entries[index]) {
                                Page.SETTINGS -> Box(besideMenu) { SettingsScreen(state, actions, start.section) }
                                Page.HOME -> if (state.settings.dialPlayer) DialScreen(state, actions, music = false, ::go, start.time, start.dial) else HomeScreen(state, actions, { quiet = if (canFade) !quiet else false }, { go(Page.MUSIC) }, { go(Page.POWER) }, { go(Page.SETTINGS) }, { busy = it }, start.time)
                                Page.MUSIC -> if (state.settings.dialPlayer) DialScreen(state, actions, music = true, ::go, start.time, start.dial) else MusicScreen(state, actions, { quiet = canFade }, { busy = it }, start.time, start.panel)
                                Page.POWER -> Box(besideMenu) { PowerScreen(state, actions) }
                            }
                        }
                    }
                }
                if (!busy && !dial) Menu(page, state, chrome, ::go)
                Notice(messages, Modifier.align(Alignment.BottomCenter).padding(bottom = if (wide) 20.dp else 84.dp))
            }
        }
    }
}

/** Without a song the music page only holds a button to press, so nothing may hide there. */
private fun Page.fades(state: AppState) = this == Page.HOME || this == Page.MUSIC && state.connection == Connection.CONNECTED && state.playback.track != null

/** With a screen reader nothing may hide, because there is no way to see that it is still there. */
@Composable
private fun rememberTalkBack(): Boolean {
    val manager = LocalContext.current.getSystemService(AccessibilityManager::class.java)
    return remember(manager) { manager?.isTouchExplorationEnabled == true }
}

@Composable
private fun BoxScope.Menu(page: Page, state: AppState, chrome: Chrome, go: (Page) -> Unit) {
    // Leaves the tree once invisible, so it can't catch touches meant for the clock.
    val present by remember(chrome) { derivedStateOf { chrome.shown.value > 0.02f } }
    if (!present) return
    val layer = Modifier.clearOfNotch().graphicsLayer {
        alpha = chrome.shown.value
        val away = (1 - chrome.shown.value) * 28.dp.toPx()
        if (chrome.wide) translationX = -away else translationY = away
    }
    if (chrome.wide) Column(layer.align(Alignment.CenterStart).width(RailWidth).fillMaxHeight(), Arrangement.SpaceEvenly, Alignment.CenterHorizontally) { Tabs(page, state, go) }
    else Row(layer.align(Alignment.BottomCenter).fillMaxWidth().height(BarHeight), Arrangement.SpaceEvenly, Alignment.CenterVertically) { Tabs(page, state, go) }
}

private val Page.icon: ImageVector
    get() = when (this) {
        Page.SETTINGS -> Icons.Rounded.Settings
        Page.HOME -> Icons.Rounded.Schedule
        Page.MUSIC -> Icons.Rounded.MusicNote
        Page.POWER -> Icons.Rounded.BatteryChargingFull
    }

@Composable
private fun Tabs(page: Page, state: AppState, go: (Page) -> Unit) {
    // Same order as swiping, so moving a finger right-to-left goes down the rail.
    Page.entries.forEach { p ->
        val on = p == page
        val name = p.name.lowercase().replaceFirstChar { it.uppercase() }
        val background by animateColorAsState(if (on) palette.raisedHigh else palette.raisedHigh.copy(alpha = 0f), label = "tab")
        val tint by animateColorAsState(if (on) palette.accent else palette.faint, label = "tab icon")
        Box(
            Modifier.size(52.dp).clip(rounded(16.dp)).background(background)
                .clickable(role = Role.Tab) { go(p) }.semantics { contentDescription = name; selected = on },
            contentAlignment = Alignment.Center,
        ) {
            Icon(p.icon, null, Modifier.size(26.dp), tint = tint)
            if (p == Page.SETTINGS && state.update is UpdateState.Available) {
                Box(Modifier.align(Alignment.TopEnd).offset((-10).dp, 10.dp).size(9.dp).background(palette.accent, CircleShape))
            }
        }
    }
}

/** Short messages about things that didn't work. */
@Composable
private fun Notice(messages: Flow<String>, modifier: Modifier) {
    var text by remember { mutableStateOf<String?>(null) }
    var last by remember { mutableStateOf("") }
    LaunchedEffect(messages) {
        messages.collectLatest { last = it; text = it; delay(4_500); text = null }
    }
    AnimatedVisibility(text != null, modifier, enter = fadeIn(), exit = fadeOut()) {
        Text(
            last, Modifier.padding(horizontal = 24.dp).widthIn(max = 480.dp).background(palette.text, rounded(14.dp))
                .clickable { text = null }.padding(horizontal = 18.dp, vertical = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = Type.strong, color = palette.bg,
        )
    }
}
