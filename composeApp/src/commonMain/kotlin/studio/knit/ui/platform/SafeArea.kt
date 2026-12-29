package studio.knit.ui.platform

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable

/**
 * The parts of the screen that content must stay clear of: status bar, notch, rounded corners
 * and the iPhone home indicator. The apps get these from the system; the web version reads
 * them from the browser's safe-area values.
 */
@Composable
expect fun safeArea(): WindowInsets

/** Only the bottom edge (home indicator, navigation bar), for bars pinned to the bottom. */
@Composable
expect fun bottomSafeArea(): WindowInsets
