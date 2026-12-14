package com.everydayta.app

/**
 * Runs a local data mutation and its durable side effects in one SQLite
 * transaction. Nested callers reuse the surrounding transaction.
 */
inline fun <T> Store.withTransaction(block: () -> T): T {
    val db = writableDatabase
    val owner = !db.inTransaction()
    if (owner) db.beginTransaction()
    try {
        val result = block()
        if (owner) db.setTransactionSuccessful()
        return result
    } finally {
        if (owner) db.endTransaction()
    }
}
