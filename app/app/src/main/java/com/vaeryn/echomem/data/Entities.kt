package com.vaeryn.echomem.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.vaeryn.echomem.feature.ProfileSelect
import java.time.LocalDate
import java.util.Date
import java.util.UUID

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
    // Duration in seconds.
    val duration: Float,
)

@Entity(tableName = "profiles")
data class Profile(
    @PrimaryKey val id: String,
    val name: String,
    val lastThoughtSync: Date? = null,
)

@Entity(tableName = "thoughts")
data class Thought(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val noteId: String = UUID.randomUUID().toString(),
    val profileId: String = UUID.randomUUID().toString(),
    val thought: String,
    val createdAt: Date = Date(),
    val title: String? = null,
    val isTodo: Boolean,
    val dueDate: LocalDate? = null,
    val completedAt: Date? = null,
    val tags: String = "",
    val lastUpdated: Date = Date(),
    val deletedAt: Date? = null,
    val locallyDeletedAt: Date? = null,
)

