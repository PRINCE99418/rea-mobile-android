package com.example.domain.model

import java.util.UUID

enum class TargetType(val displayName: String, val badge: String) {
    APK("Android APK", "APK"),
    DEX("Dalvik DEX", "DEX"),
    ELF("Native ELF Binary", "ELF"),
    JS_BUNDLE("JavaScript / TS", "JS"),
    ASAR("Electron ASAR", "ASAR"),
    PYTHON_WHEEL("Python Wheel", "WHL"),
    AMIGA_HUNK("Amiga Hunk", "HUNK"),
    ROMFS("Linux romfs", "ROMFS"),
    SQLITE("SQLite Database", "SQLITE"),
    ZIP_ARCHIVE("ZIP Archive", "ZIP"),
    GENERIC_BINARY("Binary / Raw File", "BIN")
}

enum class EvidenceConfidence(val label: String) {
    VERIFIED("VERIFIED"),
    DERIVED("DERIVED"),
    INFERRED("INFERRED")
}

data class EvidenceItem(
    val id: String = UUID.randomUUID().toString().take(8),
    val category: String,
    val title: String,
    val detail: String,
    val confidence: EvidenceConfidence = EvidenceConfidence.VERIFIED,
    val sourceRef: String = ""
)

data class ArtifactCluster(
    val name: String,
    val summary: String,
    val evidenceIds: List<String>,
    val count: Int = evidenceIds.size
)

data class ModuleReference(
    val nodeId: String,
    val sourceFile: String,
    val target: String,
    val kind: String // import, require, ipc, class, symbol, dynamic, hunk, file
)

data class SymbolEntry(
    val name: String,
    val addressHex: String,
    val size: Long,
    val type: String,
    val binding: String,
    val section: String
)

data class SectionEntry(
    val name: String,
    val type: String,
    val addressHex: String,
    val offsetHex: String,
    val size: Long,
    val flags: String
)

data class WheelCheckEntry(
    val path: String,
    val expectedSha256: String?,
    val actualSha256: String?,
    val expectedSize: Long?,
    val actualSize: Long?,
    val status: String // OK, MISMATCH, MISSING, EXTRA
)

data class AnalysisReport(
    val id: String = UUID.randomUUID().toString(),
    val fileName: String,
    val fileSizeBytes: Long,
    val sha256: String,
    val entropy: Double,
    val targetType: TargetType,
    val timestampMs: Long = System.currentTimeMillis(),
    val summary: String,
    val keyFacts: List<Pair<String, String>> = emptyList(),
    val evidence: List<EvidenceItem> = emptyList(),
    val clusters: List<ArtifactCluster> = emptyList(),
    val sections: List<SectionEntry> = emptyList(),
    val symbols: List<SymbolEntry> = emptyList(),
    val moduleRefs: List<ModuleReference> = emptyList(),
    val wheelEntries: List<WheelCheckEntry> = emptyList(),
    val extractedStrings: List<String> = emptyList(),
    val detectedUrls: List<String> = emptyList(),
    val hexPreview: String = "",
    val limitations: List<String> = emptyList(),
    val toolchains: List<String> = emptyList(),
    val abiNotes: List<String> = emptyList(),
    val rawJson: String = ""
)
