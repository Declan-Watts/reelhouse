package dev.wattz.plexui

import androidx.lifecycle.Lifecycle
import dev.wattz.plexui.ui.canNavigateFrom
import dev.wattz.plexui.ui.isPlayerTransition
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationGuardTest {
    @Test
    fun navigationGuardsAllowOkDuringPopTransitionsAndSkipFadeForPlayer() {
        assertTrue(isPlayerTransition("home", "player/{ratingKey}?fromStart={fromStart}"))
        assertTrue(isPlayerTransition("player/{ratingKey}?fromStart={fromStart}", "detail/{ratingKey}"))
        assertFalse(isPlayerTransition("home", "detail/{ratingKey}"))

        // During a pop transition, the destination is already currentBackStackEntry in STARTED state.
        assertTrue(canNavigateFrom("entry-home", "entry-home", Lifecycle.State.STARTED))
        assertTrue(canNavigateFrom("entry-home", "entry-home", Lifecycle.State.RESUMED))
        // Duplicate click after navigation already pushed another entry is blocked.
        assertFalse(canNavigateFrom("entry-detail", "entry-home", Lifecycle.State.STARTED))
        assertFalse(canNavigateFrom("entry-home", "entry-home", Lifecycle.State.CREATED))
        assertFalse(canNavigateFrom(null, "entry-home", Lifecycle.State.RESUMED))
    }
}
