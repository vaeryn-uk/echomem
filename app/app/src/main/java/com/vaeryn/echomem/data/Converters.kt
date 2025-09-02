package com.vaeryn.echomem.data

import androidx.room.TypeConverter
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Date

class Converters {
    @TypeConverter
    fun fromSyncStatus(status: SyncStatus): String = status.name

    @TypeConverter
    fun toSyncStatus(value: String): SyncStatus = SyncStatus.valueOf(value)

    @TypeConverter
    fun fromLocalDate(d: LocalDate): String = d.toString()

    @TypeConverter
    fun toLocalDate(s: String): LocalDate = LocalDate.parse(s)

    @TypeConverter
    fun fromDate(d: Date): String = d.toInstant().toString()

    @TypeConverter
    fun toDate(s: String): Date = Date.from(
        Instant.from(DateTimeFormatter.ISO_DATE_TIME.parse(s))
    )

    @TypeConverter
    fun fromEnum(sort: ThoughtDao.ThoughtSort): String = sort.dbValue

    @TypeConverter
    fun toEnum(value: String): ThoughtDao.ThoughtSort =
        ThoughtDao.ThoughtSort.entries.first { it.dbValue == value }
}

