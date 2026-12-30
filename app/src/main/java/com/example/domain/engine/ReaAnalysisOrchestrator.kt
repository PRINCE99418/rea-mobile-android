package com.example.domain.engine

import com.example.domain.model.AnalysisReport
import com.example.domain.model.EvidenceConfidence
import com.example.domain.model.EvidenceItem
import com.example.domain.model.TargetType
import org.json.JSONArray
import org.json.JSONObject

/**
 * Central orchestrator that inspects magic bytes & file extensions, routes to the
 * matching real local analysis engine, clusters evidence, and generates structured JSON.
 */
object ReaAnalysisOrchestrator {

    fun analyzeBytes(fileName: String, rawBytes: ByteArray): AnalysisReport {
        val sha256 = BinaryUtils.sha256Hex(rawBytes)
        val entropy = BinaryUtils.shannonEntropy(rawBytes)
        val lowerName = fileName.lowercase()

        val baseReport = when {
            ElfAnalyzer.isElf(rawBytes) -> ElfAnalyzer.analyze(fileName, rawBytes, sha256, entropy)
            ApkDexAnalyzer.isDex(rawBytes) -> ApkDexAnalyzer.analyzeDex(fileName, rawBytes, sha256, entropy)
            ArchiveFormatsAnalyzer.isAmigaHunk(rawBytes) -> ArchiveFormatsAnalyzer.analyzeAmigaHunk(fileName, rawBytes, sha256, entropy)
            ArchiveFormatsAnalyzer.isRomfs(rawBytes) -> ArchiveFormatsAnalyzer.analyzeRomfs(fileName, rawBytes, sha256, entropy)
            ArchiveFormatsAnalyzer.isSqlite(rawBytes) -> ArchiveFormatsAnalyzer.analyzeSqlite(fileName, rawBytes, sha256, entropy)
            JsAsarAnalyzer.isAsar(fileName, rawBytes) -> JsAsarAnalyzer.analyzeAsar(fileName, rawBytes, sha256, entropy)
            ApkDexAnalyzer.isZip(rawBytes) && lowerName.endsWith(".whl") -> ArchiveFormatsAnalyzer.analyzePythonWheel(fileName, rawBytes, sha256, entropy)
            ApkDexAnalyzer.isZip(rawBytes) -> ApkDexAnalyzer.analyzeApkOrZip(fileName, rawBytes, sha256, entropy, forceApk = lowerName.endsWith(".apk"))
            lowerName.endsWith(".js") || lowerName.endsWith(".mjs") || lowerName.endsWith(".cjs") || lowerName.endsWith(".ts") || lowerName.endsWith(".json") ->
                JsAsarAnalyzer.analyzeJavaScript(fileName, rawBytes, sha256, entropy)
            else -> analyzeGenericBinary(fileName, rawBytes, sha256, entropy)
        }

        // Cross-cutting Supabase/PostgREST scan across recovered URLs & strings
        val combinedText = (baseReport.detectedUrls + baseReport.extractedStrings.take(120)).joinToString("\n")
        val supabaseHits = SupabaseAnalyzer.analyze(combinedText)
        val enrichedEvidence = baseReport.evidence.toMutableList()
        if (supabaseHits.isNotEmpty() && enrichedEvidence.none { it.category.contains("Supabase", true) }) {
            enrichedEvidence.add(
                EvidenceItem(
                    category = "Supabase SDK",
                    title = "${supabaseHits.size} Supabase/PostgREST Endpoint(s) Found",
                    detail = supabaseHits.take(4).joinToString("\n") { "${it.method} ${it.resourcePath} (${it.filters.size} filter(s))" },
                    confidence = EvidenceConfidence.DERIVED,
                    sourceRef = "URL/String scan"
                )
            )
        }

        val clusters = ArtifactClusterEngine.cluster(enrichedEvidence)
        val completed = baseReport.copy(
            evidence = enrichedEvidence,
            clusters = clusters
        )
        return completed.copy(rawJson = toJsonString(completed))
    }

    /**
     * Disk-backed entry point for arbitrarily large APK / ZIP files (prevents 24 MB truncation EOF).
     */
    fun analyzeFile(fileName: String, file: java.io.File): AnalysisReport {
        val header = BinaryUtils.readHeaderBytes(file, 256 * 1024)
        val lowerName = fileName.lowercase()
        return if (ApkDexAnalyzer.isZip(header) && !lowerName.endsWith(".whl")) {
            val sha256 = BinaryUtils.sha256HexFile(file)
            val entropy = BinaryUtils.shannonEntropy(header)
            val baseReport = ApkDexAnalyzer.analyzeApkOrZipFile(
                fileName = fileName,
                file = file,
                sha256 = sha256,
                entropy = entropy,
                forceApk = lowerName.endsWith(".apk")
            )
            val combinedText = (baseReport.detectedUrls + baseReport.extractedStrings.take(120)).joinToString("\n")
            val supabaseHits = SupabaseAnalyzer.analyze(combinedText)
            val enrichedEvidence = baseReport.evidence.toMutableList()
            if (supabaseHits.isNotEmpty() && enrichedEvidence.none { it.category.contains("Supabase", true) }) {
                enrichedEvidence.add(
                    EvidenceItem(
                        category = "Supabase SDK",
                        title = "${supabaseHits.size} Supabase/PostgREST Endpoint(s) Found",
                        detail = supabaseHits.take(4).joinToString("\n") { "${it.method} ${it.resourcePath} (${it.filters.size} filter(s))" },
                        confidence = EvidenceConfidence.DERIVED,
                        sourceRef = "URL/String scan"
                    )
                )
            }
            val clusters = ArtifactClusterEngine.cluster(enrichedEvidence)
            val completed = baseReport.copy(evidence = enrichedEvidence, clusters = clusters)
            completed.copy(rawJson = toJsonString(completed))
        } else {
            val bytes = file.inputStream().use { stream ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                val limit = 24 * 1024 * 1024
                while (total < limit) {
                    val n = stream.read(buf, 0, minOf(buf.size, limit - total))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
                out.toByteArray()
            }
            analyzeBytes(fileName, bytes)
        }
    }

    private fun analyzeGenericBinary(
        fileName: String,
        bytes: ByteArray,
        sha256: String,
        entropy: Double
    ): AnalysisReport {
        val strings = BinaryUtils.extractPrintableStrings(bytes, minLength = 5, maxCount = 350)
        val urls = BinaryUtils.extractUrls(strings)
        val evidence = mutableListOf(
            EvidenceItem(
                category = "Binary Probe",
                title = "Generic Local File Inspection",
                detail = "Size: ${BinaryUtils.formatBytes(bytes.size.toLong())} • Entropy: ${String.format("%.2f", entropy)} • Printable strings: ${strings.size}",
                confidence = EvidenceConfidence.VERIFIED,
                sourceRef = "Raw bytes"
            )
        )
        if (urls.isNotEmpty()) {
            evidence.add(
                EvidenceItem(
                    category = "Networking",
                    title = "${urls.size} URL(s) Found in Printable Strings",
                    detail = urls.take(6).joinToString("\n"),
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = "strings"
                )
            )
        }
        if (entropy > 7.2) {
            evidence.add(
                EvidenceItem(
                    category = "Entropy Alert",
                    title = "High Entropy (${String.format("%.2f", entropy)} bits/byte)",
                    detail = "Likely encrypted, compressed, or packed binary blob.",
                    confidence = EvidenceConfidence.INFERRED,
                    sourceRef = "Shannon entropy"
                )
            )
        }
        return AnalysisReport(
            fileName = fileName,
            fileSizeBytes = bytes.size.toLong(),
            sha256 = sha256,
            entropy = entropy,
            targetType = TargetType.GENERIC_BINARY,
            summary = "Raw local file (${BinaryUtils.formatBytes(bytes.size.toLong())}) with ${strings.size} printable strings and ${urls.size} URL(s).",
            keyFacts = listOf(
                "File Size" to BinaryUtils.formatBytes(bytes.size.toLong()),
                "Entropy" to String.format("%.2f / 8.00", entropy),
                "Printable Strings" to strings.size.toString(),
                "URLs Found" to urls.size.toString()
            ),
            evidence = evidence,
            extractedStrings = strings,
            detectedUrls = urls,
            hexPreview = BinaryUtils.hexDump(bytes, 0, 512),
            limitations = listOf("Unknown binary magic; scanned with universal printable string extractor, URL finder, Shannon entropy, and hex preview.")
        )
    }

    fun toJsonString(report: AnalysisReport): String {
        val root = JSONObject()
        root.put("engine", "rea-mobile-7.2.0")
        root.put("fileName", report.fileName)
        root.put("targetType", report.targetType.name)
        root.put("fileSizeBytes", report.fileSizeBytes)
        root.put("sha256", report.sha256)
        root.put("entropy", String.format(java.util.Locale.US, "%.3f", report.entropy))
        root.put("summary", report.summary)

        val factsObj = JSONObject()
        report.keyFacts.forEach { (k, v) -> factsObj.put(k, v) }
        root.put("keyFacts", factsObj)

        val evArr = JSONArray()
        report.evidence.forEach { e ->
            evArr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("category", e.category)
                    .put("title", e.title)
                    .put("detail", e.detail)
                    .put("confidence", e.confidence.label)
                    .put("sourceRef", e.sourceRef)
            )
        }
        root.put("evidence", evArr)

        val clusterArr = JSONArray()
        report.clusters.forEach { c ->
            clusterArr.put(
                JSONObject()
                    .put("name", c.name)
                    .put("count", c.count)
                    .put("summary", c.summary)
                    .put("evidenceIds", JSONArray(c.evidenceIds))
            )
        }
        root.put("clusters", clusterArr)

        root.put("toolchains", JSONArray(report.toolchains))
        root.put("abiNotes", JSONArray(report.abiNotes))
        root.put("detectedUrls", JSONArray(report.detectedUrls))
        root.put("limitations", JSONArray(report.limitations))
        return root.toString(2)
    }
}
