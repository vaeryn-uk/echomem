package com.vaeryn.echomem.data

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [Note::class, Profile::class, Thought::class, Tag::class],
    version = 4,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun noteDao(): NoteDao
    abstract fun profileDao(): ProfileDao
    abstract fun thoughtDao(): ThoughtDao
    abstract fun tagDao(): TagDao
}
