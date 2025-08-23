package com.vaeryn.echomem.data

import androidx.room.Entity
import androidx.room.PrimaryKey

// Represents a locally stored audio note
// createdAt and duration are recorded when a note is saved
// syncStatus tracks the progress of an upload job (pending/progress/complete)
// syncedAt will be filled in when the note successfully syncs
// profileId associates the note with a specific user profile

/**
 * Status of syncing to a remote server.
 */
enum class SyncStatus {
    PENDING,
    PROGRESS,
    FAILED,
    UPLOADED,
    COMPLETED,
}

@Entity(tableName = "notes")
data class Note(
    @PrimaryKey val id: String,
    val filePath: String,
    val createdAt: Long,
    val syncStatus: SyncStatus = SyncStatus.PENDING,
    val syncedAt: Long? = null,
    val profileId: String,
    val duration: Float,
)

@Entity(tableName = "profiles")
data class Profile(
    @PrimaryKey val id: String,
    val name: String,
)

@Entity(tableName = "thoughts")
data class Thought(
    @PrimaryKey val id: String,
    val noteId: String,
    val profileId: String,
    val thought: String,
    val isTodo: Boolean,
    val dueDate: Long? = null,
    val completedAt: Long? = null,
    val tags: String = "",
)


