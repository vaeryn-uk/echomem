package com.vaeryn.nomem.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "notes")
data class Note(
    @PrimaryKey val id: String,
    val filePath: String,
    val timestamp: Long
)
