@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package studio.knit.ui

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import kotlinx.browser.document
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.await
import kotlinx.coroutines.launch
import studio.knit.data.KnitRepository
import studio.knit.data.WebFileStore
import studio.knit.data.webDriver
import studio.knit.ui.app.AppContainer
import studio.knit.ui.platform.followWebSafeArea
import kotlin.js.Promise

private fun jsReady(): Promise<JsAny?> = js("globalThis.knit.ready")
private fun jsSaveNow(): Unit = js("globalThis.knit.saveNow()")
private fun jsOnHide(f: () -> Unit): Unit = js("globalThis.knit.beforeHide = f")
private fun jsStarted(): Unit = js("globalThis.knit.started()")

/** Entry point of the web version: waits for the stored data, then shows the app. */
@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    val scope = MainScope()
    scope.launch {
        // knit-web.js shows its own message when the storage cannot be opened.
        jsReady().await<JsAny?>()
        val repo = KnitRepository(webDriver(), files = WebFileStore())
        val container = AppContainer(repo, initialSettings = repo.settingsNow())
        // When the app is put away, write pending edits first, then store the database.
        jsOnHide { scope.launch { container.flushAllAndWait(); jsSaveNow() } }
        // Keep the bars clear of the notch and the iPhone home indicator.
        followWebSafeArea()
        ComposeViewport(document.body!!) { App(container) }
        jsStarted()
    }
}
