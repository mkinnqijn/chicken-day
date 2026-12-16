package com.nevoit.cresto.data.todo

import androidx.sqlite.db.SupportSQLiteDatabase

// Local metadata, like chicken_local_ids: not a Room entity, synced row or backup field.
// Only opaque share IDs belong here; drafts stay in noBackupFilesDir.
private fun SupportSQLiteDatabase.ensureReviewReceipts() {
    check(inTransaction()) // Must use Room's transaction connection, never a second database.
    execSQL("CREATE TABLE IF NOT EXISTS chicken_review_receipts (batch_id TEXT NOT NULL PRIMARY KEY)")
}

/** Roll back the receipt together with all parents and children on any import failure. */
internal fun SupportSQLiteDatabase.claimSharedReview(id: String): Boolean {
    require(id.isNotBlank())
    ensureReviewReceipts()
    return compileStatement("INSERT OR IGNORE INTO chicken_review_receipts(batch_id) VALUES (?)").use {
        it.bindString(1, id)
        it.executeInsert() != -1L
    }
}

/** Called under the review queue's lock, with a freshly read snapshot of the entire draft file. */
internal fun SupportSQLiteDatabase.reconcileSharedReviews(savedIds: Set<String>): Set<String> {
    ensureReviewReceipts()
    val receipts = query("SELECT batch_id FROM chicken_review_receipts").use { cursor ->
        buildSet { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }
    // Forget a receipt only once a later disk read proves the draft is gone.
    // Never expire by age or at file-write time: cleanup itself can fail or be interrupted.
    for (id in receipts - savedIds) {
        execSQL("DELETE FROM chicken_review_receipts WHERE batch_id = ?", arrayOf(id))
    }
    return receipts.intersect(savedIds)
}
