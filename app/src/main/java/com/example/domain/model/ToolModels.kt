package com.example.domain.model

import android.graphics.Bitmap

data class PostgRestFilter(
    val column: String,
    val operator: String,
    val rawValue: String,
    val inferredType: String
)

data class SupabaseEndpoint(
    val projectUrl: String,
    val resourcePath: String,
    val resourceKind: String, // rest/table, rpc, auth, storage, functions, realtime
    val method: String,
    val filters: List<PostgRestFilter>,
    val selectedColumns: List<String>,
    val orderClause: String?,
    val limit: Int?,
    val provenance: String,
    val confidence: EvidenceConfidence,
    val replayCurl: String,
    val replayKotlin: String,
    val synthesizedShape: String
)

data class ScreenshotDiffResult(
    val width: Int,
    val height: Int,
    val regionLeftPct: Float,
    val regionTopPct: Float,
    val regionRightPct: Float,
    val regionBottomPct: Float,
    val changedPixelCount: Int,
    val totalRegionPixels: Int,
    val changedPercent: Float,
    val changedBoundsText: String,
    val diffBitmap: Bitmap
)

data class CliEntry(
    val id: String = java.util.UUID.randomUUID().toString(),
    val command: String,
    val output: String,
    val isError: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis()
)

data class ChatMessage(
    val id: String = java.util.UUID.randomUUID().toString(),
    val role: String, // "user" or "model"
    val content: String,
    val reportName: String? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

sealed interface AgentUiState {
    data object Idle : AgentUiState
    data object Loading : AgentUiState
    data class Streaming(val text: String) : AgentUiState
    data class Success(val text: String) : AgentUiState
    data class Error(val message: String) : AgentUiState
}

data class DeviceDoctorReport(
    val deviceModel: String,
    val androidVersion: String,
    val cpuAbi: String,
    val supportedAbis: String,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val availableStorageMb: Long,
    val engineVersion: String,
    val capabilities: List<Pair<String, Boolean>>
)
