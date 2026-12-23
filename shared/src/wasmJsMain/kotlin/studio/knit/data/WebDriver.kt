@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package studio.knit.data

import app.cash.sqldelight.Query
import app.cash.sqldelight.Transacter
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import studio.knit.db.KnitDatabase

/*
 * The web version keeps the same SQLite database as the phone apps, run by sql.js (SQLite
 * compiled to WebAssembly) in the page. knit-web.js loads it from the browser's IndexedDB before
 * the app starts and writes it back shortly after every change; see `globalThis.knit` there.
 *
 * sql.js is synchronous, so this driver is too and the generated queries work unchanged.
 */

private fun jsPrepare(sql: String): Int = js("globalThis.knit.sql.prepare(sql)")
private fun jsBindNull(h: Int, i: Int): Unit = js("globalThis.knit.sql.bind(h, i, null)")
private fun jsBindNumber(h: Int, i: Int, v: Double): Unit = js("globalThis.knit.sql.bind(h, i, v)")
private fun jsBindString(h: Int, i: Int, v: String): Unit = js("globalThis.knit.sql.bind(h, i, v)")
private fun jsBindBytes(h: Int, i: Int, binary: String): Unit = js("globalThis.knit.sql.bind(h, i, globalThis.knit.bytesFromBinary(binary))")
private fun jsStep(h: Int): Boolean = js("globalThis.knit.sql.step(h)")
private fun jsRun(h: Int): Int = js("globalThis.knit.sql.run(h)")
private fun jsFree(h: Int): Unit = js("globalThis.knit.sql.free(h)")
private fun jsIsNull(h: Int, i: Int): Boolean = js("globalThis.knit.sql.isNull(h, i)")
private fun jsNumber(h: Int, i: Int): Double = js("globalThis.knit.sql.number(h, i)")
private fun jsString(h: Int, i: Int): String = js("globalThis.knit.sql.string(h, i)")
private fun jsBytes(h: Int, i: Int): String = js("globalThis.knit.binaryFromBytes(globalThis.knit.sql.bytes(h, i))")
private fun jsExec(sql: String): Unit = js("globalThis.knit.sql.exec(sql)")
private fun jsUserVersion(): Int = js("globalThis.knit.sql.userVersion()")
private fun jsChanged(): Unit = js("globalThis.knit.changed()")

/**
 * Bytes cross between Kotlin and JavaScript as a "binary string", one character per byte: one
 * string copy is far faster than moving a large PDF byte by byte.
 */
internal fun ByteArray.toBinaryString(): String {
    val chars = CharArray(size)
    for (i in indices) chars[i] = (this[i].toInt() and 0xFF).toChar()
    return chars.concatToString()
}

internal fun String.binaryToBytes(): ByteArray = ByteArray(length) { this[it].code.toByte() }

/** Opens the page's database, creating or migrating the schema like the phone drivers do. */
fun webDriver(): SqlDriver {
    val driver = WebSqlDriver()
    val version = jsUserVersion().toLong()
    val target = KnitDatabase.Schema.version
    when {
        version == 0L -> { KnitDatabase.Schema.create(driver); jsExec("PRAGMA user_version = $target") }
        version < target -> { KnitDatabase.Schema.migrate(driver, version, target); jsExec("PRAGMA user_version = $target") }
    }
    jsChanged()
    return driver
}

class WebSqlDriver : SqlDriver {
    private val listeners = HashMap<String, MutableSet<Query.Listener>>()
    private var transaction: Transaction? = null

    private inner class Transaction(override val enclosingTransaction: Transacter.Transaction?) : Transacter.Transaction() {
        override fun endTransaction(successful: Boolean): QueryResult<Unit> {
            if (enclosingTransaction == null) {
                jsExec(if (successful) "COMMIT" else "ROLLBACK")
                jsChanged()
            }
            transaction = enclosingTransaction as Transaction?
            return QueryResult.Unit
        }
    }

    override fun newTransaction(): QueryResult<Transacter.Transaction> {
        val enclosing = transaction
        val t = Transaction(enclosing)
        transaction = t
        if (enclosing == null) jsExec("BEGIN")
        return QueryResult.Value(t)
    }

    override fun currentTransaction(): Transacter.Transaction? = transaction

    private fun prepare(sql: String, binders: (SqlPreparedStatement.() -> Unit)?): Int {
        val h = jsPrepare(sql)
        try {
            binders?.invoke(Statement(h))
        } catch (e: Throwable) {
            jsFree(h); throw e
        }
        return h
    }

    override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> {
        val h = prepare(sql, binders)
        val changed = try { jsRun(h) } finally { jsFree(h) }
        if (transaction == null) jsChanged()
        return QueryResult.Value(changed.toLong())
    }

    override fun <R> executeQuery(
        identifier: Int?, sql: String, mapper: (SqlCursor) -> QueryResult<R>, parameters: Int,
        binders: (SqlPreparedStatement.() -> Unit)?,
    ): QueryResult<R> {
        val h = prepare(sql, binders)
        try {
            return QueryResult.Value(mapper(Cursor(h)).value)
        } finally {
            jsFree(h)
        }
    }

    override fun addListener(vararg queryKeys: String, listener: Query.Listener) {
        queryKeys.forEach { listeners.getOrPut(it) { LinkedHashSet() }.add(listener) }
    }

    override fun removeListener(vararg queryKeys: String, listener: Query.Listener) {
        queryKeys.forEach { listeners[it]?.remove(listener) }
    }

    override fun notifyListeners(vararg queryKeys: String) {
        val toNotify = LinkedHashSet<Query.Listener>()
        queryKeys.forEach { key -> listeners[key]?.let { toNotify.addAll(it) } }
        toNotify.forEach { it.queryResultsChanged() }
    }

    override fun close() = Unit

    private class Statement(private val h: Int) : SqlPreparedStatement {
        override fun bindBytes(index: Int, bytes: ByteArray?) = if (bytes == null) jsBindNull(h, index) else jsBindBytes(h, index, bytes.toBinaryString())
        override fun bindLong(index: Int, long: Long?) = if (long == null) jsBindNull(h, index) else jsBindNumber(h, index, long.toDouble())
        override fun bindDouble(index: Int, double: Double?) = if (double == null) jsBindNull(h, index) else jsBindNumber(h, index, double)
        override fun bindString(index: Int, string: String?) = if (string == null) jsBindNull(h, index) else jsBindString(h, index, string)
        override fun bindBoolean(index: Int, boolean: Boolean?) = if (boolean == null) jsBindNull(h, index) else jsBindNumber(h, index, if (boolean) 1.0 else 0.0)
    }

    private class Cursor(private val h: Int) : SqlCursor {
        override fun next(): QueryResult<Boolean> = QueryResult.Value(jsStep(h))
        override fun getString(index: Int): String? = if (jsIsNull(h, index)) null else jsString(h, index)
        override fun getLong(index: Int): Long? = if (jsIsNull(h, index)) null else jsNumber(h, index).toLong()
        override fun getBytes(index: Int): ByteArray? = if (jsIsNull(h, index)) null else jsBytes(h, index).binaryToBytes()
        override fun getDouble(index: Int): Double? = if (jsIsNull(h, index)) null else jsNumber(h, index)
        override fun getBoolean(index: Int): Boolean? = if (jsIsNull(h, index)) null else jsNumber(h, index) != 0.0
    }
}
