package com.example.tputracking.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "attendance",
    indices = [
        Index(value = ["accountId", "subject", "dateTime"], unique = true),
        Index(value = ["accountId"])
    ]
)
data class AttendanceEntity(

    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,

    val accountId: String,

    val subject: String,

    val teacher: String = "",

    val dateTime: String,

    val visited: Boolean = true
)
