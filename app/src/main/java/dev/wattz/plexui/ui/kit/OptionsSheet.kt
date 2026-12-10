package dev.wattz.plexui.ui.kit

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.LocalContentColor
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.wattz.plexui.ui.theme.FocusKind
import dev.wattz.plexui.ui.theme.PlexColors
import dev.wattz.plexui.ui.theme.PlexDimensions
import dev.wattz.plexui.ui.theme.PlexTextStyles
import dev.wattz.plexui.ui.theme.plexFocus

/**
 * Prevents the stray KEY_UP that follows a long-press OK from activating the first focused item
 * in an options sheet (CONCEPT 5.2). Consumes any OK/Enter KEY_UP until a fresh KEY_DOWN occurs
 * inside the sheet.
 */
internal class KeyUpReleaseGuard(consumeInitialUp: Boolean) {
    private var waitingForFreshDown: Boolean = consumeInitialUp

    fun shouldConsume(isConfirmKey: Boolean, isKeyDown: Boolean, isKeyUp: Boolean): Boolean {
        if (!isConfirmKey) return false
        if (isKeyDown) {
            waitingForFreshDown = false
            return false
        }
        if (isKeyUp && waitingForFreshDown) {
            waitingForFreshDown = false
            return true
        }
        return false
    }
}

data class OptionItem(
    val id: String,
    val label: String,
    val sublabel: String? = null,
    val aside: String? = null,
    val icon: ImageVector? = null,
    val applied: Boolean = false,
    val pending: Boolean = false,
    val error: Boolean = false,
    val enabled: Boolean = true,
    val destructive: Boolean = id == "remove" || id == "sign-out",
    val onClick: () -> Unit,
)

private val OptionRowShape = RoundedCornerShape(PlexDimensions.RadiusControl)
private val OptionErrorContainer = PlexColors.Accent.copy(alpha = 0.14f)
private val OptionErrorEdge = PlexColors.Accent.copy(alpha = 0.55f)
private val OptionFocusedQuiet = PlexColors.FocusInk.copy(alpha = 0.72f)

/**
 * Options sheet rendered inside [SidePanel] with non-scaling rows (CONCEPT 1.2, 5.2).
 * Set [openedByLongPress] when launched from Hold OK so the release key-up is consumed safely.
 */
@Composable
fun OptionsSheet(
    open: Boolean,
    title: String,
    options: List<OptionItem>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    openedByLongPress: Boolean = false,
) {
    val firstFocus = remember { FocusRequester() }
    val releaseGuard = remember(open, openedByLongPress) { KeyUpReleaseGuard(openedByLongPress) }

    LaunchedEffect(open, options.size) {
        if (open && options.isNotEmpty()) {
            runCatching { firstFocus.requestFocus() }
        }
    }

    SidePanel(
        open = open,
        title = title,
        subtitle = subtitle,
        onDismiss = onDismiss,
        modifier = modifier.onPreviewKeyEvent { event ->
            val confirmKey = event.key == Key.DirectionCenter ||
                event.key == Key.Enter ||
                event.key == Key.NumPadEnter
            releaseGuard.shouldConsume(
                isConfirmKey = confirmKey,
                isKeyDown = event.type == KeyEventType.KeyDown,
                isKeyUp = event.type == KeyEventType.KeyUp,
            )
        },
        initialFocus = firstFocus,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            options.forEachIndexed { index, item ->
                OptionRow(
                    item = item,
                    modifier = if (index == 0) Modifier.focusRequester(firstFocus) else Modifier,
                )
            }
        }
    }
}

@Composable
fun OptionRow(
    item: OptionItem,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    // Rows rest as plain text on the panel. Focus moves the cream fill, as on every other control.
    val containerColor = if (item.error) OptionErrorContainer else Color.Transparent
    val contentColor = when {
        item.destructive -> PlexColors.Danger
        item.applied -> PlexColors.TextPrimary
        else -> PlexColors.TextSoft
    }

    Surface(
        onClick = item.onClick,
        enabled = item.enabled && !item.pending,
        interactionSource = interactionSource,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = PlexDimensions.ControlHeight)
            .plexFocus(FocusKind.ListRow, interactionSource),
        shape = ClickableSurfaceDefaults.shape(OptionRowShape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = containerColor,
            contentColor = contentColor,
            focusedContainerColor = PlexColors.FocusFill,
            focusedContentColor = PlexColors.FocusInk,
            pressedContainerColor = PlexColors.FocusFill,
            pressedContentColor = PlexColors.FocusInk,
            disabledContainerColor = containerColor,
            disabledContentColor = PlexColors.TextMutedAA,
        ),
        border = KitGlass.border(
            shape = OptionRowShape,
            edge = if (item.error) OptionErrorEdge else Color.Transparent,
        ),
        scale = KitGlass.ScaleNone,
    ) {
        val currentInk = LocalContentColor.current
        val isFocusedInk = currentInk == PlexColors.FocusInk
        val quietColor = if (isFocusedInk) OptionFocusedQuiet else PlexColors.TextMutedAA
        Row(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // Always reserve the check slot so applied and plain rows share one text column.
            Box(modifier = Modifier.width(18.dp), contentAlignment = Alignment.Center) {
                val icon = if (item.applied) KitIcons.Check else item.icon
                val tint = if (item.applied && !isFocusedInk) PlexColors.Accent else currentInk
                icon?.let {
                    Icon(
                        imageVector = it,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.label,
                    style = if (item.applied) PlexTextStyles.BodyLargeSemiBold else MaterialTheme.typography.bodyLarge,
                    color = currentInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!item.sublabel.isNullOrBlank()) {
                    Text(
                        text = item.sublabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = quietColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            when {
                item.pending -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PlexSpinner(
                            size = 14.dp,
                            strokeWidth = 2.dp,
                            color = currentInk,
                            contentDescription = Vocabulary.ROW_APPLYING,
                        )
                        Text(
                            text = item.aside ?: Vocabulary.ROW_APPLYING,
                            style = MaterialTheme.typography.labelSmall,
                            color = currentInk,
                        )
                    }
                }
                !item.aside.isNullOrBlank() -> {
                    Text(
                        text = item.aside,
                        style = MaterialTheme.typography.labelSmall,
                        color = quietColor,
                    )
                }
            }
        }
    }
}
