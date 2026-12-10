package dev.wattz.plexui.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.wattz.plexui.ui.kit.ConfirmDialog

/**
 * Shared sign-out confirmation used from both the Account menu and Settings (CONCEPT 4.10).
 * Cancel receives initial focus so an accidental press never signs the user out.
 */
@Composable
internal fun SignOutConfirmDialog(
    open: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ConfirmDialog(
        open = open,
        title = "Sign out?",
        body = "You'll need to sign in with Plex again to browse your servers.",
        confirmLabel = "Sign out",
        cancelLabel = "Cancel",
        destructive = true,
        onConfirm = onConfirm,
        onCancel = onCancel,
        modifier = modifier,
    )
}
