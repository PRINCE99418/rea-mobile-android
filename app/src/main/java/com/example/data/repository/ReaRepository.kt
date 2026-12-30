package com.example.data.repository

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.OpenableColumns
import com.example.data.local.ChatMessageEntity
import com.example.data.local.ReaDao
import com.example.data.local.SavedReportEntity
import com.example.domain.engine.ReaAnalysisOrchestrator
import com.example.domain.model.AnalysisReport
import com.example.domain.model.ArtifactCluster
import com.example.domain.model.ChatMessage
import com.example.domain.model.DeviceDoctorReport
import com.example.domain.model.EvidenceConfidence
import com.example.domain.model.EvidenceItem
import com.example.domain.model.ModuleReference
import com.example.domain.model.SectionEntry
import com.example.domain.model.SymbolEntry
import com.example.domain.model.TargetType
import com.example.domain.model.WheelCheckEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

class ReaRepository(
    private val context: Context,
    private val dao: ReaDao
) {
    private val maxReadBytes = 24 * 1024 * 1024 // 24 MB safe mobile cap (prevents OOM on Redmi Note 10S)

    val reportsFlow: Flow<List<AnalysisReport>> = dao.observeReports().map { list ->
        list.mapNotNull { entity -> decodeEntity(entity) }
    }

    val chatMessagesFlow: Flow<List<ChatMessage>> = dao.observeChatMessages().map { list ->
        list.map { e ->
            ChatMessage(
                id = e.id,
                role = e.role,
                content = e.content,
                reportName = e.reportName,
                timestampMs = e.timestampMs
            )
        }
    }

    suspend fun analyzeUri(uri: Uri): AnalysisReport = withContext(Dispatchers.IO) {
        val fileName = resolveFileName(uri)
        val lowerName = fileName.lowercase()
        val isLargeArchive = lowerName.endsWith(".apk") || lowerName.endsWith(".zip") || lowerName.endsWith(".aab")
        val report = if (isLargeArchive) {
            val tempFile = File.createTempFile("rea_scan_", ".tmp", context.cacheDir)
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    tempFile.outputStream().use { output -> input.copyTo(output, bufferSize = 16 * 1024) }
                } ?: throw IllegalStateException("Could not open selected file.")
                ReaAnalysisOrchestrator.analyzeFile(fileName, tempFile)
            } finally {
                tempFile.delete()
            }
        } else {
            val bytes = context.contentResolver.openInputStream(uri)?.use { stream ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (total < maxReadBytes) {
                    val n = stream.read(buf, 0, minOf(buf.size, maxReadBytes - total))
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    total += n
                }
                out.toByteArray()
            } ?: throw IllegalStateException("Could not open selected file.")
            ReaAnalysisOrchestrator.analyzeBytes(fileName, bytes)
        }
        saveReport(report)
        report
    }

    suspend fun analyzeSelfApk(): AnalysisReport = withContext(Dispatchers.IO) {
        val apkPath = context.applicationInfo.sourceDir
        val apkFile = File(apkPath)
        val report = ReaAnalysisOrchestrator.analyzeFile("REA-Mobile-self.apk", apkFile)
        saveReport(report)
        report
    }

    suspend fun saveReport(report: AnalysisReport) = withContext(Dispatchers.IO) {
        dao.insertReport(encodeEntity(report))
    }

    suspend fun deleteReport(id: String) = withContext(Dispatchers.IO) {
        dao.deleteReportById(id)
    }

    suspend fun clearAllReports() = withContext(Dispatchers.IO) {
        dao.clearReports()
    }

    suspend fun saveChatMessage(message: ChatMessage) = withContext(Dispatchers.IO) {
        dao.insertChatMessage(
            ChatMessageEntity(
                id = message.id,
                role = message.role,
                content = message.content,
                reportName = message.reportName,
                timestampMs = message.timestampMs
            )
        )
    }

    suspend fun clearChat() = withContext(Dispatchers.IO) {
        dao.clearChatMessages()
    }

    fun getDeviceDoctor(): DeviceDoctorReport {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val stat = StatFs(Environment.getDataDirectory().path)
        val freeStorageMb = (stat.availableBlocksLong * stat.blockSizeLong) / (1024 * 1024)

        return DeviceDoctorReport(
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
            androidVersion = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            cpuAbi = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
            supportedAbis = Build.SUPPORTED_ABIS.joinToString(", "),
            totalRamMb = memInfo.totalMem / (1024 * 1024),
            availableRamMb = memInfo.availMem / (1024 * 1024),
            availableStorageMb = freeStorageMb,
            engineVersion = "REA Mobile v7.2.0 (morluto/rea port)",
            capabilities = listOf(
                "APK / DEX / ZIP Parser" to true,
                "ELF32/64 + ARMv7/MIPS32 ABI Flags" to true,
                "Dynamic Symbols & Load Base Derivation" to true,
                "Fortran & Compiler Toolchain ID" to true,
                "Kernel Module vermagic Inspector" to true,
                "Electron ASAR & JS Module Graph" to true,
                "Python Wheel (.whl) RECORD SHA-256" to true,
                "Amiga Hunk & Linux romfs Offline" to true,
                "SQLite 3 Schema Carver" to true,
                "Supabase & PostgREST Filter Replay" to true,
                "Screenshot Region Diff Engine" to true,
                "Artifact Clustering & Node ID Filter" to true,
                "AI Reverse Engineering Agent (Gemini)" to true
            )
        )
    }

    private fun resolveFileName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val name = c.getString(idx)
                    if (!name.isNullOrBlank()) return name
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "artifact.bin"
    }

    private fun encodeEntity(r: AnalysisReport): SavedReportEntity {
        val obj = JSONObject()
        obj.put("keyFacts", JSONArray().apply {
            r.keyFacts.forEach { (k, v) -> put(JSONObject().put("k", k).put("v", v)) }
        })
        obj.put("evidence", JSONArray().apply {
            r.evidence.forEach {
                put(
                    JSONObject()
                        .put("id", it.id)
                        .put("category", it.category)
                        .put("title", it.title)
                        .put("detail", it.detail)
                        .put("confidence", it.confidence.name)
                        .put("sourceRef", it.sourceRef)
                )
            }
        })
        obj.put("clusters", JSONArray().apply {
            r.clusters.forEach {
                put(
                    JSONObject()
                        .put("name", it.name)
                        .put("summary", it.summary)
                        .put("evidenceIds", JSONArray(it.evidenceIds))
                )
            }
        })
        obj.put("sections", JSONArray().apply {
            r.sections.take(150).forEach {
                put(
                    JSONObject()
                        .put("name", it.name)
                        .put("type", it.type)
                        .put("addr", it.addressHex)
                        .put("off", it.offsetHex)
                        .put("size", it.size)
                        .put("flags", it.flags)
                )
            }
        })
        obj.put("symbols", JSONArray().apply {
            r.symbols.take(150).forEach {
                put(
                    JSONObject()
                        .put("name", it.name)
                        .put("addr", it.addressHex)
                        .put("size", it.size)
                        .put("type", it.type)
                        .put("bind", it.binding)
                        .put("sec", it.section)
                )
            }
        })
        obj.put("moduleRefs", JSONArray().apply {
            r.moduleRefs.take(150).forEach {
                put(
                    JSONObject()
                        .put("nodeId", it.nodeId)
                        .put("src", it.sourceFile)
                        .put("target", it.target)
                        .put("kind", it.kind)
                )
            }
        })
        obj.put("wheelEntries", JSONArray().apply {
            r.wheelEntries.take(150).forEach {
                put(
                    JSONObject()
                        .put("path", it.path)
                        .put("expSha", it.expectedSha256 ?: "")
                        .put("actSha", it.actualSha256 ?: "")
                        .put("expSize", it.expectedSize ?: -1L)
                        .put("actSize", it.actualSize ?: -1L)
                        .put("status", it.status)
                )
            }
        })
        obj.put("strings", JSONArray(r.extractedStrings.take(250)))
        obj.put("urls", JSONArray(r.detectedUrls))
        obj.put("hexPreview", r.hexPreview)
        obj.put("limitations", JSONArray(r.limitations))
        obj.put("toolchains", JSONArray(r.toolchains))
        obj.put("abiNotes", JSONArray(r.abiNotes))
        obj.put("rawJson", r.rawJson)

        return SavedReportEntity(
            id = r.id,
            fileName = r.fileName,
            fileSizeBytes = r.fileSizeBytes,
            sha256 = r.sha256,
            entropy = r.entropy,
            targetTypeName = r.targetType.name,
            timestampMs = r.timestampMs,
            summary = r.summary,
            payloadJson = obj.toString()
        )
    }

    private fun decodeEntity(e: SavedReportEntity): AnalysisReport? {
        return try {
            val obj = JSONObject(e.payloadJson)
            val keyFacts = mutableListOf<Pair<String, String>>()
            obj.optJSONArray("keyFacts")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    keyFacts.add(o.optString("k") to o.optString("v"))
                }
            }
            val evidence = mutableListOf<EvidenceItem>()
            obj.optJSONArray("evidence")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    evidence.add(
                        EvidenceItem(
                            id = o.optString("id"),
                            category = o.optString("category"),
                            title = o.optString("title"),
                            detail = o.optString("detail"),
                            confidence = runCatching { EvidenceConfidence.valueOf(o.optString("confidence")) }
                                .getOrDefault(EvidenceConfidence.VERIFIED),
                            sourceRef = o.optString("sourceRef")
                        )
                    )
                }
            }
            val clusters = mutableListOf<ArtifactCluster>()
            obj.optJSONArray("clusters")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val ids = mutableListOf<String>()
                    o.optJSONArray("evidenceIds")?.let { idArr ->
                        for (j in 0 until idArr.length()) ids.add(idArr.getString(j))
                    }
                    clusters.add(ArtifactCluster(o.optString("name"), o.optString("summary"), ids))
                }
            }
            val sections = mutableListOf<SectionEntry>()
            obj.optJSONArray("sections")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    sections.add(
                        SectionEntry(o.optString("name"), o.optString("type"), o.optString("addr"), o.optString("off"), o.optLong("size"), o.optString("flags"))
                    )
                }
            }
            val symbols = mutableListOf<SymbolEntry>()
            obj.optJSONArray("symbols")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    symbols.add(
                        SymbolEntry(o.optString("name"), o.optString("addr"), o.optLong("size"), o.optString("type"), o.optString("bind"), o.optString("sec"))
                    )
                }
            }
            val moduleRefs = mutableListOf<ModuleReference>()
            obj.optJSONArray("moduleRefs")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    moduleRefs.add(ModuleReference(o.optString("nodeId"), o.optString("src"), o.optString("target"), o.optString("kind")))
                }
            }
            val wheelEntries = mutableListOf<WheelCheckEntry>()
            obj.optJSONArray("wheelEntries")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val expSize = o.optLong("expSize", -1L).takeIf { it >= 0 }
                    val actSize = o.optLong("actSize", -1L).takeIf { it >= 0 }
                    wheelEntries.add(
                        WheelCheckEntry(
                            path = o.optString("path"),
                            expectedSha256 = o.optString("expSha").ifBlank { null },
                            actualSha256 = o.optString("actSha").ifBlank { null },
                            expectedSize = expSize,
                            actualSize = actSize,
                            status = o.optString("status")
                        )
                    )
                }
            }

            fun readStrings(name: String): List<String> {
                val out = mutableListOf<String>()
                obj.optJSONArray(name)?.let { arr ->
                    for (i in 0 until arr.length()) out.add(arr.optString(i))
                }
                return out
            }

            AnalysisReport(
                id = e.id,
                fileName = e.fileName,
                fileSizeBytes = e.fileSizeBytes,
                sha256 = e.sha256,
                entropy = e.entropy,
                targetType = runCatching { TargetType.valueOf(e.targetTypeName) }.getOrDefault(TargetType.GENERIC_BINARY),
                timestampMs = e.timestampMs,
                summary = e.summary,
                keyFacts = keyFacts,
                evidence = evidence,
                clusters = clusters,
                sections = sections,
                symbols = symbols,
                moduleRefs = moduleRefs,
                wheelEntries = wheelEntries,
                extractedStrings = readStrings("strings"),
                detectedUrls = readStrings("urls"),
                hexPreview = obj.optString("hexPreview"),
                limitations = readStrings("limitations"),
                toolchains = readStrings("toolchains"),
                abiNotes = readStrings("abiNotes"),
                rawJson = obj.optString("rawJson")
            )
        } catch (_: Exception) {
            null
        }
    }
}
