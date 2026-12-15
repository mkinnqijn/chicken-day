package com.nevoit.cresto.data.todo

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.nevoit.cresto.R

internal const val TODO_DATABASE_NAME = "todo_database"
internal const val TODO_DATABASE_VERSION = 32
private const val FIRST_MIGRATABLE_VERSION = 25

/** One process-wide gate. Neither an empty replacement nor a partial import may be synced. */
interface ProtectedLibrary {
    val libraryProblem: LibraryProblem?
}

sealed class LibraryProblem {
    data class Incompatible(val version: Int) : LibraryProblem()
    data object CannotOpen : LibraryProblem()
    data object IncompleteRestore : LibraryProblem()
}

fun Context.isLibraryProtected(): Boolean = (applicationContext as? ProtectedLibrary)?.libraryProblem != null

fun Activity.showLibraryProblemIfNeeded(): Boolean {
    val problem = (applicationContext as? ProtectedLibrary)?.libraryProblem ?: return false
    val message = when (problem) {
        is LibraryProblem.Incompatible -> getString(
            R.string.library_incompatible, problem.version, FIRST_MIGRATABLE_VERSION, TODO_DATABASE_VERSION
        )
        LibraryProblem.CannotOpen -> getString(R.string.library_cannot_open)
        LibraryProblem.IncompleteRestore -> getString(R.string.library_incomplete_restore)
    }
    AlertDialog.Builder(this)
        .setTitle(R.string.library_protected)
        .setMessage(message)
        .setPositiveButton(android.R.string.ok) { _, _ -> finish() }
        .setOnCancelListener { finish() }
        .show()
    return true
}

/** Check the real SQLite version, including committed WAL pages, without offering to repair/delete it. */
internal fun Context.existingTodoVersion(): Int? {
    val file = getDatabasePath(TODO_DATABASE_NAME)
    if (!file.exists() || file.length() == 0L) return null
    return SQLiteDatabase.openDatabase(
        file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
        { /* The Android default corruption handler deletes the original. Never do so during a probe. */ }
    ).use { it.version }
}

fun prepareLibrary(
    context: Context,
    database: () -> TodoDatabase,
    recoverCourses: () -> Unit
): LibraryProblem? = checkLibraryStartup(
    readVersion = { context.existingTodoVersion() },
    migrate = {
        // Room validates the migrated schema and rolls back the upgrade transaction if it fails.
        check(database().openHelper.writableDatabase.version == TODO_DATABASE_VERSION)
    },
    recoverCourses = recoverCourses
)

internal fun checkLibraryStartup(
    readVersion: () -> Int?,
    migrate: () -> Unit,
    recoverCourses: () -> Unit
): LibraryProblem? {
    try {
        val version = readVersion()
        if (version != null) {
            if (version !in FIRST_MIGRATABLE_VERSION..TODO_DATABASE_VERSION) {
                return LibraryProblem.Incompatible(version)
            }
            if (version != TODO_DATABASE_VERSION) migrate()
        }
    } catch (_: Exception) {
        return LibraryProblem.CannotOpen
    }
    return try {
        recoverCourses()
        null
    } catch (_: Exception) {
        LibraryProblem.IncompleteRestore
    }
}
