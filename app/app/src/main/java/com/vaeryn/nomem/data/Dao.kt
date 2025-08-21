package com.vaeryn.nomem.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface NoteDao {
    @Insert
    suspend fun insert(note: Note)

    @Query("SELECT * FROM notes ORDER BY createdAt DESC")
    fun getAll(): Flow<List<Note>>

    @Query("SELECT * FROM notes WHERE id = :id")
    suspend fun getById(id: String): Note?

    @Query("""
        SELECT id FROM notes
        WHERE syncStatus = 'PENDING'
        ORDER BY createdAt ASC
        LIMIT 1
    """)
    suspend fun findNextToSync(): String?

    @Query("""
        UPDATE notes
        SET syncStatus = 'PROGRESS'
        WHERE id = :id AND syncStatus = 'PENDING'
    """)
    suspend fun markInProgress(id: String): Int

    @Query("""
        UPDATE notes
        SET syncStatus = :status
        WHERE id = :id
    """)
    suspend fun markSyncStatus(id: String, status: SyncStatus)

    @Query("SELECT COUNT(*) FROM notes WHERE syncStatus = 'PENDING'")
    fun pendingCount(): Flow<Int>

    @Transaction
    suspend fun claimNextForUpload(): Note? {
        while (true) {
            val id = findNextToSync() ?: return null
            val updated = markInProgress(id)
            if (updated == 1) {
                return getById(id) // now has IN_PROGRESS status
            }
            // Lost the race; try again.
        }
    }

    @Query("SELECT * FROM notes WHERE syncStatus = :status")
    suspend fun getAllByStatus(status : SyncStatus) : List<Note>
}

@Dao
interface ProfileDao {
    @Insert
    suspend fun insert(profile: Profile)

    @Query("SELECT * FROM profiles ORDER BY name DESC")
    fun getAll(): Flow<List<Profile>>

    @Query("DELETE FROM profiles")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<Profile>)

    @Transaction
    suspend fun replaceAll(items: List<Profile>) {
        deleteAll()
        upsertAll(items)
    }
}

@Dao
interface ThoughtDao {
    @Upsert
    suspend fun insert(thought: Thought)

    data class ThoughtItem(
        val id: String,
        val text: String,
        val createdAt: Long,
    )

    @Query(
        """
        SELECT thoughts.id AS id, thoughts.thought AS text, notes.createdAt AS createdAt
        FROM thoughts
        JOIN notes ON notes.id = thoughts.noteId
        ORDER BY notes.createdAt DESC
        """
    )
    fun getAll(): Flow<List<ThoughtItem>>
}
