package com.vaeryn.nomem.data

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(entities = [Note::class, Profile::class, Thought::class], version = 1, exportSchema = false)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun noteDao(): NoteDao
    abstract fun profileDao(): ProfileDao
    abstract fun thoughtDao(): ThoughtDao
}
