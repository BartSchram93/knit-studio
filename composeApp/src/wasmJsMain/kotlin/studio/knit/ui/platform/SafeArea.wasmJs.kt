@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package studio.knit.ui.platform

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp

private fun jsSafeArea(): String = js("globalThis.knit.safeArea()")
private fun jsOnSafeAreaChange(f: () -> Unit): Unit = js("globalThis.knit.onSafeArea = f")

/** Top, right, bottom and left safe-area values in CSS pixels, as knit-web.js measures them. */
private var webSafeArea by mutableStateOf(readSafeArea())

private fun readSafeArea(): List<Float> =
    jsSafeArea().split(',').map { it.trim().toFloatOrNull()?.coerceAtLeast(0f) ?: 0f }.let { if (it.size == 4) it else listOf(0f, 0f, 0f, 0f) }

/** Starts following the safe area as the phone turns or the browser bars change. */
fun followWebSafeArea() {
    webSafeArea = readSafeArea()
    jsOnSafeAreaChange { webSafeArea = readSafeArea() }
}

// One CSS pixel is one dp in the web version.
@Composable
actual fun safeArea(): WindowInsets = webSafeArea.let { (t, r, b, l) -> WindowInsets(left = l.dp, top = t.dp, right = r.dp, bottom = b.dp) }

@Composable
actual fun bottomSafeArea(): WindowInsets = safeArea().only(WindowInsetsSides.Bottom)
