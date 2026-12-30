package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "saved_reports")
data class SavedReportEntity(
    @PrimaryKey val id: String,
    val fileName: String,
    val fileSizeBytes: Long,
    val sha256: String,
    val entropy: Double,
    val targetTypeName: String,
    val timestampMs: Long,
    val summary: String,
    val payloadJson: String
)

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val role: String,
    val content: String,
    val reportName: String?,
    val timestampMs: Long
)
