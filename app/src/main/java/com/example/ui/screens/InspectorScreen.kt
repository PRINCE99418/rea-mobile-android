package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.engine.BinaryUtils
import com.example.domain.engine.ReaAnalysisOrchestrator
import com.example.domain.model.AnalysisReport
import com.example.ui.components.CodeBlockCard
import com.example.ui.components.ConfidenceBadge
import com.example.ui.components.KeyValueRow
import com.example.ui.components.SectionHeader
import com.example.ui.components.TypeBadge
import com.example.ui.components.copyText
import com.example.ui.components.shareText
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.StatusDanger
import com.example.ui.theme.StatusInferred
import com.example.ui.theme.StatusVerified

@Composable
fun InspectorScreen(
    report: AnalysisReport?,
    onPickFile: () -> Unit,
    onRunSelfApk: () -> Unit,
    onAskAgentAboutReport: () -> Unit
) {
    if (report == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("No active artifact open", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Pick any file from your Redmi Note 10S or run a live self-APK scan to inspect headers, clusters, symbols, strings, and hex.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = onPickFile, modifier = Modifier.height(48.dp)) {
                        Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Pick File")
                    }
                    Button(onClick = onRunSelfApk, modifier = Modifier.height(48.dp)) {
                        Text("Live APK")
                    }
                }
            }
        }
        return
    }

    val context = LocalContext.current
    val tabs = listOf("Overview", "Structure", "Strings", "Hex / JSON", "Limits")
    var selectedTab by remember(report.id) { mutableIntStateOf(0) }
    var searchQuery by remember(report.id) { mutableStateOf("") }
    var moduleNodeFilter by remember(report.id) { mutableStateOf("") }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // File Header Card
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                TypeBadge(label = report.targetType.badge, accentColor = MaterialTheme.colorScheme.primary)
                                Text(
                                    BinaryUtils.formatBytes(report.fileSizeBytes),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row {
                                IconButton(
                                    onClick = {
                                        val json = report.rawJson.ifBlank { ReaAnalysisOrchestrator.toJsonString(report) }
                                        copyText(context, "JSON report", json)
                                    },
                                    modifier = Modifier.testTag("inspector_copy_json")
                                ) {
                                    Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy JSON", modifier = Modifier.size(20.dp))
                                }
                                IconButton(
                                    onClick = {
                                        val json = report.rawJson.ifBlank { ReaAnalysisOrchestrator.toJsonString(report) }
                                        shareText(context, "REA Report: ${report.fileName}", json)
                                    },
                                    modifier = Modifier.testTag("inspector_share_json")
                                ) {
                                    Icon(Icons.Outlined.Share, contentDescription = "Share JSON", modifier = Modifier.size(20.dp))
                                }
                            }
                        }

                        Text(
                            text = report.fileName,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = report.summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        // Entropy Bar
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Shannon Entropy", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    String.format("%.2f / 8.00", report.entropy),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                    color = when {
                                        report.entropy > 7.2 -> StatusDanger
                                        report.entropy > 6.2 -> StatusInferred
                                        else -> StatusVerified
                                    }
                                )
                            }
                            LinearProgressIndicator(
                                progress = { (report.entropy / 8.0).toFloat().coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(4.dp)),
                                color = when {
                                    report.entropy > 7.2 -> StatusDanger
                                    report.entropy > 6.2 -> StatusInferred
                                    else -> StatusVerified
                                },
                                trackColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        }

                        Text(
                            text = "SHA-256: ${report.sha256.take(32)}…",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Tab Strip
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    tabs.forEachIndexed { idx, label ->
                        FilterChip(
                            selected = selectedTab == idx,
                            onClick = { selectedTab = idx },
                            label = { Text(label, style = MaterialTheme.typography.labelLarge) },
                            modifier = Modifier.testTag("inspector_tab_$idx")
                        )
                    }
                }
            }

            when (selectedTab) {
                0 -> {
                    // Key Facts
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                SectionHeader(title = "Key Facts")
                                Spacer(modifier = Modifier.height(4.dp))
                                report.keyFacts.forEach { (k, v) -> KeyValueRow(k, v) }
                                if (report.toolchains.isNotEmpty()) {
                                    KeyValueRow("Toolchains", report.toolchains.joinToString(", "))
                                }
                                if (report.abiNotes.isNotEmpty()) {
                                    KeyValueRow("ABI Notes", report.abiNotes.joinToString(" • "))
                                }
                            }
                        }
                    }

                    // Artifact Clustering (REA v7.2.0)
                    if (report.clusters.isNotEmpty()) {
                        item {
                            SectionHeader(
                                title = "Artifact Clusters (${report.clusters.size})",
                                subtitle = "Grouped by retained evidence references"
                            )
                        }
                        items(report.clusters) { cluster ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(cluster.name, style = MaterialTheme.typography.titleSmall)
                                        TypeBadge(label = "${cluster.count} REF", accentColor = MaterialTheme.colorScheme.tertiary)
                                    }
                                    Text(cluster.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(
                                        "Evidence IDs: ${cluster.evidenceIds.joinToString(", ")}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }

                    // Evidence List
                    item {
                        SectionHeader(
                            title = "Evidence (${report.evidence.size})",
                            subtitle = "Every claim carries provenance & confidence"
                        )
                    }
                    items(report.evidence, key = { it.id }) { ev ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        ev.category.uppercase(),
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    ConfidenceBadge(ev.confidence)
                                }
                                Text(ev.title, style = MaterialTheme.typography.titleSmall)
                                Text(ev.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                if (ev.sourceRef.isNotBlank()) {
                                    Text(
                                        "Source: ${ev.sourceRef} • ID: ${ev.id}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                1 -> {
                    // Structure: Wheel entries, Sections, Symbols, Module Refs with nodeId filter (v7.2.0)
                    item {
                        OutlinedTextField(
                            value = moduleNodeFilter,
                            onValueChange = { moduleNodeFilter = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("module_node_filter_input"),
                            singleLine = true,
                            label = { Text("Filter by node ID / symbol / path") },
                            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                            shape = RoundedCornerShape(14.dp)
                        )
                    }

                    if (report.wheelEntries.isNotEmpty()) {
                        val filtered = report.wheelEntries.filter {
                            moduleNodeFilter.isBlank() || it.path.contains(moduleNodeFilter, true) || it.status.contains(moduleNodeFilter, true)
                        }
                        item { SectionHeader(title = "Python Wheel RECORD (${filtered.size})") }
                        items(filtered.take(100)) { w ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(w.path, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "Actual: ${w.actualSize?.let { BinaryUtils.formatBytes(it) } ?: "missing"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    TypeBadge(
                                        label = w.status,
                                        accentColor = when (w.status) {
                                            "OK" -> StatusVerified
                                            "MISMATCH", "MISSING" -> StatusDanger
                                            else -> StatusInferred
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (report.symbols.isNotEmpty()) {
                        val filtered = report.symbols.filter {
                            moduleNodeFilter.isBlank() || it.name.contains(moduleNodeFilter, true) || it.type.contains(moduleNodeFilter, true)
                        }
                        item { SectionHeader(title = "ELF Symbols (${filtered.size})") }
                        items(filtered.take(100)) { sym ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(sym.name, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        "${sym.addressHex} • ${sym.binding} ${sym.type} • ${sym.size} B • ${sym.section}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    if (report.moduleRefs.isNotEmpty()) {
                        val filtered = report.moduleRefs.filter {
                            moduleNodeFilter.isBlank() || it.nodeId.contains(moduleNodeFilter, true) || it.target.contains(moduleNodeFilter, true)
                        }
                        item { SectionHeader(title = "Module & Class References (${filtered.size})") }
                        items(filtered.take(100)) { ref ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    TypeBadge(label = ref.kind.uppercase(), accentColor = MaterialTheme.colorScheme.tertiary)
                                    Text(
                                        ref.target,
                                        style = MaterialTheme.typography.labelMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }

                    if (report.sections.isNotEmpty()) {
                        val filtered = report.sections.filter {
                            moduleNodeFilter.isBlank() || it.name.contains(moduleNodeFilter, true) || it.type.contains(moduleNodeFilter, true)
                        }
                        item { SectionHeader(title = "Sections / Entries (${filtered.size})") }
                        items(filtered.take(120)) { sec ->
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(sec.name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "${sec.type} • ${sec.offsetHex} • ${BinaryUtils.formatBytes(sec.size)}",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    TypeBadge(label = sec.flags, accentColor = MaterialTheme.colorScheme.secondary)
                                }
                            }
                        }
                    }
                }

                2 -> {
                    // Strings & URLs
                    item {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("strings_search_input"),
                            singleLine = true,
                            label = { Text("Search printable strings & URLs") },
                            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                            shape = RoundedCornerShape(14.dp)
                        )
                    }

                    val urls = report.detectedUrls.filter { searchQuery.isBlank() || it.contains(searchQuery, true) }
                    if (urls.isNotEmpty()) {
                        item {
                            CodeBlockCard(
                                title = "Recovered URLs (${urls.size})",
                                code = urls.joinToString("\n"),
                                showShare = true
                            )
                        }
                    }

                    val strs = report.extractedStrings.filter { searchQuery.isBlank() || it.contains(searchQuery, true) }
                    item {
                        CodeBlockCard(
                            title = "Printable Strings (${strs.size} shown)",
                            code = if (strs.isEmpty()) "(no matching printable strings)" else strs.take(200).joinToString("\n"),
                            showShare = true
                        )
                    }
                }

                3 -> {
                    // Hex / Raw Preview & Full JSON
                    item {
                        CodeBlockCard(
                            title = "Hex / Source Preview",
                            code = report.hexPreview.ifBlank { "(empty)" },
                            showShare = false
                        )
                    }
                    item {
                        val json = report.rawJson.ifBlank { ReaAnalysisOrchestrator.toJsonString(report) }
                        CodeBlockCard(
                            title = "Structured Evidence JSON",
                            code = json,
                            showShare = true
                        )
                    }
                }

                4 -> {
                    // Honest Limitations
                    item {
                        SectionHeader(
                            title = "Known Limitations & Provenance",
                            subtitle = "REA never guesses beyond verified evidence"
                        )
                    }
                    items(report.limitations) { lim ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f))
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.WarningAmber,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(lim, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                    }
                }
            }
        }

        ExtendedFloatingActionButton(
            onClick = onAskAgentAboutReport,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .testTag("inspector_ask_agent_fab"),
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            icon = { Icon(Icons.Outlined.AutoAwesome, contentDescription = null) },
            text = { Text("Ask AI Agent") }
        )
    }
}
