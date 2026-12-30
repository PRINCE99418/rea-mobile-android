package com.example.domain.engine

import com.example.domain.model.AnalysisReport
import com.example.domain.model.EvidenceConfidence
import com.example.domain.model.EvidenceItem
import com.example.domain.model.ModuleReference
import com.example.domain.model.SectionEntry
import com.example.domain.model.TargetType
import org.json.JSONObject

/**
 * Pure-Kotlin Electron ASAR archive & JavaScript/TypeScript static analyzer.
 * Supports REA features: module imports/exports, IPC channels, node ID reference filtering,
 * and Supabase/PostgREST endpoint hints.
 */
object JsAsarAnalyzer {

    private val IMPORT_REGEX = Regex("""(?:import\s+.*?\s+from\s+['"]([^'"]+)['"]|import\s*\(\s*['"]([^'"]+)['"]\s*\))""")
    private val REQUIRE_REGEX = Regex("""require\s*\(\s*['"]([^'"]+)['"]\s*\)""")
    private val EXPORT_REGEX = Regex("""export\s+(?:default\s+)?(?:async\s+)?(?:function|class|const|let|var)\s+([A-Za-z0-9_$]+)""")
    private val IPC_REGEX = Regex("""ipc(?:Renderer|Main)\.(?:invoke|on|handle|send)\s*\(\s*['"]([^'"]+)['"]""")
    private val SUPABASE_REGEX = Regex("""\.from\s*\(\s*['"]([A-Za-z0-9_.\-]+)['"]\s*\)|\.rpc\s*\(\s*['"]([A-Za-z0-9_.\-]+)['"]\s*\)""")

    fun isAsar(fileName: String, bytes: ByteArray): Boolean {
        if (bytes.size < 20) return false
        val headerSize = BinaryUtils.readU32(bytes, 4, true)
        val jsonLen = BinaryUtils.readU32(bytes, 12, true)
        return fileName.endsWith(".asar", true) ||
            (BinaryUtils.readU32(bytes, 0, true) == 4L && jsonLen in 2..(bytes.size.toLong()) && headerSize >= jsonLen)
    }

    fun analyzeAsar(fileName: String, bytes: ByteArray, sha256: String, entropy: Double): AnalysisReport {
        val evidence = mutableListOf<EvidenceItem>()
        val sections = mutableListOf<SectionEntry>()
        val moduleRefs = mutableListOf<ModuleReference>()
        val jsonLen = BinaryUtils.readU32(bytes, 12, true).toInt()
        val headerStart = 16
        val limitations = mutableListOf<String>()
        var fileCount = 0

        if (headerStart + jsonLen <= bytes.size && jsonLen > 2) {
            try {
                val jsonText = String(bytes, headerStart, jsonLen, Charsets.UTF_8)
                val root = JSONObject(jsonText)
                fun walk(obj: JSONObject, prefix: String) {
                    val files = obj.optJSONObject("files") ?: return
                    val keys = files.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        val node = files.optJSONObject(key) ?: continue
                        val path = if (prefix.isEmpty()) key else "$prefix/$key"
                        if (node.has("files")) {
                            walk(node, path)
                        } else {
                            fileCount++
                            val size = node.optLong("size", 0L)
                            val offset = node.optString("offset", "0")
                            if (sections.size < 200) {
                                sections.add(
                                    SectionEntry(
                                        name = path,
                                        type = path.substringAfterLast('.', "FILE").uppercase(),
                                        addressHex = "asar",
                                        offsetHex = offset,
                                        size = size,
                                        flags = if (node.optBoolean("unpacked", false)) "UNPACKED" else "PACKED"
                                    )
                                )
                            }
                            if (path.endsWith(".js") || path.endsWith(".mjs") || path.endsWith(".json")) {
                                moduleRefs.add(ModuleReference(nodeId = path, sourceFile = fileName, target = path, kind = "module"))
                            }
                        }
                    }
                }
                walk(root, "")
                evidence.add(
                    EvidenceItem(
                        category = "Electron ASAR",
                        title = "Parsed ASAR Header Tree ($fileCount files)",
                        detail = "Header JSON size: $jsonLen bytes. Top files: ${sections.take(6).joinToString(", ") { it.name }}",
                        confidence = EvidenceConfidence.VERIFIED,
                        sourceRef = "ASAR Header"
                    )
                )
            } catch (e: Exception) {
                limitations.add("ASAR JSON header could not be parsed cleanly: ${e.message}")
            }
        } else {
            limitations.add("ASAR header length exceeds buffer bounds.")
        }

        val strings = BinaryUtils.extractPrintableStrings(bytes, minLength = 6, maxCount = 350)
        val urls = BinaryUtils.extractUrls(strings)
        val ipcHits = IPC_REGEX.findAll(strings.joinToString("\n")).map { it.groupValues[1] }.distinct().toList()
        if (ipcHits.isNotEmpty()) {
            evidence.add(
                EvidenceItem(
                    category = "Electron IPC",
                    title = "${ipcHits.size} IPC Channel(s) Detected",
                    detail = ipcHits.take(10).joinToString(", "),
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = "ipcRenderer/ipcMain"
                )
            )
            ipcHits.forEach {
                moduleRefs.add(ModuleReference(nodeId = "ipc:$it", sourceFile = fileName, target = it, kind = "ipc"))
            }
        }

        return AnalysisReport(
            fileName = fileName,
            fileSizeBytes = bytes.size.toLong(),
            sha256 = sha256,
            entropy = entropy,
            targetType = TargetType.ASAR,
            summary = "Electron ASAR archive with $fileCount indexed file(s), ${ipcHits.size} IPC channel(s), and ${urls.size} URL(s).",
            keyFacts = listOf(
                "Archive Type" to "Electron ASAR",
                "Indexed Files" to fileCount.toString(),
                "Header Size" to "$jsonLen B",
                "IPC Channels" to ipcHits.size.toString(),
                "URLs Found" to urls.size.toString(),
                "Entropy" to String.format("%.2f / 8.00", entropy)
            ),
            evidence = evidence,
            sections = sections,
            moduleRefs = moduleRefs,
            extractedStrings = strings,
            detectedUrls = urls,
            hexPreview = BinaryUtils.hexDump(bytes, 0, 512),
            limitations = limitations,
            toolchains = listOf("Electron / Chromium / Node.js")
        )
    }

    fun analyzeJavaScript(fileName: String, bytes: ByteArray, sha256: String, entropy: Double): AnalysisReport {
        val text = String(bytes, 0, minOf(bytes.size, 1024 * 1024), Charsets.UTF_8)
        val evidence = mutableListOf<EvidenceItem>()
        val moduleRefs = mutableListOf<ModuleReference>()

        val imports = IMPORT_REGEX.findAll(text)
            .mapNotNull { it.groupValues[1].ifBlank { it.groupValues[2].ifBlank { null } } }
            .distinct().toList()
        val requires = REQUIRE_REGEX.findAll(text).map { it.groupValues[1] }.distinct().toList()
        val exports = EXPORT_REGEX.findAll(text).map { it.groupValues[1] }.distinct().toList()
        val ipc = IPC_REGEX.findAll(text).map { it.groupValues[1] }.distinct().toList()
        val supabaseRefs = SUPABASE_REGEX.findAll(text)
            .mapNotNull { it.groupValues[1].ifBlank { it.groupValues[2].ifBlank { null } } }
            .distinct().toList()

        imports.forEach { moduleRefs.add(ModuleReference(nodeId = "import:$it", sourceFile = fileName, target = it, kind = "import")) }
        requires.forEach { moduleRefs.add(ModuleReference(nodeId = "require:$it", sourceFile = fileName, target = it, kind = "require")) }
        exports.forEach { moduleRefs.add(ModuleReference(nodeId = "export:$it", sourceFile = fileName, target = it, kind = "export")) }
        ipc.forEach { moduleRefs.add(ModuleReference(nodeId = "ipc:$it", sourceFile = fileName, target = it, kind = "ipc")) }
        supabaseRefs.forEach { moduleRefs.add(ModuleReference(nodeId = "supabase:$it", sourceFile = fileName, target = it, kind = "supabase")) }

        if (imports.isNotEmpty() || requires.isNotEmpty()) {
            evidence.add(
                EvidenceItem(
                    category = "Module Graph",
                    title = "${imports.size} ESM import(s), ${requires.size} CJS require(s)",
                    detail = (imports + requires).take(12).joinToString("\n"),
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = fileName
                )
            )
        }
        if (exports.isNotEmpty()) {
            evidence.add(
                EvidenceItem(
                    category = "Exports",
                    title = "${exports.size} Exported Symbol(s)",
                    detail = exports.take(15).joinToString(", "),
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = fileName
                )
            )
        }
        if (ipc.isNotEmpty()) {
            evidence.add(
                EvidenceItem(
                    category = "Electron IPC",
                    title = "${ipc.size} IPC Channel(s)",
                    detail = ipc.joinToString(", "),
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = "IPC"
                )
            )
        }
        if (supabaseRefs.isNotEmpty()) {
            evidence.add(
                EvidenceItem(
                    category = "Supabase SDK",
                    title = "${supabaseRefs.size} Table / RPC Reference(s)",
                    detail = supabaseRefs.joinToString(", "),
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = "supabase.from/rpc"
                )
            )
        }

        val strings = BinaryUtils.extractPrintableStrings(bytes, minLength = 6, maxCount = 300)
        val urls = BinaryUtils.extractUrls(listOf(text) + strings)
        if (urls.isNotEmpty()) {
            evidence.add(
                EvidenceItem(
                    category = "Networking",
                    title = "${urls.size} URL(s) Discovered",
                    detail = urls.take(6).joinToString("\n"),
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = fileName
                )
            )
        }

        val lineCount = text.count { it == '\n' } + 1
        val avgLineLen = if (lineCount > 0) text.length / lineCount else 0
        val isMinified = avgLineLen > 140
        val limitations = buildList {
            if (isMinified) add("Bundle appears minified (avg line length $avgLineLen chars); regex AST heuristics may miss obfuscated dynamic calls.")
            if (bytes.size > 1024 * 1024) add("Only the first 1 MB of JavaScript source was scanned statically.")
        }

        return AnalysisReport(
            fileName = fileName,
            fileSizeBytes = bytes.size.toLong(),
            sha256 = sha256,
            entropy = entropy,
            targetType = TargetType.JS_BUNDLE,
            summary = "JavaScript bundle (${if (isMinified) "minified" else "readable"}) with ${imports.size + requires.size} dependencies, ${exports.size} exports, and ${supabaseRefs.size} Supabase ref(s).",
            keyFacts = listOf(
                "Lines" to lineCount.toString(),
                "Minified" to if (isMinified) "Yes (avg $avgLineLen ch)" else "No",
                "Imports / Requires" to "${imports.size} / ${requires.size}",
                "Exports" to exports.size.toString(),
                "IPC / Supabase" to "${ipc.size} / ${supabaseRefs.size}",
                "URLs Found" to urls.size.toString()
            ),
            evidence = evidence,
            moduleRefs = moduleRefs,
            extractedStrings = strings,
            detectedUrls = urls,
            hexPreview = text.take(1600),
            limitations = limitations,
            toolchains = buildList {
                add("JavaScript / Node.js")
                if (ipc.isNotEmpty()) add("Electron")
                if (supabaseRefs.isNotEmpty()) add("Supabase SDK")
            }
        )
    }
}
