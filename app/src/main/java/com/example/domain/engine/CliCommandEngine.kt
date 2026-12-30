package com.example.domain.engine

import com.example.domain.model.AnalysisReport
import com.example.domain.model.DeviceDoctorReport

/**
 * Local CLI command runner mirroring `rea` terminal commands from `morluto/rea` v7.2.0.
 */
object CliCommandEngine {

    fun execute(
        rawCommand: String,
        activeReport: AnalysisReport?,
        allReports: List<AnalysisReport>,
        doctor: DeviceDoctorReport
    ): Pair<String, Boolean> {
        val trimmed = rawCommand.trim()
        if (trimmed.isEmpty()) return "" to false

        val normalized = if (trimmed.startsWith("rea ")) trimmed.removePrefix("rea ").trim() else trimmed
        val parts = normalized.split(Regex("\\s+"))
        val cmd = parts.firstOrNull()?.lowercase().orEmpty()
        val arg = parts.drop(1).joinToString(" ").trim()

        return when (cmd) {
            "help", "--help", "-h" -> {
                """
                REA Mobile CLI (v7.2.0) — Available commands:
                  rea doctor                Device & engine diagnostics
                  rea info                  Summary of active analyzed file
                  rea strings [filter]      List printable strings in active file
                  rea symbols [filter]      List ELF symbols / DEX classes
                  rea cluster               Show artifact clusters across evidence
                  rea urls                  List extracted URLs
                  rea wheel                 Show Python wheel RECORD checks
                  rea supabase <url/code>   Parse Supabase/PostgREST endpoints
                  rea export-json           Emit structured JSON evidence report
                  rea history               List locally saved analyses
                  rea help                  Show this command guide
                """.trimIndent() to false
            }

            "doctor" -> {
                val caps = doctor.capabilities.joinToString("\n") { (name, ok) ->
                    "  [${if (ok) "OK" else "--"}] $name"
                }
                """
                REA Doctor — ${doctor.engineVersion}
                Device:  ${doctor.deviceModel} (Android ${doctor.androidVersion})
                CPU ABI: ${doctor.cpuAbi} [${doctor.supportedAbis}]
                RAM:     ${doctor.availableRamMb} MB free / ${doctor.totalRamMb} MB total
                Storage: ${doctor.availableStorageMb} MB free

                Local Capabilities:
                $caps
                """.trimIndent() to false
            }

            "info" -> {
                val r = activeReport ?: return "No active artifact selected. Pick a file or run Live Self-APK Scan first." to true
                val facts = r.keyFacts.joinToString("\n") { (k, v) -> "  $k: $v" }
                """
                Target: ${r.fileName} (${r.targetType.displayName})
                SHA-256: ${r.sha256}
                Size: ${BinaryUtils.formatBytes(r.fileSizeBytes)} | Entropy: ${String.format("%.2f", r.entropy)}
                Summary: ${r.summary}

                Key Facts:
                $facts
                """.trimIndent() to false
            }

            "strings" -> {
                val r = activeReport ?: return "No active artifact. Open or analyze a file first." to true
                val matches = if (arg.isBlank()) r.extractedStrings else r.extractedStrings.filter { it.contains(arg, true) }
                if (matches.isEmpty()) "No printable strings matched \"$arg\"." to false
                else "Strings (${matches.size} match(es)):\n" + matches.take(80).joinToString("\n") to false
            }

            "symbols" -> {
                val r = activeReport ?: return "No active artifact. Open or analyze a file first." to true
                if (r.symbols.isNotEmpty()) {
                    val list = if (arg.isBlank()) r.symbols else r.symbols.filter { it.name.contains(arg, true) }
                    "Symbols (${list.size}):\n" + list.take(60).joinToString("\n") {
                        "${it.addressHex}  ${it.binding.padEnd(6)} ${it.type.padEnd(7)} ${it.name}"
                    } to false
                } else if (r.moduleRefs.isNotEmpty()) {
                    val list = if (arg.isBlank()) r.moduleRefs else r.moduleRefs.filter {
                        it.nodeId.contains(arg, true) || it.target.contains(arg, true)
                    }
                    "Module / Class Refs (${list.size}):\n" + list.take(60).joinToString("\n") {
                        "[${it.kind}] ${it.target}"
                    } to false
                } else {
                    "No symbols or module references recovered for ${r.fileName}." to false
                }
            }

            "cluster" -> {
                val r = activeReport ?: return "No active artifact. Open or analyze a file first." to true
                if (r.clusters.isEmpty()) "No evidence clusters generated." to false
                else r.clusters.joinToString("\n\n") { c ->
                    "● ${c.name} (${c.count} evidence refs)\n  ${c.summary}\n  IDs: ${c.evidenceIds.joinToString(", ")}"
                } to false
            }

            "urls" -> {
                val r = activeReport ?: return "No active artifact. Open or analyze a file first." to true
                if (r.detectedUrls.isEmpty()) "No URLs found in ${r.fileName}." to false
                else "URLs (${r.detectedUrls.size}):\n" + r.detectedUrls.joinToString("\n") to false
            }

            "wheel" -> {
                val r = activeReport ?: return "No active artifact. Open a .whl file first." to true
                if (r.wheelEntries.isEmpty()) "${r.fileName} has no Python wheel RECORD entries." to true
                else r.wheelEntries.take(60).joinToString("\n") { w ->
                    "[${w.status.padEnd(8)}] ${w.path}"
                } to false
            }

            "supabase" -> {
                if (arg.isBlank()) return "Usage: rea supabase <url or sdk snippet>" to true
                val hits = SupabaseAnalyzer.analyze(arg)
                if (hits.isEmpty()) "No Supabase or PostgREST endpoints detected." to false
                else hits.joinToString("\n\n") { ep ->
                    "${ep.method} ${ep.resourcePath} [${ep.resourceKind}]\nProvenance: ${ep.provenance}\nFilters: ${ep.filters.joinToString { "${it.column} ${it.operator} ${it.rawValue} (${it.inferredType})" }}\n${ep.replayCurl}"
                } to false
            }

            "export-json" -> {
                val r = activeReport ?: return "No active artifact. Open or analyze a file first." to true
                (r.rawJson.ifBlank { ReaAnalysisOrchestrator.toJsonString(r) }) to false
            }

            "history" -> {
                if (allReports.isEmpty()) "No saved analyses yet." to false
                else allReports.mapIndexed { idx, r ->
                    "${idx + 1}. [${r.targetType.badge}] ${r.fileName} (${BinaryUtils.formatBytes(r.fileSizeBytes)})"
                }.joinToString("\n") to false
            }

            else -> "Unknown command: \"$cmd\". Type `rea help` for supported commands." to true
        }
    }
}
