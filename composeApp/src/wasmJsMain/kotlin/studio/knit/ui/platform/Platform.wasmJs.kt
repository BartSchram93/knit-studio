@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package studio.knit.ui.platform

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import kotlin.js.Promise

// --- Bridges to knit-web.js --------------------------------------------------------------------

private fun binaryOf(bytes: ByteArray): String {
    val chars = CharArray(bytes.size)
    for (i in bytes.indices) chars[i] = (bytes[i].toInt() and 0xFF).toChar()
    return chars.concatToString()
}

private fun bytesOf(binary: String): ByteArray = ByteArray(binary.length) { binary[it].code.toByte() }

private fun jsShare(name: String, mime: String, binary: String): Unit = js("globalThis.knit.share(name, mime, binary)")
private fun jsPickFile(): Promise<JsAny?> = js("globalThis.knit.pickFile()")
private fun jsPickImage(): Promise<JsAny?> = js("globalThis.knit.pickImage(1600, 0.86)")
private fun jsPickedName(picked: JsAny): String = js("picked.name")
private fun jsPickedData(picked: JsAny): String = js("picked.data")
private fun jsPdfText(binary: String): Promise<JsAny?> = js("globalThis.knit.pdf.text(binary)")
private fun jsPdfOpen(binary: String): Promise<JsAny?> = js("globalThis.knit.pdf.open(binary)")
private fun jsPdfPageCount(doc: JsAny): Int = js("doc.numPages")
private fun jsPdfPage(doc: JsAny, index: Int, width: Int): Promise<JsAny?> = js("globalThis.knit.pdf.page(doc, index, width)")
private fun jsPdfClose(doc: JsAny): Unit = js("globalThis.knit.pdf.close(doc)")
private fun jsWakeLock(on: Boolean): Unit = js("globalThis.knit.keepAwake(on)")
private fun jsVersion(): String = js("globalThis.knit.version || 'development build'")

private val scope = MainScope()

private object WebActions : PlatformActions {
    override fun shareFile(name: String, mime: String, bytes: ByteArray) = jsShare(name, mime, binaryOf(bytes))

    // A website cannot choose a folder itself: the share sheet offers "Save to Files".
    override fun saveFile(name: String, mime: String, bytes: ByteArray) = jsShare(name, mime, binaryOf(bytes))

    override fun pickFile(onResult: (PickedFile?) -> Unit) {
        // The file chooser has to open during the tap itself, so it is started before suspending.
        val pending = jsPickFile()
        scope.launch {
            val picked = runCatching { pending.await<JsAny?>() }.getOrNull()
            onResult(picked?.let { PickedFile(jsPickedName(it), bytesOf(jsPickedData(it))) })
        }
    }

    override fun pickImage(onResult: (ByteArray?) -> Unit) {
        val pending = jsPickImage()
        scope.launch {
            val picked = runCatching { pending.await<JsAny?>() }.getOrNull()
            onResult(picked?.let { bytesOf(jsPickedData(it)) })
        }
    }

    override suspend fun pdfText(bytes: ByteArray): String? =
        runCatching { jsPdfText(binaryOf(bytes)).await<JsAny?>()?.toString() }.getOrNull()
}

@Composable
actual fun rememberPlatformActions(): PlatformActions = WebActions

@Composable
actual fun KeepScreenOn(enabled: Boolean) {
    DisposableEffect(enabled) {
        jsWakeLock(enabled)
        onDispose { jsWakeLock(false) }
    }
}

actual val platformName: String = "Web"

actual fun decodeImage(bytes: ByteArray): ImageBitmap? =
    runCatching {
        org.jetbrains.skia.Bitmap.makeFromImage(org.jetbrains.skia.Image.makeFromEncoded(bytes)).asComposeImageBitmap()
    }.getOrNull()

@Composable
actual fun appVersion(): String = remember { jsVersion() }

/** Pages drawn by pdf.js, like the Android viewer: scroll through them and pinch to zoom. */
@Composable
actual fun PdfView(bytes: ByteArray, modifier: Modifier) {
    val doc by produceState<Result<JsAny>?>(null, bytes) {
        value = runCatching { jsPdfOpen(binaryOf(bytes)).await<JsAny?>()!! }
    }
    val opened = doc
    // Closes the document this effect was started for, not whatever `doc` holds by then.
    DisposableEffect(opened) { onDispose { opened?.getOrNull()?.let { runCatching { jsPdfClose(it) } } } }
    if (opened == null) { Box(modifier); return }
    val document = opened.getOrNull()
    if (document == null) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text("This PDF cannot be shown. It may be damaged or password-protected.")
        }
        return
    }
    val pages = remember(document) { jsPdfPageCount(document) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(
        modifier.pointerInput(Unit) {
            detectTransformGestures { _, pan, zoom, _ ->
                scale = (scale * zoom).coerceIn(1f, 4f)
                offset = if (scale == 1f) Offset.Zero else offset + pan
            }
        },
    ) {
        val widthPx = constraints.maxWidth.coerceAtLeast(1)
        LazyColumn(
            Modifier.graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(pages) { index ->
                val page by produceState<ImageBitmap?>(null, document, index, widthPx) {
                    // Drawn at up to twice the screen width so zooming stays sharp.
                    val w = (widthPx * 2).coerceAtMost(2400)
                    value = runCatching { jsPdfPage(document, index, w).await<JsAny?>()?.toString()?.let { decodeImage(bytesOf(it)) } }.getOrNull()
                }
                val image = page
                if (image != null) {
                    Image(image, "Page ${index + 1}", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
                } else {
                    Box(Modifier.fillMaxWidth().aspectRatio(0.707f).background(Color.White))
                }
            }
        }
    }
}
