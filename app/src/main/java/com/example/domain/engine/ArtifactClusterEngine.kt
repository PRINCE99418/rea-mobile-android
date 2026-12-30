package com.example.domain.engine

import com.example.domain.model.ArtifactCluster
import com.example.domain.model.EvidenceItem

/**
 * REA v7.2.0 Artifact Clustering engine.
 * Clusters artifacts utilizing retained Evidence references and concise summaries.
 */
object ArtifactClusterEngine {

    fun cluster(evidence: List<EvidenceItem>): List<ArtifactCluster> {
        if (evidence.isEmpty()) return emptyList()
        val buckets = LinkedHashMap<String, MutableList<EvidenceItem>>()

        for (item in evidence) {
            val key = when {
                item.category.contains("Network", true) || item.category.contains("Supabase", true) -> "Networking & Backends"
                item.category.contains("ABI", true) || item.category.contains("Native", true) || item.category.contains("Layout", true) -> "Native ABI & Layout"
                item.category.contains("Symbol", true) || item.category.contains("Module", true) || item.category.contains("Export", true) -> "Code Graph & Symbols"
                item.category.contains("Permission", true) || item.category.contains("Signing", true) || item.category.contains("Entropy", true) -> "Security & Integrity"
                item.category.contains("Toolchain", true) || item.category.contains("Kernel", true) -> "Toolchains & Runtime"
                item.category.contains("IPC", true) || item.category.contains("Electron", true) -> "IPC & Host Bridge"
                else -> "Structure & Storage"
            }
            buckets.getOrPut(key) { mutableListOf() }.add(item)
        }

        return buckets.entries.map { (name, items) ->
            val summary = items.joinToString(" • ") { it.title }.take(180)
            ArtifactCluster(
                name = name,
                summary = summary,
                evidenceIds = items.map { it.id },
                count = items.size
            )
        }.sortedByDescending { it.count }
    }
}
