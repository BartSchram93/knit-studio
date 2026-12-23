@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package studio.knit.data

private fun jsFileRead(id: String): String? = js("globalThis.knit.files.read(id)")
private fun jsFileWrite(id: String, binary: String): Unit = js("globalThis.knit.files.write(id, binary)")
private fun jsFileDelete(id: String): Unit = js("globalThis.knit.files.remove(id)")
private fun jsFileExists(id: String): Boolean = js("globalThis.knit.files.exists(id)")

/**
 * Attached documents (PDF patterns) in the browser's IndexedDB, next to the database. knit-web.js
 * loads them into memory at start, so reading is immediate; writes are stored in the background.
 */
class WebFileStore : FileStore {
    override fun write(id: String, bytes: ByteArray) = jsFileWrite(safeFileName(id), bytes.toBinaryString())
    override fun read(id: String): ByteArray? = jsFileRead(safeFileName(id))?.binaryToBytes()
    override fun delete(id: String) = jsFileDelete(safeFileName(id))
    override fun exists(id: String): Boolean = jsFileExists(safeFileName(id))
}
