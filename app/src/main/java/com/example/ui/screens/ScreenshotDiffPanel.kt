package com.example.ui.screens

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.ScreenshotDiffResult
import com.example.ui.components.KeyValueRow
import com.example.ui.components.SectionHeader
import com.example.ui.components.TypeBadge
import com.example.ui.theme.StatusDanger
import com.example.ui.theme.StatusVerified

@Composable
fun ScreenshotDiffPanel(
    beforeBitmap: Bitmap?,
    afterBitmap: Bitmap?,
    diffResult: ScreenshotDiffResult?,
    isDiffing: Boolean,
    onPickBefore: (android.net.Uri) -> Unit,
    onPickAfter: (android.net.Uri) -> Unit,
    onCompare: (Float, Float, Float, Float) -> Unit
) {
    val beforePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let(onPickBefore) }

    val afterPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri -> uri?.let(onPickAfter) }

    var leftPct by remember { mutableFloatStateOf(0.05f) }
    var topPct by remember { mutableFloatStateOf(0.05f) }
    var rightPct by remember { mutableFloatStateOf(0.95f) }
    var bottomPct by remember { mutableFloatStateOf(0.95f) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader(
            title = "Screenshot Region Diff",
            subtitle = "Zero-permission Photo Picker • compare selected region & generate diff image"
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ScreenshotSlot(
                title = "Before",
                bitmap = beforeBitmap,
                onPick = { beforePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("diff_pick_before")
            )
            ScreenshotSlot(
                title = "After",
                bitmap = afterBitmap,
                onPick = { afterPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("diff_pick_after")
            )
        }

        // Region Bounds Sliders
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("Selected Region (%)", style = MaterialTheme.typography.titleSmall)
                RegionSlider("Left", leftPct) { leftPct = it.coerceAtMost(rightPct - 0.1f) }
                RegionSlider("Right", rightPct) { rightPct = it.coerceAtLeast(leftPct + 0.1f) }
                RegionSlider("Top", topPct) { topPct = it.coerceAtMost(bottomPct - 0.1f) }
                RegionSlider("Bottom", bottomPct) { bottomPct = it.coerceAtLeast(topPct + 0.1f) }
            }
        }

        Button(
            onClick = { onCompare(leftPct, topPct, rightPct, bottomPct) },
            enabled = beforeBitmap != null && afterBitmap != null && !isDiffing,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("diff_compare_button")
        ) {
            if (isDiffing) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Comparing region…")
            } else {
                Icon(Icons.Outlined.Compare, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Compare Region & Generate Diff")
            }
        }

        if (diffResult != null) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Diff Result", style = MaterialTheme.typography.titleSmall)
                        TypeBadge(
                            label = String.format("%.2f%% CHANGED", diffResult.changedPercent),
                            accentColor = if (diffResult.changedPercent > 1f) StatusDanger else StatusVerified
                        )
                    }
                    Image(
                        bitmap = diffResult.diffBitmap.asImageBitmap(),
                        contentDescription = stringResource(R.string.cd_diff_preview),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
                    )
                    KeyValueRow("Changed Pixels", "${diffResult.changedPixelCount} / ${diffResult.totalRegionPixels}")
                    KeyValueRow("Changed Area", diffResult.changedBoundsText)
                }
            }
        }
    }
}

@Composable
private fun ScreenshotSlot(
    title: String,
    bitmap: Bitmap?,
    onPick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(3f / 4f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "$title screenshot",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        Icons.Outlined.AddPhotoAlternate,
                        contentDescription = "Pick $title",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
            OutlinedButton(
                onClick = onPick,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text(if (bitmap == null) "Pick $title" else "Change $title", maxLines = 1)
            }
        }
    }
}

@Composable
private fun RegionSlider(label: String, value: Float, onValueChange: (Float) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "$label ${(value * 100).toInt()}%",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(80.dp)
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = 0f..1f,
            modifier = Modifier.weight(1f)
        )
    }
}
