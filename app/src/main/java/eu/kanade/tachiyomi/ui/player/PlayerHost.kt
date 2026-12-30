package eu.kanade.tachiyomi.ui.player

import android.graphics.Rect
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.viewinterop.AndroidView
import eu.kanade.presentation.theme.TachiyomiTheme
import eu.kanade.tachiyomi.ui.player.controls.PlayerControls

@Composable
internal fun PlayerHost(
    player: AniyomiMPVView,
    viewModel: PlayerViewModel,
    avoidDisplayCutout: Boolean,
    onBoundsChanged: (Rect) -> Unit,
    onBackPress: () -> Unit,
) {
    TachiyomiTheme {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            // Edge-to-edge windows can extend into the cutout even when the window requests NEVER.
            val surface = if (avoidDisplayCutout) Modifier.displayCutoutPadding() else Modifier
            AndroidView(
                factory = { player },
                modifier = surface.fillMaxSize().onGloballyPositioned {
                    val bounds = it.boundsInWindow()
                    onBoundsChanged(
                        Rect(
                            bounds.left.toInt(),
                            bounds.top.toInt(),
                            bounds.right.toInt(),
                            bounds.bottom.toInt(),
                        ),
                    )
                },
            )
            PlayerControls(viewModel = viewModel, onBackPress = onBackPress)
        }
    }
}
