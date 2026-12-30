package com.example.domain.engine

import com.example.domain.model.AnalysisReport
import com.example.domain.model.EvidenceConfidence
import com.example.domain.model.EvidenceItem
import com.example.domain.model.ModuleReference
import com.example.domain.model.SectionEntry
import com.example.domain.model.SymbolEntry
import com.example.domain.model.TargetType

/**
 * Pure-Kotlin ELF32 / ELF64 analyzer implementing REA v7.2.0 highlights:
 * - ARMv7-A EABI5 hard-float ET_EXEC & MIPS32 o32 + GNU FP attribute admission
 * - Dynamic symbol extraction across .dynsym / .symtab
 * - Candidate load base derivation from PT_LOAD segments
 * - Kernel module vermagic / extended modinfo records
 * - Fortran & compiler toolchain identification
 */
object ElfAnalyzer {

    fun isElf(bytes: ByteArray): Boolean {
        return bytes.size >= 52 &&
            bytes[0] == 0x7F.toByte() &&
            bytes[1] == 'E'.code.toByte() &&
            bytes[2] == 'L'.code.toByte() &&
            bytes[3] == 'F'.code.toByte()
    }

    fun analyze(fileName: String, bytes: ByteArray, sha256: String, entropy: Double): AnalysisReport {
        val eiClass = bytes[4].toInt() and 0xFF // 1=ELF32, 2=ELF64
        val eiData = bytes[5].toInt() and 0xFF  // 1=LE, 2=BE
        val is64 = eiClass == 2
        val le = eiData != 2

        val eType = BinaryUtils.readU16(bytes, 16, le)
        val eMachine = BinaryUtils.readU16(bytes, 18, le)
        val eEntry = if (is64) BinaryUtils.readU64(bytes, 24, le) else BinaryUtils.readU32(bytes, 24, le)
        val ePhOff = if (is64) BinaryUtils.readU64(bytes, 32, le) else BinaryUtils.readU32(bytes, 28, le)
        val eShOff = if (is64) BinaryUtils.readU64(bytes, 40, le) else BinaryUtils.readU32(bytes, 32, le)
        val eFlags = if (is64) BinaryUtils.readU32(bytes, 48, le) else BinaryUtils.readU32(bytes, 36, le)
        val ePhEntSize = BinaryUtils.readU16(bytes, if (is64) 54 else 42, le)
        val ePhNum = BinaryUtils.readU16(bytes, if (is64) 56 else 44, le)
        val eShEntSize = BinaryUtils.readU16(bytes, if (is64) 58 else 46, le)
        val eShNum = BinaryUtils.readU16(bytes, if (is64) 60 else 48, le)
        val eShStrNdx = BinaryUtils.readU16(bytes, if (is64) 62 else 50, le)

        val archName = when (eMachine) {
            3 -> "x86 (i386)"
            8 -> "MIPS32"
            40 -> "ARM (32-bit)"
            62 -> "x86_64"
            183 -> "AArch64 (ARM64)"
            243 -> "RISC-V"
            else -> "Machine #$eMachine"
        }

        val typeName = when (eType) {
            1 -> "ET_REL (Relocatable / Kernel Module)"
            2 -> "ET_EXEC (Executable)"
            3 -> "ET_DYN (Shared Object / PIE)"
            4 -> "ET_CORE (Core Dump)"
            else -> "Type #$eType"
        }

        val abiNotes = mutableListOf<String>()
        val evidence = mutableListOf<EvidenceItem>()
        val limitations = mutableListOf<String>()

        // Program headers -> candidate load base derivation (v7.2.0)
        val loadBases = mutableListOf<Long>()
        if (ePhOff > 0 && ePhNum in 1..128 && ePhEntSize >= 32) {
            for (i in 0 until ePhNum) {
                val off = (ePhOff + i.toLong() * ePhEntSize).toInt()
                if (off + ePhEntSize > bytes.size) break
                val pType = BinaryUtils.readU32(bytes, off, le)
                if (pType == 1L) { // PT_LOAD
                    val pVaddr = if (is64) BinaryUtils.readU64(bytes, off + 16, le) else BinaryUtils.readU32(bytes, off + 8, le)
                    loadBases.add(pVaddr)
                }
            }
        }
        val candidateLoadBase = loadBases.minOrNull()
        if (candidateLoadBase != null) {
            evidence.add(
                EvidenceItem(
                    category = "Binary Layout",
                    title = "Candidate Load Base Derived",
                    detail = "Lowest PT_LOAD vaddr = ${BinaryUtils.toHex(candidateLoadBase, if (is64) 12 else 8)} across ${loadBases.size} loadable segment(s).",
                    confidence = EvidenceConfidence.DERIVED,
                    sourceRef = "PT_LOAD"
                )
            )
        }

        // Parse Section Headers
        data class RawSh(val nameOff: Int, val type: Long, val flags: Long, val addr: Long, val off: Long, val size: Long, val link: Int, val entSize: Long)
        val rawSections = mutableListOf<RawSh>()
        if (eShOff > 0 && eShNum in 1..512 && eShEntSize >= 40) {
            for (i in 0 until eShNum) {
                val off = (eShOff + i.toLong() * eShEntSize).toInt()
                if (off + eShEntSize > bytes.size) break
                if (is64) {
                    rawSections.add(
                        RawSh(
                            nameOff = BinaryUtils.readU32(bytes, off, le).toInt(),
                            type = BinaryUtils.readU32(bytes, off + 4, le),
                            flags = BinaryUtils.readU64(bytes, off + 8, le),
                            addr = BinaryUtils.readU64(bytes, off + 16, le),
                            off = BinaryUtils.readU64(bytes, off + 24, le),
                            size = BinaryUtils.readU64(bytes, off + 32, le),
                            link = BinaryUtils.readU32(bytes, off + 40, le).toInt(),
                            entSize = BinaryUtils.readU64(bytes, off + 56, le)
                        )
                    )
                } else {
                    rawSections.add(
                        RawSh(
                            nameOff = BinaryUtils.readU32(bytes, off, le).toInt(),
                            type = BinaryUtils.readU32(bytes, off + 4, le),
                            flags = BinaryUtils.readU32(bytes, off + 8, le),
                            addr = BinaryUtils.readU32(bytes, off + 12, le),
                            off = BinaryUtils.readU32(bytes, off + 16, le),
                            size = BinaryUtils.readU32(bytes, off + 20, le),
                            link = BinaryUtils.readU32(bytes, off + 24, le).toInt(),
                            entSize = BinaryUtils.readU32(bytes, off + 36, le)
                        )
                    )
                }
            }
        }

        val shStrOff = rawSections.getOrNull(eShStrNdx)?.off?.toInt() ?: -1
        val sections = rawSections.mapIndexed { idx, sh ->
            val name = if (shStrOff >= 0) BinaryUtils.readCString(bytes, shStrOff + sh.nameOff, 64) else "section_$idx"
            SectionEntry(
                name = name.ifBlank { "section_$idx" },
                type = elfSectionType(sh.type),
                addressHex = BinaryUtils.toHex(sh.addr, if (is64) 12 else 8),
                offsetHex = BinaryUtils.toHex(sh.off, 6),
                size = sh.size,
                flags = elfSectionFlags(sh.flags)
            )
        }

        // ARMv7-A EABI5 hard-float & Thumb ABI preservation (REA v7.2.0)
        if (eMachine == 40) {
            val eabiVersion = (eFlags ushr 24) and 0xFF
            val hardFloat = (eFlags and 0x400L) != 0L
            val softFloat = (eFlags and 0x200L) != 0L
            val note = buildString {
                append("ARM EABI v$eabiVersion")
                if (hardFloat) append(" • Hard-Float (VFP ABI)")
                else if (softFloat) append(" • Soft-Float ABI")
                if (eType == 2 && le && eabiVersion == 5L && hardFloat) {
                    append(" • Ghidra v7.2.0 admission: SUPPORTED")
                }
            }
            abiNotes.add(note)
            evidence.add(
                EvidenceItem(
                    category = "ABI & Architecture",
                    title = "ARM EABI Declaration Preserved",
                    detail = "$note (e_flags=${BinaryUtils.toHex(eFlags, 8)})",
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = "ELF Header"
                )
            )
        }

        // MIPS32 o32 & GNU FP attributes fallback (REA v7.2.0)
        if (eMachine == 8) {
            val o32 = (eFlags and 0x1000L) != 0L
            val hasGnuFpAttr = sections.any { it.name == ".MIPS.abiflags" || it.name == ".gnu.attributes" }
            val note = buildString {
                append("MIPS32 ${if (o32) "o32 ABI" else "ABI flags unspecified"}")
                if (hasGnuFpAttr) append(" • GNU/MIPS FP attributes present")
                append(" • e_flags=${BinaryUtils.toHex(eFlags, 8)}")
            }
            abiNotes.add(note)
            evidence.add(
                EvidenceItem(
                    category = "ABI & Architecture",
                    title = "MIPS32 ABI / FP Check",
                    detail = note,
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = if (hasGnuFpAttr) ".gnu.attributes/.MIPS.abiflags" else "ELF Header"
                )
            )
        }

        // Extract dynamic & static symbols (.dynsym / .symtab)
        val symbols = mutableListOf<SymbolEntry>()
        val moduleRefs = mutableListOf<ModuleReference>()
        rawSections.forEachIndexed { idx, sh ->
            if (sh.type == 2L || sh.type == 11L) { // SHT_SYMTAB or SHT_DYNSYM
                val strSec = rawSections.getOrNull(sh.link) ?: return@forEachIndexed
                val strBase = strSec.off.toInt()
                val secName = sections.getOrNull(idx)?.name ?: if (sh.type == 11L) ".dynsym" else ".symtab"
                val entrySize = if (sh.entSize > 0) sh.entSize.toInt() else if (is64) 24 else 16
                val count = minOf((sh.size / entrySize).toInt(), 220)
                for (i in 0 until count) {
                    val off = (sh.off + i.toLong() * entrySize).toInt()
                    if (off + entrySize > bytes.size) break
                    val stName = BinaryUtils.readU32(bytes, off, le).toInt()
                    val name = BinaryUtils.readCString(bytes, strBase + stName, 128)
                    if (name.isBlank()) continue
                    val info = bytes[off + if (is64) 4 else 12].toInt() and 0xFF
                    val value = if (is64) BinaryUtils.readU64(bytes, off + 8, le) else BinaryUtils.readU32(bytes, off + 4, le)
                    val symSize = if (is64) BinaryUtils.readU64(bytes, off + 16, le) else BinaryUtils.readU32(bytes, off + 8, le)
                    val bind = when (info ushr 4) { 0 -> "LOCAL"; 1 -> "GLOBAL"; 2 -> "WEAK"; else -> "OTHER" }
                    val symType = when (info and 0xF) { 1 -> "OBJECT"; 2 -> "FUNC"; 3 -> "SECTION"; 4 -> "FILE"; else -> "NOTYPE" }
                    symbols.add(
                        SymbolEntry(
                            name = name,
                            addressHex = BinaryUtils.toHex(value, if (is64) 12 else 8),
                            size = symSize,
                            type = symType,
                            binding = bind,
                            section = secName
                        )
                    )
                    if (symbols.size >= 250) break
                }
            }
        }

        // Dynamic NEEDED libs from .dynstr hints & strings
        val strings = BinaryUtils.extractPrintableStrings(bytes, minLength = 5, maxCount = 350)
        val urls = BinaryUtils.extractUrls(strings)
        strings.filter { it.endsWith(".so") || it.contains(".so.") }.take(30).forEach { lib ->
            moduleRefs.add(ModuleReference(nodeId = "lib:$lib", sourceFile = fileName, target = lib, kind = "dynamic"))
        }

        // Fortran & Compiler Toolchain Detection (REA v7.2.0)
        val toolchains = mutableListOf<String>()
        val allText = strings.joinToString("\n")
        if (allText.contains("libgfortran", true) || allText.contains("_gfortran_", true) || allText.contains("GNU Fortran", true)) {
            toolchains.add("GNU Fortran (gfortran)")
        }
        if (allText.contains("Intel(R) Fortran", true) || allText.contains("libifcore", true) || allText.contains("for_write_", true)) {
            toolchains.add("Intel Fortran (ifort/ifx)")
        }
        if (allText.contains("flang", true) || allText.contains("libFortranRuntime", true)) {
            toolchains.add("LLVM Flang")
        }
        if (allText.contains("rustc", true) || allText.contains(".rust", true) || allText.contains("_ZN", true) && allText.contains("core3panicking", true)) {
            toolchains.add("Rust (rustc)")
        }
        if (allText.contains("Go buildinf", true) || allText.contains("runtime.goexit", true)) {
            toolchains.add("Go Runtime")
        }
        if (allText.contains("clang version", true) || allText.contains("Android (") && allText.contains("clang", true)) {
            toolchains.add("Clang / Android NDK")
        }
        if (allText.contains("GCC: (", true)) {
            toolchains.add("GCC")
        }
        if (allText.contains("Java_", true) || allText.contains("JNI_OnLoad", true)) {
            toolchains.add("Android JNI Native Library")
        }
        if (toolchains.isNotEmpty()) {
            evidence.add(
                EvidenceItem(
                    category = "Toolchain ID",
                    title = "Detected Compiler / Runtime Toolchains",
                    detail = toolchains.joinToString(", "),
                    confidence = EvidenceConfidence.DERIVED,
                    sourceRef = ".comment / strings"
                )
            )
        }

        // Kernel module vermagic & extended module version records (REA v7.2.0)
        val modInfo = strings.filter {
            it.startsWith("vermagic=") || it.startsWith("license=") || it.startsWith("author=") ||
                it.startsWith("description=") || it.startsWith("srcversion=") || it.startsWith("alias=")
        }
        if (modInfo.isNotEmpty()) {
            evidence.add(
                EvidenceItem(
                    category = "Kernel Module",
                    title = "Linux Kernel Module Records Found",
                    detail = modInfo.take(8).joinToString("\n"),
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = ".modinfo"
                )
            )
        }

        if (symbols.isNotEmpty()) {
            evidence.add(
                EvidenceItem(
                    category = "Symbols",
                    title = "Recovered ${symbols.size} Symbol(s)",
                    detail = "Top exports: ${symbols.take(6).joinToString(", ") { it.name }}",
                    confidence = EvidenceConfidence.VERIFIED,
                    sourceRef = ".dynsym / .symtab"
                )
            )
        }

        if (entropy > 7.2) {
            evidence.add(
                EvidenceItem(
                    category = "Entropy Alert",
                    title = "High Entropy Detected (${String.format("%.2f", entropy)} bits/byte)",
                    detail = "Binary may be packed, obfuscated, compressed, or contain embedded encrypted payloads.",
                    confidence = EvidenceConfidence.INFERRED,
                    sourceRef = "Shannon entropy"
                )
            )
        }

        limitations.add("Full Ghidra decompilation runs on desktop hosts; on-device Android analysis parses ELF headers, ABI flags, load bases, sections, dynamic symbols, strings, and toolchains locally.")
        if (symbols.isEmpty()) {
            limitations.add("Binary appears stripped (no .symtab/.dynsym symbol entries recovered).")
        }

        val keyFacts = listOf(
            "Format" to if (is64) "ELF64 (${if (le) "LE" else "BE"})" else "ELF32 (${if (le) "LE" else "BE"})",
            "Architecture" to archName,
            "Type" to typeName,
            "Entry Point" to BinaryUtils.toHex(eEntry, if (is64) 12 else 8),
            "Load Base" to (candidateLoadBase?.let { BinaryUtils.toHex(it, if (is64) 12 else 8) } ?: "N/A"),
            "Sections / Symbols" to "${sections.size} / ${symbols.size}",
            "Entropy" to String.format("%.2f / 8.00", entropy)
        )

        return AnalysisReport(
            fileName = fileName,
            fileSizeBytes = bytes.size.toLong(),
            sha256 = sha256,
            entropy = entropy,
            targetType = TargetType.ELF,
            summary = "$archName $typeName with ${sections.size} sections, ${symbols.size} symbols${if (toolchains.isNotEmpty()) ", built with ${toolchains.first()}" else ""}.",
            keyFacts = keyFacts,
            evidence = evidence,
            sections = sections,
            symbols = symbols,
            moduleRefs = moduleRefs,
            extractedStrings = strings,
            detectedUrls = urls,
            hexPreview = BinaryUtils.hexDump(bytes, 0, 512),
            limitations = limitations,
            toolchains = toolchains,
            abiNotes = abiNotes
        )
    }

    private fun elfSectionType(type: Long): String = when (type) {
        0L -> "NULL"
        1L -> "PROGBITS"
        2L -> "SYMTAB"
        3L -> "STRTAB"
        4L -> "RELA"
        5L -> "HASH"
        6L -> "DYNAMIC"
        7L -> "NOTE"
        8L -> "NOBITS"
        9L -> "REL"
        11L -> "DYNSYM"
        14L -> "INIT_ARRAY"
        15L -> "FINI_ARRAY"
        else -> "0x${type.toString(16)}"
    }

    private fun elfSectionFlags(flags: Long): String {
        val sb = StringBuilder()
        if ((flags and 0x1L) != 0L) sb.append('W')
        if ((flags and 0x2L) != 0L) sb.append('A')
        if ((flags and 0x4L) != 0L) sb.append('X')
        return sb.toString().ifBlank { "-" }
    }
}
