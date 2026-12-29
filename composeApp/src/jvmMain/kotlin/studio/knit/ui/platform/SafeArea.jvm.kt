package studio.knit.ui.platform

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable

@Composable
actual fun safeArea(): WindowInsets = WindowInsets.safeDrawing

@Composable
actual fun bottomSafeArea(): WindowInsets = WindowInsets.navigationBars
