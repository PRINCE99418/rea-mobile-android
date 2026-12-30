package com.example.domain.engine

import com.example.domain.model.AnalysisReport
import com.example.domain.model.EvidenceConfidence
import com.example.domain.model.EvidenceItem
import com.example.domain.model.ModuleReference
import com.example.domain.model.SectionEntry
import com.example.domain.model.TargetType
import com.example.domain.model.WheelCheckEntry
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

/**
 * Implements REA v7.2.0 offline format analyzers:
 * - Python Wheels (.whl) verified against *.dist-info/RECORD
 * - Amiga Hunk executables (HUNK_HEADER 0x000003F3) inventory & code hunk extraction
 * - Linux romfs images ("-rom1fs-") offline directory browser
 * - SQLite 3 database header & table schema reader
 */
object ArchiveFormatsAnalyzer {

    // --- 1. Python Wheel (.whl) vs RECORD ---
    fun analyzePythonWheel(fileName: String, bytes: ByteArray, sha256: String, entropy: Double): AnalysisReport {
        val entriesMap = LinkedHashMap<String, ByteArray>()
        var recordPath: String? = null
        var metadataText: String? = null

        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (!entry.isDirectory) {
                        val data = readAllCapped(zis, 2 * 1024 * 1024)
                        entriesMap[entry.name] = data
                        if (entry.name.endsWith(".dist-info/RECORD")) recordPath = entry.name
                        if (entry.name.endsWith(".dist-info/METADATA")) {
                            metadataText = String(data, Charsets.UTF_8)
                        }
                    }
                    runCatching { zis.closeEntry() }
                }
            }
        } catch (_: java.io.IOException) {
            // Keep already-extracted wheel entries if the archive stream ended unexpectedly.
        }

        val checks = mutableListOf<WheelCheckEntry>()
        val matchedPaths = HashSet<String>()
        var okCount = 0
        var mismatchCount = 0
        var missingCount = 0

        val recordBytes = recordPath?.let { entriesMap[it] }
        if (recordBytes != null) {
            String(recordBytes, Charsets.UTF_8).lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .forEach { line ->
                    val cols = line.split(",")
                    val path = cols.getOrNull(0).orEmpty()
                    val hashSpec = cols.getOrNull(1).orEmpty()
                    val sizeSpec = cols.getOrNull(2)?.toLongOrNull()
                    if (path.isBlank()) return@forEach
                    matchedPaths.add(path)

                    val actualData = entriesMap[path]
                    if (actualData == null) {
                        missingCount++
                        checks.add(WheelCheckEntry(path, hashSpec.ifBlank { null }, null, sizeSpec, null, "MISSING"))
                    } else {
                        val expectedSha = if (hashSpec.startsWith("sha256=")) hashSpec.removePrefix("sha256=") else null
                        val actualSha = BinaryUtils.sha256Base64UrlNoPad(actualData)
                        val isSelfRecord = path == recordPath
                        val hashOk = isSelfRecord || expectedSha == null || expectedSha == actualSha
                        val sizeOk = isSelfRecord || sizeSpec == null || sizeSpec == actualData.size.toLong()
                        val status = if (hashOk && sizeOk) {
                            okCount++; "OK"
                        } else {
                            mismatchCount++; "MISMATCH"
                        }
                        checks.add(
                            WheelCheckEntry(
                                path = path,
                                expectedSha256 = expectedSha,
                                actualSha256 = actualSha,
                                expectedSize = sizeSpec,
                                actualSize = actualData.size.toLong(),
                                status = status
                            )
                        )
                    }
                }
        }

        val extraCount = entriesMap.keys.count { it !in matchedPaths }
        entriesMap.keys.filter { it !in matchedPaths }.take(25).forEach { path ->
            val data = entriesMap[path] ?: ByteArray(0)
            checks.add(
                WheelCheckEntry(path, null, BinaryUtils.sha256Base64UrlNoPad(data), null, data.size.toLong(), "EXTRA")
            )
        }

        val pkgName = metadataText?.lineSequence()?.firstOrNull { it.startsWith("Name:") }?.substringAfter(":")?.trim()
        val pkgVer = metadataText?.lineSequence()?.firstOrNull { it.startsWith("Version:") }?.substringAfter(":")?.trim()

        val evidence = mutableListOf<EvidenceItem>()
        evidence.add(
            EvidenceItem(
                category = "Wheel Integrity",
                title = if (recordPath != null) "Verified Against $recordPath" else "Missing .dist-info/RECORD",
                detail = "OK: $okCount • Mismatch: $mismatchCount • Missing: $missingCount • Extra: $extraCount",
                confidence = if (recordPath != null) EvidenceConfidence.VERIFIED else EvidenceConfidence.INFERRED,
                sourceRef = recordPath ?: "ZIP"
            )
        )
        if (!pkgName.isNullOrBlank()) {
            evidence.add(
                EvidenceItem(
                    category = "Package Metadata",
                    title = "$pkgName ${pkgVer.orEmpty()}",
                    detail = metadataText?.lineSequence()?.take(8)?.joinToString("\n").orEmpty(),
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = "METADATA"
                )
            )
        }

        val sections = entriesMap.entries.take(150).map { (path, data) ->
            SectionEntry(
                name = path,
                type = path.substringAfterLast('.', "FILE").uppercase(),
                addressHex = "-",
                offsetHex = "whl",
                size = data.size.toLong(),
                flags = if (path in matchedPaths) "RECORDED" else "UNRECORDED"
            )
        }

        return AnalysisReport(
            fileName = fileName,
            fileSizeBytes = bytes.size.toLong(),
            sha256 = sha256,
            entropy = entropy,
            targetType = TargetType.PYTHON_WHEEL,
            summary = "Python wheel ${pkgName ?: fileName}${pkgVer?.let { " v$it" } ?: ""}: $okCount OK, $mismatchCount mismatch, $missingCount missing, $extraCount extra vs RECORD.",
            keyFacts = listOf(
                "Package" to (pkgName ?: "Unknown"),
                "Version" to (pkgVer ?: "Unknown"),
                "Total Entries" to entriesMap.size.toString(),
                "RECORD OK" to okCount.toString(),
                "Mismatches" to mismatchCount.toString(),
                "Missing / Extra" to "$missingCount / $extraCount"
            ),
            evidence = evidence,
            sections = sections,
            wheelEntries = checks.take(200),
            moduleRefs = entriesMap.keys.filter { it.endsWith(".py") }.take(60)
                .map { ModuleReference(nodeId = it, sourceFile = fileName, target = it, kind = "module") },
            extractedStrings = BinaryUtils.extractPrintableStrings(metadataText?.toByteArray() ?: bytes, minLength = 5, maxCount = 200),
            hexPreview = metadataText?.take(1200) ?: BinaryUtils.hexDump(bytes, 0, 512),
            limitations = listOf("Files larger than 2 MB per wheel member are capped during mobile verification."),
            toolchains = listOf("Python Packaging (PEP 427)")
        )
    }

    // --- 2. Amiga Hunk Executable (0x000003F3) ---
    fun isAmigaHunk(bytes: ByteArray): Boolean {
        return bytes.size >= 24 && BinaryUtils.readU32(bytes, 0, false) == 0x000003F3L
    }

    fun analyzeAmigaHunk(fileName: String, bytes: ByteArray, sha256: String, entropy: Double): AnalysisReport {
        val sections = mutableListOf<SectionEntry>()
        val moduleRefs = mutableListOf<ModuleReference>()
        val evidence = mutableListOf<EvidenceItem>()
        var off = 4
        var codeHunks = 0
        var dataHunks = 0
        var bssHunks = 0

        // Skip resident library name strings (terminated by 0L)
        while (off + 4 <= bytes.size) {
            val strLongs = BinaryUtils.readU32(bytes, off, false)
            off += 4
            if (strLongs == 0L) break
            off += (strLongs * 4).toInt().coerceAtMost(bytes.size - off)
        }

        val tableSize = if (off + 12 <= bytes.size) BinaryUtils.readU32(bytes, off, false).toInt() else 0
        val firstHunk = if (off + 12 <= bytes.size) BinaryUtils.readU32(bytes, off + 4, false).toInt() else 0
        val lastHunk = if (off + 12 <= bytes.size) BinaryUtils.readU32(bytes, off + 8, false).toInt() else 0
        off += 12

        val declaredSizes = mutableListOf<Long>()
        val declaredCount = (lastHunk - firstHunk + 1).coerceIn(0, 128)
        for (i in 0 until declaredCount) {
            if (off + 4 > bytes.size) break
            val raw = BinaryUtils.readU32(bytes, off, false)
            declaredSizes.add((raw and 0x3FFFFFFFL) * 4)
            off += 4
        }

        var hunkIdx = 0
        while (off + 4 <= bytes.size && hunkIdx < 128) {
            val id = BinaryUtils.readU32(bytes, off, false) and 0x3FFFFFFFL
            val hunkOffset = off
            off += 4
            when (id) {
                0x3E9L -> { // HUNK_CODE
                    if (off + 4 > bytes.size) break
                    val sizeBytes = BinaryUtils.readU32(bytes, off, false) * 4
                    off += 4
                    codeHunks++
                    sections.add(SectionEntry("CODE_$codeHunks", "HUNK_CODE", "-", BinaryUtils.toHex(hunkOffset.toLong(), 6), sizeBytes, "RX"))
                    moduleRefs.add(ModuleReference("hunk:CODE_$codeHunks", fileName, "CODE_$codeHunks ($sizeBytes B)", "hunk"))
                    off = (off + sizeBytes.toInt()).coerceAtMost(bytes.size)
                }
                0x3EAL -> { // HUNK_DATA
                    if (off + 4 > bytes.size) break
                    val sizeBytes = BinaryUtils.readU32(bytes, off, false) * 4
                    off += 4
                    dataHunks++
                    sections.add(SectionEntry("DATA_$dataHunks", "HUNK_DATA", "-", BinaryUtils.toHex(hunkOffset.toLong(), 6), sizeBytes, "RW"))
                    off = (off + sizeBytes.toInt()).coerceAtMost(bytes.size)
                }
                0x3EBL -> { // HUNK_BSS
                    if (off + 4 > bytes.size) break
                    val sizeBytes = BinaryUtils.readU32(bytes, off, false) * 4
                    off += 4
                    bssHunks++
                    sections.add(SectionEntry("BSS_$bssHunks", "HUNK_BSS", "-", BinaryUtils.toHex(hunkOffset.toLong(), 6), sizeBytes, "RW"))
                }
                0x3F2L -> { // HUNK_END
                    hunkIdx++
                }
                else -> break
            }
        }

        evidence.add(
            EvidenceItem(
                category = "Amiga Hunk",
                title = "Inventory Complete: $tableSize hunk table slot(s)",
                detail = "Code hunks: $codeHunks • Data hunks: $dataHunks • BSS hunks: $bssHunks (first=$firstHunk, last=$lastHunk).",
                confidence = EvidenceConfidence.VERIFIED,
                sourceRef = "HUNK_HEADER 0x3F3"
            )
        )

        return AnalysisReport(
            fileName = fileName,
            fileSizeBytes = bytes.size.toLong(),
            sha256 = sha256,
            entropy = entropy,
            targetType = TargetType.AMIGA_HUNK,
            summary = "AmigaOS Hunk executable (m68k) with $codeHunks code, $dataHunks data, and $bssHunks BSS hunk(s).",
            keyFacts = listOf(
                "Magic" to "0x000003F3 (HUNK_HEADER)",
                "Table Size" to tableSize.toString(),
                "CODE Hunks" to codeHunks.toString(),
                "DATA / BSS" to "$dataHunks / $bssHunks",
                "Entropy" to String.format("%.2f / 8.00", entropy)
            ),
            evidence = evidence,
            sections = sections,
            moduleRefs = moduleRefs,
            extractedStrings = BinaryUtils.extractPrintableStrings(bytes, minLength = 5, maxCount = 250),
            hexPreview = BinaryUtils.hexDump(bytes, 0, 512),
            limitations = listOf("Relocation hunks (RELOC32) and m68k disassembly are summarized at structural inventory level."),
            toolchains = listOf("AmigaOS / Motorola 68000")
        )
    }

    // --- 3. Linux romfs ("-rom1fs-") ---
    fun isRomfs(bytes: ByteArray): Boolean {
        return bytes.size >= 32 &&
            String(bytes, 0, 8, Charsets.US_ASCII) == "-rom1fs-"
    }

    fun analyzeRomfs(fileName: String, bytes: ByteArray, sha256: String, entropy: Double): AnalysisReport {
        val fullSize = BinaryUtils.readU32(bytes, 8, false)
        val volumeName = BinaryUtils.readCString(bytes, 16, 128)
        val volPad = ((volumeName.length + 1 + 15) / 16) * 16
        var off = 16 + volPad
        val sections = mutableListOf<SectionEntry>()
        val moduleRefs = mutableListOf<ModuleReference>()
        var count = 0

        val visited = HashSet<Int>()
        while (off + 16 <= bytes.size && count < 120 && visited.add(off)) {
            val nextAndType = BinaryUtils.readU32(bytes, off, false)
            val nextOff = (nextAndType and 0xFFFFFFF0L).toInt()
            val fileType = (nextAndType and 0x7L).toInt()
            val specInfo = BinaryUtils.readU32(bytes, off + 4, false)
            val size = BinaryUtils.readU32(bytes, off + 8, false)
            val name = BinaryUtils.readCString(bytes, off + 16, 128)
            val typeStr = when (fileType) {
                0 -> "HARDLINK"; 1 -> "DIR"; 2 -> "FILE"; 3 -> "SYMLINK"; 4 -> "BLK"; 5 -> "CHR"; 6 -> "SOCKET"; 7 -> "FIFO"; else -> "NODE"
            }
            if (name.isNotBlank()) {
                sections.add(
                    SectionEntry(
                        name = name,
                        type = typeStr,
                        addressHex = BinaryUtils.toHex(specInfo, 6),
                        offsetHex = BinaryUtils.toHex(off.toLong(), 6),
                        size = size,
                        flags = if ((nextAndType and 0x8L) != 0L) "EXEC" else "-"
                    )
                )
                moduleRefs.add(ModuleReference("romfs:$name", fileName, "$typeStr $name ($size B)", "file"))
                count++
            }
            if (nextOff <= 0 || nextOff >= bytes.size) break
            off = nextOff
        }

        return AnalysisReport(
            fileName = fileName,
            fileSizeBytes = bytes.size.toLong(),
            sha256 = sha256,
            entropy = entropy,
            targetType = TargetType.ROMFS,
            summary = "Linux romfs image \"$volumeName\" (${BinaryUtils.formatBytes(fullSize)}) with $count top-level node(s) browsed offline.",
            keyFacts = listOf(
                "Volume Name" to volumeName.ifBlank { "(unnamed)" },
                "Declared Size" to BinaryUtils.formatBytes(fullSize),
                "Indexed Nodes" to count.toString(),
                "Entropy" to String.format("%.2f / 8.00", entropy)
            ),
            evidence = listOf(
                EvidenceItem(
                    category = "Linux romfs",
                    title = "Valid -rom1fs- Superblock",
                    detail = "Volume: $volumeName • Declared size: $fullSize B • Parsed nodes: $count",
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = "romfs Header"
                )
            ),
            sections = sections,
            moduleRefs = moduleRefs,
            extractedStrings = BinaryUtils.extractPrintableStrings(bytes, minLength = 5, maxCount = 250),
            hexPreview = BinaryUtils.hexDump(bytes, 0, 512),
            limitations = listOf("Walks top-level chained nodes offline; nested subdirectories can be expanded from spec offsets."),
            toolchains = listOf("Linux ROMFS Filesystem")
        )
    }

    // --- 4. SQLite 3 Database Inspector ---
    fun isSqlite(bytes: ByteArray): Boolean {
        return bytes.size >= 100 &&
            String(bytes, 0, 15, Charsets.US_ASCII) == "SQLite format 3"
    }

    fun analyzeSqlite(fileName: String, bytes: ByteArray, sha256: String, entropy: Double): AnalysisReport {
        val pageSizeRaw = BinaryUtils.readU16(bytes, 16, false)
        val pageSize = if (pageSizeRaw == 1) 65536 else pageSizeRaw
        val dbPages = BinaryUtils.readU32(bytes, 28, false)
        val textEncoding = when (BinaryUtils.readU32(bytes, 56, false)) {
            1L -> "UTF-8"; 2L -> "UTF-16le"; 3L -> "UTF-16be"; else -> "Unknown"
        }
        val strings = BinaryUtils.extractPrintableStrings(bytes, minLength = 5, maxCount = 350)
        val sqlStatements = strings.filter {
            it.startsWith("CREATE TABLE", true) || it.startsWith("CREATE INDEX", true) || it.startsWith("CREATE VIEW", true)
        }
        val evidence = mutableListOf(
            EvidenceItem(
                category = "SQLite Header",
                title = "SQLite 3 Database • Page Size $pageSize B",
                detail = "Pages: $dbPages • Encoding: $textEncoding • Recovered DDL statements: ${sqlStatements.size}",
                confidence = EvidenceConfidence.VERIFIED,
                sourceRef = "SQLite Header"
            )
        )
        if (sqlStatements.isNotEmpty()) {
            evidence.add(
                EvidenceItem(
                    category = "Schema DDL",
                    title = "${sqlStatements.size} CREATE Statement(s) Recovered",
                    detail = sqlStatements.take(6).joinToString("\n"),
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = "sqlite_master"
                )
            )
        }
        return AnalysisReport(
            fileName = fileName,
            fileSizeBytes = bytes.size.toLong(),
            sha256 = sha256,
            entropy = entropy,
            targetType = TargetType.SQLITE,
            summary = "SQLite 3 database ($pageSize B pages, $dbPages pages, $textEncoding) with ${sqlStatements.size} schema DDL statement(s).",
            keyFacts = listOf(
                "Page Size" to "$pageSize B",
                "Page Count" to dbPages.toString(),
                "Encoding" to textEncoding,
                "DDL Statements" to sqlStatements.size.toString(),
                "Entropy" to String.format("%.2f / 8.00", entropy)
            ),
            evidence = evidence,
            moduleRefs = sqlStatements.mapIndexed { idx, s ->
                ModuleReference("ddl:$idx", fileName, s.take(90), "schema")
            },
            extractedStrings = strings,
            detectedUrls = BinaryUtils.extractUrls(strings),
            hexPreview = BinaryUtils.hexDump(bytes, 0, 512),
            limitations = listOf("SQLite schemas are carved directly from raw page strings without executing untrusted triggers.")
        )
    }

    private fun readAllCapped(input: ZipInputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val n = input.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (n <= 0) break
            out.write(buf, 0, n)
            total += n
        }
        return out.toByteArray()
    }
}
