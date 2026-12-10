package dev.wattz.plexui.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf

@Stable
class ShellState {
    var headerScrolled by mutableStateOf(false)
}

val LocalShellState = staticCompositionLocalOf { ShellState() }
