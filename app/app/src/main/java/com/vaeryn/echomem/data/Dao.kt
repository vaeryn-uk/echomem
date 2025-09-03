package com.vaeryn.echomem.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.util.Date

@Dao
interface NoteDao {
    @Insert
    suspend fun insert(note: Note)

    @Query("SELECT * FROM notes ORDER BY createdAt DESC")
    fun getAll(): Flow<List<Note>>

    @Query("SELECT * FROM notes WHERE profileId = :profileId ORDER BY createdAt DESC")
    fun getAllByProfile(profileId: String): Flow<List<Note>>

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

    fun pendingCount(): Flow<Int> = statusCount(SyncStatus.PENDING)

    @Query("SELECT COUNT(*) FROM notes WHERE syncStatus = :status")
    fun statusCount(status : SyncStatus) : Flow<Int>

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

    @Query("SELECT * FROM notes WHERE syncStatus = :status ORDER BY createdAt DESC")
    fun getAllByStatusFlow(status: SyncStatus): Flow<List<Note>>

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface ProfileDao {
    @Insert
    suspend fun insert(profile: Profile)

    @Query("SELECT * FROM profiles ORDER BY name DESC")
    fun getAll(): Flow<List<Profile>>

    @Query("SELECT * FROM profiles")
    suspend fun list(): List<Profile>

    @Query("SELECT * FROM profiles WHERE id = :id")
    suspend fun find(id: String): Profile?

    @Query("DELETE FROM profiles")
    suspend fun deleteAll()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<Profile>)

    @Transaction
    suspend fun replaceAll(items: List<Profile>) {
        deleteAll()
        upsertAll(items)
    }

    @Query("UPDATE profiles SET lastThoughtSync = :date WHERE id = :id")
    suspend fun updateLastThoughtSync(id: String, date: Date = Date())
}

@Dao
interface ThoughtDao {
    @Upsert
    suspend fun insert(thought: Thought)

    @Query("SELECT * FROM thoughts WHERE profileId = :profileId AND locallyDeletedAt IS NULL AND deletedAt IS NULL")
    fun getAllByProfile(profileId: String): Flow<List<Thought>>

    enum class ThoughtSort(val dbValue: String) {
        LatestFirst("latest_first"),
        OldestFirst("oldest_first"),
        DueDate("due_date");
    }

    @Query("""
        SELECT * FROM thoughts
        WHERE profileId = :profileId
          AND locallyDeletedAt IS NULL AND deletedAt IS NULL
          AND (:tag = '' OR tags LIKE '%' || '|' || :tag || '|' || '%')
          AND (:sort != 'due_date' OR dueDate IS NOT NULL)
        ORDER BY
          CASE WHEN :sort = 'latest_first' THEN createdAt END DESC,
          CASE WHEN :sort = 'oldest_first' THEN createdAt END ASC,
          CASE WHEN :sort = 'due_date'     THEN dueDate   END ASC,
          id
        LIMIT 100
    """)
    fun filter(
        profileId: String,
        tag: String = "",
        sort: ThoughtSort = ThoughtSort.LatestFirst,
    ): Flow<List<Thought>>

    @Query("UPDATE thoughts SET locallyDeletedAt = :date WHERE id IN (:id)")
    suspend fun markDeleted(id: List<String>, date: Date = Date())

    @Query("SELECT * FROM thoughts WHERE locallyDeletedAt IS NOT NULL")
    suspend fun getAllDeleted(): List<Thought>

    @Query("DELETE FROM thoughts WHERE id = :id")
    suspend fun purge(id: String)

    @Query("SELECT COUNT(*) FROM thoughts WHERE locallyDeletedAt IS NOT NULL")
    fun pendingDeletion() :  Flow<Int>

    @Query("SELECT MAX(lastUpdated) FROM thoughts")
    suspend fun getLastUpdated(): Date?
}

@Dao
interface TagDao {
    @Query("INSERT OR IGNORE INTO tags(name) VALUES(:name)")
    suspend fun insertIfNotExists(name: String): Long

    @Query("SELECT * FROM tags ORDER BY name ASC")
    fun getAllTags(): Flow<List<Tag>>

    @Query("SELECT name FROM tags WHERE hiddenAt IS NULL ORDER BY name ASC")
    fun getVisibleTagNames(): Flow<List<String>>

    @Query("""
        UPDATE tags
        SET hiddenAt = CASE 
            WHEN hiddenAt IS NULL THEN :now 
            ELSE NULL 
        END
        WHERE name = :name
    """)
    suspend fun toggleVisibility(name: String, now: Date = Date())
}
