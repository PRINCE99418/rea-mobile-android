package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.SupabaseEndpoint
import com.example.ui.components.CodeBlockCard
import com.example.ui.components.ConfidenceBadge
import com.example.ui.components.KeyValueRow
import com.example.ui.components.SectionHeader
import com.example.ui.components.TypeBadge

@Composable
fun SupabaseInspectorPanel(
    input: String,
    results: List<SupabaseEndpoint>,
    hasActiveReport: Boolean,
    onInputChange: (String) -> Unit,
    onAnalyze: () -> Unit,
    onLoadFromActiveReport: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader(
            title = "Supabase & PostgREST",
            subtitle = "Detect SDK endpoints, parse PostgREST filters, infer types & synthesize replay code"
        )

        OutlinedTextField(
            value = input,
            onValueChange = onInputChange,
            modifier = Modifier
                .fillMaxWidth()
                .height(130.dp)
                .testTag("supabase_input_field"),
            label = { Text("Paste URL, HAR snippet, or supabase.from(...) JS code") },
            placeholder = {
                Text("https://xyz.supabase.co/rest/v1/orders?select=id,total&status=eq.paid&limit=20")
            },
            shape = RoundedCornerShape(14.dp)
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onAnalyze,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("supabase_analyze_button")
            ) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Analyze")
            }
            OutlinedButton(
                onClick = onLoadFromActiveReport,
                enabled = hasActiveReport,
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("supabase_from_report_button")
            ) {
                Icon(Icons.Outlined.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("From Active")
            }
        }

        if (results.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Text(
                    text = "Paste a Supabase REST URL or client SDK call above (or pull URLs from your active APK/JS report) to extract PostgREST filters and generate replayable curl + Kotlin snippets.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(14.dp)
                )
            }
        } else {
            results.forEachIndexed { idx, ep ->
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TypeBadge(label = ep.method, accentColor = MaterialTheme.colorScheme.primary)
                                TypeBadge(label = ep.resourceKind.uppercase(), accentColor = MaterialTheme.colorScheme.tertiary)
                            }
                            ConfidenceBadge(ep.confidence)
                        }
                        Text(ep.resourcePath, style = MaterialTheme.typography.titleSmall)
                        KeyValueRow("Provenance", ep.provenance)
                        if (ep.selectedColumns.isNotEmpty()) {
                            KeyValueRow("Selected", ep.selectedColumns.joinToString(", "))
                        }
                        ep.orderClause?.let { KeyValueRow("Order", it) }
                        ep.limit?.let { KeyValueRow("Limit", it.toString()) }

                        if (ep.filters.isNotEmpty()) {
                            Text("PostgREST Filters", style = MaterialTheme.typography.labelLarge)
                            ep.filters.forEach { f ->
                                KeyValueRow(
                                    "${f.column} (${f.operator})",
                                    "${f.rawValue}  [${f.inferredType}]"
                                )
                            }
                        }

                        CodeBlockCard(title = "Inferred Shape #$idx", code = ep.synthesizedShape)
                        CodeBlockCard(title = "Replay (cURL)", code = ep.replayCurl, showShare = true)
                        CodeBlockCard(title = "Replay (Kotlin)", code = ep.replayKotlin)
                    }
                }
            }
        }
    }
}
