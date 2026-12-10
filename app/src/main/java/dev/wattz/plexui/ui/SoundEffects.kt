package dev.wattz.plexui.ui

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.view.KeyEvent
import android.view.Window
import androidx.compose.foundation.onFocusedBoundsChanged
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import dev.wattz.plexui.MainActivity
import dev.wattz.plexui.PlexUiApp
import dev.wattz.plexui.R
import dev.wattz.plexui.ui.theme.PlexMotion
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight UI navigation sounds. Safe to construct on any thread (including Dispatchers.IO):
 * SoundPool creation, sample loading, and pool.play() all run on a dedicated single-thread
 * background executor so AudioFlinger IPC never stalls key dispatch on the main thread.
 */
class SoundEffects(context: Context) {
    private val appContext = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "ReelhouseSound").apply { isDaemon = true }
    }

    // Accessed exclusively on [executor].
    private var pool: SoundPool? = null
    private var move = 0
    private var bump = 0
    private var select = 0
    private var back = 0

    @Volatile
    private var lastArrowSoundAt = -60L

    private val playMove = Runnable { playOnWorker(move) }
    private val playBump = Runnable { playOnWorker(bump) }
    private val playSelect = Runnable { playOnWorker(select) }
    private val playBack = Runnable { playOnWorker(back) }

    init {
        executor.execute { initPool() }
    }

    private fun initPool() {
        val created = SoundPool.Builder()
            .setMaxStreams(2)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            .build()
        pool = created
        move = created.load(appContext, R.raw.nav_move, 1)
        bump = created.load(appContext, R.raw.nav_bump, 1)
        select = created.load(appContext, R.raw.nav_select, 1)
        back = created.load(appContext, R.raw.nav_back, 1)
    }

    fun arrow(moved: Boolean, eventTime: Long) {
        if (eventTime - lastArrowSoundAt < 60L) return
        lastArrowSoundAt = eventTime
        executor.execute(if (moved) playMove else playBump)
    }

    fun select() = executor.execute(playSelect)

    fun back() = executor.execute(playBack)

    private fun playOnWorker(sample: Int) {
        val active = pool ?: return
        if (sample != 0) active.play(sample, 1f, 1f, 1, 0, 1f)
    }
}

/**
 * Limits repeated D-pad arrow events to one move per [minIntervalMs] (80 ms by default, ~12.5/s).
 * First presses (`repeatCount == 0`) always pass through immediately.
 */
internal class KeyRepeatPacer(private val minIntervalMs: Long = PlexMotion.KeyRepeatPaceMs) {
    private var lastAcceptedAtMs: Long = Long.MIN_VALUE

    fun shouldConsume(isDpadArrow: Boolean, isKeyDown: Boolean, repeatCount: Int, eventTimeMs: Long): Boolean {
        if (!isDpadArrow || !isKeyDown) return false
        if (repeatCount <= 0) {
            lastAcceptedAtMs = eventTimeMs
            return false
        }
        if (lastAcceptedAtMs != Long.MIN_VALUE && eventTimeMs - lastAcceptedAtMs < minIntervalMs) {
            return true
        }
        lastAcceptedAtMs = eventTimeMs
        return false
    }

    fun reset() {
        lastAcceptedAtMs = Long.MIN_VALUE
    }
}

/**
 * Observe normal key dispatch for D-pad repeat pacing and navigation sounds. Dialogs have their
 * own windows and focus owners, so their content uses the same hook at its root.
 * When [isMuted] is true (e.g. inside the player), both sounds and browse key pacing yield to the screen.
 */
@Composable
internal fun Modifier.navigationSounds(isMuted: () -> Boolean = { false }): Modifier {
    val view = LocalView.current
    val app = view.context.applicationContext as PlexUiApp
    val window = (view.parent as? DialogWindowProvider)?.window
        ?: (view.context as MainActivity).window
    val enabled = remember { AtomicBoolean(true) }
    LaunchedEffect(app) {
        app.sessionStore.soundsEnabled.collect { enabled.set(it) }
    }
    val muted = rememberUpdatedState(isMuted)
    val focus = remember { FocusedBounds() }
    val pacer = remember { KeyRepeatPacer() }

    DisposableEffect(window) {
        val original = window.callback
        val callback = object : Window.Callback by original {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                val screenOwnsKeys = muted.value()
                val isDpad = event.keyCode == KeyEvent.KEYCODE_DPAD_UP ||
                    event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
                    event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
                    event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                if (isDpad && event.action == KeyEvent.ACTION_UP) {
                    pacer.reset()
                }
                if (!screenOwnsKeys && pacer.shouldConsume(
                        isDpadArrow = isDpad,
                        isKeyDown = event.action == KeyEvent.ACTION_DOWN,
                        repeatCount = event.repeatCount,
                        eventTimeMs = event.eventTime,
                    )
                ) {
                    return true
                }

                val playSounds = enabled.get() && !screenOwnsKeys
                if (playSounds && event.keyCode == KeyEvent.KEYCODE_BACK &&
                    event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0
                ) {
                    // Android can cancel the Back key release after dispatching its Back callback.
                    app.soundEffects.back()
                }
                val focusedBefore = focus.coordinates
                val handled = original.dispatchKeyEvent(event)
                if (!playSounds || event.isCanceled) return handled

                when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                    -> if (event.action == KeyEvent.ACTION_DOWN) {
                        val focusedAfter = focus.coordinates
                        app.soundEffects.arrow(
                            moved = focusedAfter != null && focusedAfter !== focusedBefore,
                            eventTime = event.eventTime,
                        )
                    }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
                    -> if (event.action == KeyEvent.ACTION_UP && focusedBefore != null && handled) {
                        // TV clickables consume the release when they activate.
                        app.soundEffects.select()
                    }
                }
                return handled
            }
        }
        window.callback = callback
        onDispose {
            if (window.callback === callback) window.callback = original
        }
    }

    return onFocusedBoundsChanged { focus.coordinates = it }
}

private class FocusedBounds {
    var coordinates: LayoutCoordinates? = null
}
