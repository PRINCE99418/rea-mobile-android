package com.example.domain.engine

import android.graphics.Bitmap
import android.graphics.Color
import com.example.domain.model.ScreenshotDiffResult
import kotlin.math.abs

/**
 * REA v7.2.0 Screenshot Region Diff Engine.
 * Compares two screenshots inside a caller-selected normalized region (0..1),
 * calculates changed pixels/percentage/bounding box, and generates a real diff Bitmap.
 */
object ScreenshotDiffEngine {

    fun compareRegions(
        before: Bitmap,
        after: Bitmap,
        leftPct: Float,
        topPct: Float,
        rightPct: Float,
        bottomPct: Float,
        threshold: Int = 24
    ): ScreenshotDiffResult {
        // Scale down to keep comparison fast & responsive on Redmi Note 10S
        val targetW = minOf(before.width, 640).coerceAtLeast(1)
        val aspect = before.height.toFloat() / before.width.coerceAtLeast(1).toFloat()
        val targetH = (targetW * aspect).toInt().coerceIn(1, 1024)

        val bmpA = Bitmap.createScaledBitmap(before, targetW, targetH, true)
        val bmpB = Bitmap.createScaledBitmap(after, targetW, targetH, true)
        val diff = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)

        val lPct = leftPct.coerceIn(0f, 0.95f)
        val tPct = topPct.coerceIn(0f, 0.95f)
        val rPct = rightPct.coerceIn(lPct + 0.05f, 1f)
        val bPct = bottomPct.coerceIn(tPct + 0.05f, 1f)

        val x0 = (lPct * targetW).toInt().coerceIn(0, targetW - 1)
        val y0 = (tPct * targetH).toInt().coerceIn(0, targetH - 1)
        val x1 = (rPct * targetW).toInt().coerceIn(x0 + 1, targetW)
        val y1 = (bPct * targetH).toInt().coerceIn(y0 + 1, targetH)

        var changedCount = 0
        var totalRegion = 0
        var minChangedX = Int.MAX_VALUE
        var minChangedY = Int.MAX_VALUE
        var maxChangedX = -1
        var maxChangedY = -1

        val pixelsA = IntArray(targetW * targetH)
        val pixelsB = IntArray(targetW * targetH)
        val outPixels = IntArray(targetW * targetH)
        bmpA.getPixels(pixelsA, 0, targetW, 0, 0, targetW, targetH)
        bmpB.getPixels(pixelsB, 0, targetW, 0, 0, targetW, targetH)

        for (y in 0 until targetH) {
            for (x in 0 until targetW) {
                val idx = y * targetW + x
                val cA = pixelsA[idx]
                val cB = pixelsB[idx]
                val inRegion = x in x0 until x1 && y in y0 until y1
                val onBorder = (x == x0 || x == x1 - 1) && y in y0 until y1 ||
                    (y == y0 || y == y1 - 1) && x in x0 until x1

                if (onBorder) {
                    outPixels[idx] = Color.rgb(0, 229, 180) // electric cyan-emerald region frame
                    continue
                }

                if (!inRegion) {
                    // Dim pixels outside selected region
                    val r = (Color.red(cB) * 0.35f).toInt()
                    val g = (Color.green(cB) * 0.35f).toInt()
                    val b = (Color.blue(cB) * 0.35f).toInt()
                    outPixels[idx] = Color.rgb(r, g, b)
                    continue
                }

                totalRegion++
                val delta = abs(Color.red(cA) - Color.red(cB)) +
                    abs(Color.green(cA) - Color.green(cB)) +
                    abs(Color.blue(cA) - Color.blue(cB))

                if (delta > threshold * 3) {
                    changedCount++
                    if (x < minChangedX) minChangedX = x
                    if (y < minChangedY) minChangedY = y
                    if (x > maxChangedX) maxChangedX = x
                    if (y > maxChangedY) maxChangedY = y
                    // Highlight changed pixel in vivid amber-red
                    outPixels[idx] = Color.rgb(255, 92, 58)
                } else {
                    val gray = (Color.red(cB) * 0.25f + Color.green(cB) * 0.25f + Color.blue(cB) * 0.25f).toInt()
                    outPixels[idx] = Color.rgb(gray, gray, gray)
                }
            }
        }

        diff.setPixels(outPixels, 0, targetW, 0, 0, targetW, targetH)
        if (bmpA !== before) bmpA.recycle()
        if (bmpB !== after) bmpB.recycle()

        val pct = if (totalRegion > 0) (changedCount.toFloat() / totalRegion.toFloat()) * 100f else 0f
        val boundsText = if (changedCount > 0) {
            "x:$minChangedX..$maxChangedX, y:$minChangedY..$maxChangedY (${targetW}×${targetH} normalized)"
        } else {
            "No changed pixels inside selected region"
        }

        return ScreenshotDiffResult(
            width = targetW,
            height = targetH,
            regionLeftPct = lPct,
            regionTopPct = tPct,
            regionRightPct = rPct,
            regionBottomPct = bPct,
            changedPixelCount = changedCount,
            totalRegionPixels = totalRegion,
            changedPercent = pct,
            changedBoundsText = boundsText,
            diffBitmap = diff
        )
    }
}
