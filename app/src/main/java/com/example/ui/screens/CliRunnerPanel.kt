package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ClearAll
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.domain.model.CliEntry
import com.example.ui.components.CodeBlockCard
import com.example.ui.components.SectionHeader
import com.example.ui.theme.JetBrainsMonoFontFamily

@Composable
fun CliRunnerPanel(
    entries: List<CliEntry>,
    onRunCommand: (String) -> Unit,
    onClear: () -> Unit
) {
    var cmdText by remember { mutableStateOf("") }
    val presets = listOf(
        "rea doctor",
        "rea help",
        "rea info",
        "rea cluster",
        "rea strings",
        "rea symbols",
        "rea urls",
        "rea wheel",
        "rea export-json",
        "rea history"
    )

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader(
            title = "REA CLI Runner",
            subtitle = "Run focused local terminal commands right on your phone",
            trailing = {
                IconButton(onClick = onClear, modifier = Modifier.testTag("cli_clear_button")) {
                    Icon(Icons.Outlined.ClearAll, contentDescription = "Clear terminal output")
                }
            }
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            presets.forEach { preset ->
                AssistChip(
                    onClick = { onRunCommand(preset) },
                    label = {
                        Text(
                            preset,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily)
                        )
                    }
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = cmdText,
                onValueChange = { cmdText = it },
                modifier = Modifier
                    .weight(1f)
                    .testTag("cli_command_input"),
                singleLine = true,
                placeholder = { Text("rea strings http") },
                textStyle = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                shape = RoundedCornerShape(14.dp)
            )
            Button(
                onClick = {
                    val toRun = cmdText.trim()
                    if (toRun.isNotEmpty()) {
                        onRunCommand(toRun)
                        cmdText = ""
                    }
                },
                modifier = Modifier
                    .height(48.dp)
                    .testTag("cli_run_button")
            ) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = "Run", modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("Run")
            }
        }

        if (entries.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Text(
                    "Tap any preset chip above or type a command like `rea doctor` or `rea info`.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(14.dp)
                )
            }
        } else {
            entries.reversed().forEach { entry ->
                CodeBlockCard(
                    title = "$ ${entry.command}${if (entry.isError) " [ERR]" else ""}",
                    code = entry.output,
                    showShare = true
                )
            }
        }
    }
}
