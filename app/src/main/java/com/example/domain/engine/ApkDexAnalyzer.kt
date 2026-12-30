package com.example.domain.engine

import com.example.domain.model.AnalysisReport
import com.example.domain.model.EvidenceConfidence
import com.example.domain.model.EvidenceItem
import com.example.domain.model.ModuleReference
import com.example.domain.model.SectionEntry
import com.example.domain.model.TargetType
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * Pure-Kotlin Android APK / DEX / ZIP inspector.
 * Extracts real package metadata, DEX header metrics, readable class/method/URL strings,
 * native .so ABIs, permissions hints, and Supabase/Firebase/REST endpoints.
 */
object ApkDexAnalyzer {

    fun isDex(bytes: ByteArray): Boolean {
        return bytes.size >= 112 &&
            bytes[0] == 'd'.code.toByte() &&
            bytes[1] == 'e'.code.toByte() &&
            bytes[2] == 'x'.code.toByte() &&
            bytes[3] == '\n'.code.toByte()
    }

    fun isZip(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            bytes[0] == 'P'.code.toByte() &&
            bytes[1] == 'K'.code.toByte() &&
            (bytes[2] == 3.toByte() || bytes[2] == 5.toByte())
    }

    fun analyzeDex(fileName: String, bytes: ByteArray, sha256: String, entropy: Double): AnalysisReport {
        val version = String(bytes, 4, 3, Charsets.US_ASCII)
        val fileSize = BinaryUtils.readU32(bytes, 32, true)
        val stringIdsSize = BinaryUtils.readU32(bytes, 56, true)
        val typeIdsSize = BinaryUtils.readU32(bytes, 64, true)
        val protoIdsSize = BinaryUtils.readU32(bytes, 72, true)
        val fieldIdsSize = BinaryUtils.readU32(bytes, 80, true)
        val methodIdsSize = BinaryUtils.readU32(bytes, 88, true)
        val classDefsSize = BinaryUtils.readU32(bytes, 96, true)

        val strings = BinaryUtils.extractPrintableStrings(bytes, minLength = 5, maxCount = 350)
        val urls = BinaryUtils.extractUrls(strings)
        val classRefs = strings.filter { it.startsWith("L") && it.contains("/") && it.endsWith(";") }
            .distinct()
            .take(80)
            .map {
                val clean = it.removePrefix("L").removeSuffix(";").replace('/', '.')
                ModuleReference(nodeId = clean, sourceFile = fileName, target = clean, kind = "class")
            }

        val evidence = mutableListOf(
            EvidenceItem(
                category = "DEX Header",
                title = "Dalvik Executable v$version",
                detail = "$classDefsSize classes • $methodIdsSize methods • $fieldIdsSize fields • $stringIdsSize strings",
                confidence = EvidenceConfidence.VERIFIED,
                sourceRef = "DEX Header"
            )
        )
        if (urls.isNotEmpty()) {
            evidence.add(
                EvidenceItem(
                    category = "Networking",
                    title = "Discovered ${urls.size} URL(s) in DEX Strings",
                    detail = urls.take(5).joinToString("\n"),
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = "string_ids"
                )
            )
        }

        return AnalysisReport(
            fileName = fileName,
            fileSizeBytes = bytes.size.toLong(),
            sha256 = sha256,
            entropy = entropy,
            targetType = TargetType.DEX,
            summary = "DEX v$version bytecode containing $classDefsSize class definitions and $methodIdsSize method references.",
            keyFacts = listOf(
                "DEX Version" to version,
                "Declared Size" to BinaryUtils.formatBytes(fileSize),
                "Classes" to classDefsSize.toString(),
                "Methods" to methodIdsSize.toString(),
                "Fields" to fieldIdsSize.toString(),
                "Strings / Types" to "$stringIdsSize / $typeIdsSize",
                "Prototypes" to protoIdsSize.toString()
            ),
            evidence = evidence,
            moduleRefs = classRefs,
            extractedStrings = strings,
            detectedUrls = urls,
            hexPreview = BinaryUtils.hexDump(bytes, 0, 512),
            limitations = listOf("Full Smali/Java AST decompilation (JADX) requires desktop JVM memory; DEX headers, class descriptors, URLs, and printable pools are parsed directly on-device.")
        )
    }

    fun analyzeApkOrZip(
        fileName: String,
        bytes: ByteArray,
        sha256: String,
        entropy: Double,
        forceApk: Boolean
    ): AnalysisReport {
        val entries = mutableListOf<SectionEntry>()
        val nativeLibs = mutableListOf<String>()
        val dexSummaries = mutableListOf<String>()
        val permissions = LinkedHashSet<String>()
        val allStrings = LinkedHashSet<String>()
        val moduleRefs = mutableListOf<ModuleReference>()
        val evidence = mutableListOf<EvidenceItem>()
        var hasManifest = false
        var hasCert = false
        var totalDexClasses = 0L
        var totalDexMethods = 0L
        var entryCount = 0

        var streamTruncated = false
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entryCount++
                    val name = entry.name
                    val sizeHint = entry.size
                    if (name == "AndroidManifest.xml") hasManifest = true
                    if (name.startsWith("META-INF/") && (name.endsWith(".RSA") || name.endsWith(".DSA") || name.endsWith(".EC"))) {
                        hasCert = true
                    }
                    if (name.endsWith(".so")) {
                        nativeLibs.add(name)
                        moduleRefs.add(ModuleReference(nodeId = "so:$name", sourceFile = fileName, target = name, kind = "dynamic"))
                    }

                    // Read selective entries safely to avoid OOM on Redmi Note 10S
                    val shouldRead = (name == "AndroidManifest.xml") ||
                        (name.endsWith(".dex") && dexSummaries.size < 4) ||
                        (name.endsWith(".js") || name.endsWith(".json") || name.endsWith(".xml")) && entries.size < 40

                    val entryBytes = if (shouldRead && !entry.isDirectory) {
                        readCapped(zis, 1024 * 1024)
                    } else {
                        ByteArray(0)
                    }

                    val realSize = if (sizeHint >= 0) sizeHint else entryBytes.size.toLong()
                    if (entries.size < 180) {
                        entries.add(
                            SectionEntry(
                                name = name,
                                type = classifyZipEntryType(name),
                                addressHex = "-",
                                offsetHex = "#$entryCount",
                                size = realSize,
                                flags = if (entry.method == 0) "STORED" else "DEFLATED"
                            )
                        )
                    }

                    processZipEntryBytes(
                        name = name,
                        entryBytes = entryBytes,
                        permissions = permissions,
                        allStrings = allStrings,
                        dexSummaries = dexSummaries,
                        moduleRefs = moduleRefs,
                        onDexStats = { cls, mth ->
                            totalDexClasses += cls
                            totalDexMethods += mth
                        }
                    )
                    runCatching { zis.closeEntry() }
                }
            }
        } catch (_: IOException) {
            streamTruncated = true
        }

        val extraLimitations = if (streamTruncated) {
            listOf("Archive stream ended unexpectedly (truncated ZIP/APK); findings reflect entries recovered before EOF.")
        } else {
            emptyList()
        }

        val isApk = forceApk || hasManifest || dexSummaries.isNotEmpty() || fileName.endsWith(".apk", true)
        val stringsList = allStrings.take(350)
        val urls = BinaryUtils.extractUrls(stringsList)

        if (dexSummaries.isNotEmpty()) {
            evidence.add(
                EvidenceItem(
                    category = "DEX Bytecode",
                    title = "${dexSummaries.size} DEX file(s) scanned",
                    detail = dexSummaries.joinToString("\n"),
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = "classes*.dex"
                )
            )
        }
        if (nativeLibs.isNotEmpty()) {
            val abis = nativeLibs.mapNotNull { it.split("/").getOrNull(1) }.distinct()
            evidence.add(
                EvidenceItem(
                    category = "Native Libraries",
                    title = "${nativeLibs.size} .so binary(ies) • ABIs: ${abis.joinToString(", ")}",
                    detail = nativeLibs.take(10).joinToString("\n"),
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = "lib/*/*.so"
                )
            )
        }
        if (permissions.isNotEmpty()) {
            evidence.add(
                EvidenceItem(
                    category = "Permissions",
                    title = "${permissions.size} Permission string(s) in Manifest",
                    detail = permissions.take(12).joinToString("\n"),
                    confidence = EvidenceConfidence.DERIVED,
                    sourceRef = "AndroidManifest.xml"
                )
            )
        }
        if (urls.isNotEmpty()) {
            evidence.add(
                EvidenceItem(
                    category = "Networking",
                    title = "${urls.size} URL(s) recovered from archive",
                    detail = urls.take(6).joinToString("\n"),
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = "DEX / Manifest / Assets"
                )
            )
        }
        if (isApk) {
            evidence.add(
                EvidenceItem(
                    category = "Signing",
                    title = if (hasCert) "JAR/APK v1 Certificate Found" else "No META-INF v1 Certificate",
                    detail = if (hasCert) "Contains META-INF signing certificate block." else "App may use APK Signature Scheme v2/v3 only (common on modern Android).",
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = "META-INF/"
                )
            )
        }

        val toolchains = mutableListOf<String>()
        val joined = stringsList.joinToString("\n")
        if (joined.contains("androidx.compose", true)) toolchains.add("Jetpack Compose")
        if (joined.contains("io.flutter", true) || nativeLibs.any { it.contains("libflutter.so") }) toolchains.add("Flutter")
        if (nativeLibs.any { it.contains("libreactnative") || it.contains("libhermes") }) toolchains.add("React Native / Hermes")
        if (nativeLibs.any { it.contains("libunity.so") }) toolchains.add("Unity Engine")
        if (joined.contains("com.google.firebase", true)) toolchains.add("Firebase SDK")
        if (joined.contains("supabase", true)) toolchains.add("Supabase SDK")

        val keyFacts = buildList {
            add("Entries" to entryCount.toString())
            if (isApk) {
                add("DEX Classes" to totalDexClasses.toString())
                add("DEX Methods" to totalDexMethods.toString())
                add("Native Libs" to nativeLibs.size.toString())
                add("Permissions" to permissions.size.toString())
            }
            add("URLs Found" to urls.size.toString())
            add("Entropy" to String.format("%.2f / 8.00", entropy))
        }

        val limitations = extraLimitations + listOf(
            "Binary AXML decoding extracts printable permission/attribute strings without full resource ID resolution.",
            "Large APK DEX pools are capped per-entry (1 MB read cap) to stay fast and memory-safe on mobile devices."
        )

        return AnalysisReport(
            fileName = fileName,
            fileSizeBytes = bytes.size.toLong(),
            sha256 = sha256,
            entropy = entropy,
            targetType = if (isApk) TargetType.APK else TargetType.ZIP_ARCHIVE,
            summary = if (isApk) {
                "Android APK with $entryCount entries, $totalDexClasses DEX classes, ${nativeLibs.size} native libs${if (toolchains.isNotEmpty()) " (${toolchains.joinToString(", ")})" else ""}."
            } else {
                "ZIP archive containing $entryCount entries and ${urls.size} discovered URL(s)."
            },
            keyFacts = keyFacts,
            evidence = evidence,
            sections = entries,
            moduleRefs = moduleRefs.distinctBy { it.nodeId }.take(150),
            extractedStrings = stringsList,
            detectedUrls = urls,
            hexPreview = BinaryUtils.hexDump(bytes, 0, 512),
            limitations = limitations,
            toolchains = toolchains,
            abiNotes = nativeLibs.mapNotNull { it.split("/").getOrNull(1) }.distinct()
        )
    }

    /**
     * Reads APK/ZIP files directly from disk via Central Directory (ZipFile) — O(1) memory,
     * works reliably on 100+ MB APKs without truncation or unexpected EOF.
     */
    fun analyzeApkOrZipFile(
        fileName: String,
        file: File,
        sha256: String,
        entropy: Double,
        forceApk: Boolean
    ): AnalysisReport {
        val entries = mutableListOf<SectionEntry>()
        val nativeLibs = mutableListOf<String>()
        val dexSummaries = mutableListOf<String>()
        val permissions = LinkedHashSet<String>()
        val allStrings = LinkedHashSet<String>()
        val moduleRefs = mutableListOf<ModuleReference>()
        val evidence = mutableListOf<EvidenceItem>()
        var hasManifest = false
        var hasCert = false
        var totalDexClasses = 0L
        var totalDexMethods = 0L
        var entryCount = 0
        var readWarning: String? = null

        val headerBytes = BinaryUtils.readHeaderBytes(file, 512)

        try {
            ZipFile(file).use { zip ->
                val enum = zip.entries()
                while (enum.hasMoreElements()) {
                    val entry = enum.nextElement()
                    entryCount++
                    val name = entry.name
                    if (name == "AndroidManifest.xml") hasManifest = true
                    if (name.startsWith("META-INF/") && (name.endsWith(".RSA") || name.endsWith(".DSA") || name.endsWith(".EC"))) {
                        hasCert = true
                    }
                    if (name.endsWith(".so")) {
                        nativeLibs.add(name)
                        moduleRefs.add(ModuleReference(nodeId = "so:$name", sourceFile = fileName, target = name, kind = "dynamic"))
                    }

                    val shouldRead = !entry.isDirectory && (
                        name == "AndroidManifest.xml" ||
                            (name.endsWith(".dex") && dexSummaries.size < 6) ||
                            ((name.endsWith(".js") || name.endsWith(".json") || name.endsWith(".xml")) && entries.size < 40)
                        )

                    val entryBytes = if (shouldRead) {
                        runCatching {
                            zip.getInputStream(entry).use { stream -> readCapped(stream, 1024 * 1024) }
                        }.getOrDefault(ByteArray(0))
                    } else {
                        ByteArray(0)
                    }

                    val realSize = if (entry.size >= 0) entry.size else entryBytes.size.toLong()
                    if (entries.size < 180) {
                        entries.add(
                            SectionEntry(
                                name = name,
                                type = classifyZipEntryType(name),
                                addressHex = "-",
                                offsetHex = "#$entryCount",
                                size = realSize,
                                flags = if (entry.method == 0) "STORED" else "DEFLATED"
                            )
                        )
                    }

                    processZipEntryBytes(
                        name = name,
                        entryBytes = entryBytes,
                        permissions = permissions,
                        allStrings = allStrings,
                        dexSummaries = dexSummaries,
                        moduleRefs = moduleRefs,
                        onDexStats = { cls, mth ->
                            totalDexClasses += cls
                            totalDexMethods += mth
                        }
                    )
                }
            }
        } catch (e: IOException) {
            readWarning = "ZipFile read stopped early: ${e.message ?: "I/O error"}."
        }

        val isApk = forceApk || hasManifest || dexSummaries.isNotEmpty() || fileName.endsWith(".apk", true)
        val stringsList = allStrings.take(350)
        val urls = BinaryUtils.extractUrls(stringsList)

        if (dexSummaries.isNotEmpty()) {
            evidence.add(
                EvidenceItem(
                    category = "DEX Bytecode",
                    title = "${dexSummaries.size} DEX file(s) scanned",
                    detail = dexSummaries.joinToString("\n"),
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = "classes*.dex"
                )
            )
        }
        if (nativeLibs.isNotEmpty()) {
            val abis = nativeLibs.mapNotNull { it.split("/").getOrNull(1) }.distinct()
            evidence.add(
                EvidenceItem(
                    category = "Native Libraries",
                    title = "${nativeLibs.size} .so binary(ies) • ABIs: ${abis.joinToString(", ")}",
                    detail = nativeLibs.take(10).joinToString("\n"),
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = "lib/*/*.so"
                )
            )
        }
        if (permissions.isNotEmpty()) {
            evidence.add(
                EvidenceItem(
                    category = "Permissions",
                    title = "${permissions.size} Permission string(s) in Manifest",
                    detail = permissions.take(12).joinToString("\n"),
                    confidence = EvidenceConfidence.DERIVED,
                    sourceRef = "AndroidManifest.xml"
                )
            )
        }
        if (urls.isNotEmpty()) {
            evidence.add(
                EvidenceItem(
                    category = "Networking",
                    title = "${urls.size} URL(s) recovered from archive",
                    detail = urls.take(6).joinToString("\n"),
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = "DEX / Manifest / Assets"
                )
            )
        }
        if (isApk) {
            evidence.add(
                EvidenceItem(
                    category = "Signing",
                    title = if (hasCert) "JAR/APK v1 Certificate Found" else "No META-INF v1 Certificate",
                    detail = if (hasCert) "Contains META-INF signing certificate block." else "App may use APK Signature Scheme v2/v3 only (common on modern Android).",
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = "META-INF/"
                )
            )
        }

        val toolchains = mutableListOf<String>()
        val joined = stringsList.joinToString("\n")
        if (joined.contains("androidx.compose", true)) toolchains.add("Jetpack Compose")
        if (joined.contains("io.flutter", true) || nativeLibs.any { it.contains("libflutter.so") }) toolchains.add("Flutter")
        if (nativeLibs.any { it.contains("libreactnative") || it.contains("libhermes") }) toolchains.add("React Native / Hermes")
        if (nativeLibs.any { it.contains("libunity.so") }) toolchains.add("Unity Engine")
        if (joined.contains("com.google.firebase", true)) toolchains.add("Firebase SDK")
        if (joined.contains("supabase", true)) toolchains.add("Supabase SDK")

        val keyFacts = buildList {
            add("Entries" to entryCount.toString())
            if (isApk) {
                add("DEX Classes" to totalDexClasses.toString())
                add("DEX Methods" to totalDexMethods.toString())
                add("Native Libs" to nativeLibs.size.toString())
                add("Permissions" to permissions.size.toString())
            }
            add("URLs Found" to urls.size.toString())
            add("Entropy" to String.format("%.2f / 8.00", entropy))
        }

        val limitations = buildList {
            if (readWarning != null) add(readWarning)
            add("Binary AXML decoding extracts printable permission/attribute strings without full resource ID resolution.")
            add("Large APK DEX pools are capped per-entry (1 MB read cap) to stay fast and memory-safe on mobile devices.")
        }

        return AnalysisReport(
            fileName = fileName,
            fileSizeBytes = file.length(),
            sha256 = sha256,
            entropy = entropy,
            targetType = if (isApk) TargetType.APK else TargetType.ZIP_ARCHIVE,
            summary = if (isApk) {
                "Android APK with $entryCount entries, $totalDexClasses DEX classes, ${nativeLibs.size} native libs${if (toolchains.isNotEmpty()) " (${toolchains.joinToString(", ")})" else ""}."
            } else {
                "ZIP archive containing $entryCount entries and ${urls.size} discovered URL(s)."
            },
            keyFacts = keyFacts,
            evidence = evidence,
            sections = entries,
            moduleRefs = moduleRefs.distinctBy { it.nodeId }.take(150),
            extractedStrings = stringsList,
            detectedUrls = urls,
            hexPreview = BinaryUtils.hexDump(headerBytes, 0, 512),
            limitations = limitations,
            toolchains = toolchains,
            abiNotes = nativeLibs.mapNotNull { it.split("/").getOrNull(1) }.distinct()
        )
    }

    private fun classifyZipEntryType(name: String): String = when {
        name.endsWith(".dex") -> "DEX"
        name.endsWith(".so") -> "NATIVE"
        name.endsWith(".xml") -> "XML"
        name.endsWith(".arsc") -> "RES"
        name.endsWith(".js") -> "JS"
        else -> "ENTRY"
    }

    private fun processZipEntryBytes(
        name: String,
        entryBytes: ByteArray,
        permissions: LinkedHashSet<String>,
        allStrings: LinkedHashSet<String>,
        dexSummaries: MutableList<String>,
        moduleRefs: MutableList<ModuleReference>,
        onDexStats: (classes: Long, methods: Long) -> Unit
    ) {
        if (entryBytes.isEmpty()) return
        if (name == "AndroidManifest.xml") {
            val mStrings = BinaryUtils.extractPrintableStrings(entryBytes, minLength = 6, maxCount = 200)
            mStrings.filter { it.contains("android.permission.") }.forEach {
                val perm = it.substringAfter("android.permission.").takeWhile { ch -> ch.isLetterOrDigit() || ch == '_' }
                if (perm.isNotBlank()) permissions.add("android.permission.$perm")
            }
            allStrings.addAll(mStrings.take(60))
        } else if (name.endsWith(".dex") && entryBytes.size >= 112 && isDex(entryBytes)) {
            val cls = BinaryUtils.readU32(entryBytes, 96, true)
            val mth = BinaryUtils.readU32(entryBytes, 88, true)
            val ver = String(entryBytes, 4, 3, Charsets.US_ASCII)
            onDexStats(cls, mth)
            dexSummaries.add("$name (v$ver, $cls classes, $mth methods)")
            val dStrings = BinaryUtils.extractPrintableStrings(entryBytes, minLength = 6, maxCount = 120)
            allStrings.addAll(dStrings)
            dStrings.filter { it.startsWith("L") && it.contains("/") && it.endsWith(";") }
                .take(25)
                .forEach {
                    val clean = it.removePrefix("L").removeSuffix(";").replace('/', '.')
                    moduleRefs.add(ModuleReference(nodeId = clean, sourceFile = name, target = clean, kind = "class"))
                }
        } else {
            allStrings.addAll(BinaryUtils.extractPrintableStrings(entryBytes, minLength = 6, maxCount = 40))
        }
    }

    private fun readCapped(input: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val read = try {
                input.read(buf, 0, minOf(buf.size, maxBytes - total))
            } catch (_: IOException) {
                break
            }
            if (read <= 0) break
            out.write(buf, 0, read)
            total += read
        }
        return out.toByteArray()
    }
}
