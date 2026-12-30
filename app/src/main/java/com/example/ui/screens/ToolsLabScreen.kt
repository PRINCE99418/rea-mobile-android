package com.example.ui.screens

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteForever
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.CliEntry
import com.example.domain.model.DeviceDoctorReport
import com.example.domain.model.ScreenshotDiffResult
import com.example.domain.model.SupabaseEndpoint
import com.example.ui.components.KeyValueRow
import com.example.ui.components.SectionHeader
import com.example.ui.theme.StatusVerified

@Composable
fun ToolsLabScreen(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    doctorReport: DeviceDoctorReport,
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onClearHistory: () -> Unit,
    // Screenshot diff
    beforeBitmap: Bitmap?,
    afterBitmap: Bitmap?,
    diffResult: ScreenshotDiffResult?,
    isDiffing: Boolean,
    onPickBefore: (Uri) -> Unit,
    onPickAfter: (Uri) -> Unit,
    onCompareScreenshots: (Float, Float, Float, Float) -> Unit,
    // Supabase
    supabaseInput: String,
    supabaseResults: List<SupabaseEndpoint>,
    hasActiveReport: Boolean,
    onSupabaseInputChange: (String) -> Unit,
    onRunSupabase: () -> Unit,
    onLoadSupabaseFromReport: () -> Unit,
    // CLI
    cliEntries: List<CliEntry>,
    onRunCli: (String) -> Unit,
    onClearCli: () -> Unit
) {
    val tabs = listOf("Diff", "Supabase", "CLI", "Doctor")

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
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
                        onClick = { onSelectTab(idx) },
                        label = { Text(label, style = MaterialTheme.typography.labelLarge) },
                        modifier = Modifier.testTag("lab_tab_$idx")
                    )
                }
            }
        }

        item {
            when (selectedTab) {
                0 -> ScreenshotDiffPanel(
                    beforeBitmap = beforeBitmap,
                    afterBitmap = afterBitmap,
                    diffResult = diffResult,
                    isDiffing = isDiffing,
                    onPickBefore = onPickBefore,
                    onPickAfter = onPickAfter,
                    onCompare = onCompareScreenshots
                )
                1 -> SupabaseInspectorPanel(
                    input = supabaseInput,
                    results = supabaseResults,
                    hasActiveReport = hasActiveReport,
                    onInputChange = onSupabaseInputChange,
                    onAnalyze = onRunSupabase,
                    onLoadFromActiveReport = onLoadSupabaseFromReport
                )
                2 -> CliRunnerPanel(
                    entries = cliEntries,
                    onRunCommand = onRunCli,
                    onClear = onClearCli
                )
                else -> DeviceDoctorPanel(
                    doctor = doctorReport,
                    darkTheme = darkTheme,
                    onToggleTheme = onToggleTheme,
                    onClearHistory = onClearHistory
                )
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun DeviceDoctorPanel(
    doctor: DeviceDoctorReport,
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
    onClearHistory: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader(
            title = "REA Doctor & Settings",
            subtitle = doctor.engineVersion
        )

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("Device Hardware", style = MaterialTheme.typography.titleSmall)
                Spacer(modifier = Modifier.height(6.dp))
                KeyValueRow("Model", doctor.deviceModel)
                KeyValueRow("Android", doctor.androidVersion)
                KeyValueRow("Primary ABI", doctor.cpuAbi)
                KeyValueRow("All ABIs", doctor.supportedAbis)
                KeyValueRow("RAM", "${doctor.availableRamMb} MB free / ${doctor.totalRamMb} MB")
                KeyValueRow("Storage", "${doctor.availableStorageMb} MB free")
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Engine Modules (${doctor.capabilities.size})", style = MaterialTheme.typography.titleSmall)
                doctor.capabilities.forEach { (name, ok) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            Icons.Outlined.CheckCircle,
                            contentDescription = if (ok) "Ready" else "Unavailable",
                            tint = StatusVerified,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(name, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Outlined.DarkMode, contentDescription = null)
                    Column {
                        Text("Dark OLED Theme", style = MaterialTheme.typography.titleSmall)
                        Text("Best contrast & battery on AMOLED screens", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Switch(
                    checked = darkTheme,
                    onCheckedChange = { onToggleTheme() },
                    modifier = Modifier.testTag("theme_toggle_switch")
                )
            }
        }

        OutlinedButton(
            onClick = onClearHistory,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("clear_history_button"),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f))
        ) {
            Icon(Icons.Outlined.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.size(6.dp))
            Text("Clear Local Inspection History")
        }
    }
}
