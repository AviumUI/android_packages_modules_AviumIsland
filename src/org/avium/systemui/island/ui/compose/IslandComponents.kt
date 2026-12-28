/*
 * Copyright (C) 2026 The AviumUI Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.avium.systemui.island.ui.compose

import android.content.theming.ThemeStyle
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.draw.drawBehind
import kotlinx.coroutines.flow.StateFlow
import java.util.WeakHashMap
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.systemui.monet.ColorScheme
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlinx.coroutines.delay
import org.avium.systemui.island.model.CutoutGeometry
import org.avium.systemui.island.model.HorizontalPillMode
import org.avium.systemui.island.model.IslandAnchorEdge
import org.avium.systemui.island.model.VerticalPillMode
import org.avium.systemui.island.model.IslandChipMode
import org.avium.systemui.island.model.IslandItem
import org.avium.systemui.island.model.IslandProgressData
import org.avium.systemui.island.model.IslandTemplateStyle

/**
 * Material 3 Expressive (Spec 2026) dynamic dark tonal palette generated per notification seed
 * color via SystemUI's built-in Monet [ColorScheme].
 */
data class IslandM3EPalette(
    val cardSurface: Color,
    val cardBorder: Color,
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val surfaceContainerHigh: Color,
    val surfaceContainerHighest: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
)

private val m3ePaletteCache = LruCache<Int, IslandM3EPalette>(32)

@Composable
fun rememberIslandM3EPalette(seedArgb: Int): IslandM3EPalette =
    remember(seedArgb) { resolveIslandM3EPalette(seedArgb) }

fun resolveIslandM3EPalette(seedArgb: Int): IslandM3EPalette {
    m3ePaletteCache.get(seedArgb)?.let { return it }
    val scheme = ColorScheme(seedArgb, /* darkTheme = */ true, ThemeStyle.TONAL_SPOT).materialScheme
    val rawSurface = Color(scheme.getSurfaceContainer())
    // Blend obsidian island base with 24% M3E tonal surface so the punch-hole remains seamless
    // while giving expanded cards unmistakable Material 3 Expressive tonal depth.
    val cardSurface = lerp(Color(0xFF07080B), rawSurface, 0.24f)
    val palette =
        IslandM3EPalette(
            cardSurface = cardSurface,
            cardBorder = Color(scheme.getOutlineVariant()).copy(alpha = 0.36f),
            primary = Color(scheme.getPrimary()),
            onPrimary = Color(scheme.getOnPrimary()),
            primaryContainer = Color(scheme.getPrimaryContainer()),
            onPrimaryContainer = Color(scheme.getOnPrimaryContainer()),
            secondaryContainer = Color(scheme.getSecondaryContainer()),
            onSecondaryContainer = Color(scheme.getOnSecondaryContainer()),
            surfaceContainerHigh = Color(scheme.getSurfaceContainerHigh()),
            surfaceContainerHighest = Color(scheme.getSurfaceContainerHighest()),
            onSurface = Color(scheme.getOnSurface()),
            onSurfaceVariant = Color(scheme.getOnSurfaceVariant()),
        )
    m3ePaletteCache.put(seedArgb, palette)
    return palette
}

/**
 * Apple HIG & iPhone Dynamic Island inspired optical alignment, dynamic margin-compensation,
 * and concentric screen-corner solver.
 */
object IslandOpticalRules {

    data class GlyphOpticalMetrics(
        val inkLeftRatio: Float,
        val inkRightRatio: Float,
        val inkTopRatio: Float,
        val inkBottomRatio: Float,
        val centroidBiasXRatio: Float,
        val centroidBiasYRatio: Float,
    ) {
        companion object {
            val NEUTRAL =
                GlyphOpticalMetrics(
                    inkLeftRatio = 0.08f,
                    inkRightRatio = 0.08f,
                    inkTopRatio = 0.08f,
                    inkBottomRatio = 0.08f,
                    centroidBiasXRatio = 0f,
                    centroidBiasYRatio = 0f,
                )
        }
    }

    enum class LeftVisualKind {
        CONCENTRIC_CIRCLE,
        ROUNDED_SQUARE_ART,
        UNFRAMED_GLYPH,
    }

    data class SymmetricCapsuleSpec(
        val pillLeftPx: Float,
        val pillTopPx: Float,
        val pillWidthPx: Float,
        val pillHeightPx: Float,
        val leftWingWidthPx: Float,
        val rightWingWidthPx: Float,
        val wingWidthPx: Float,
        val holeWidthPx: Float,
        val leftVisualKind: LeftVisualKind,
        val leftBadgeSizePx: Float,
        val leftInnerCornerPx: Float,
        val leftOuterInsetPx: Float,
        val leftCutoutGapPx: Float,
        val iconNudgeXPx: Float,
        val iconNudgeYPx: Float,
        val rightOuterInsetPx: Float,
        val rightCutoutGapPx: Float,
        val usableRightContentWidthPx: Float,
        val isRightContentClamped: Boolean,
        val isTextPlacedOnLeft: Boolean = false,
        val mode: HorizontalPillMode = HorizontalPillMode.SYMMETRIC_AROUND_HOLE,
        val dropletOnLeft: Boolean = false,
    )

    data class VerticalCapsuleSpec(
        val pillLeftPx: Float,
        val pillTopPx: Float,
        val pillWidthPx: Float,
        val pillHeightPx: Float,
        val topWingHeightPx: Float,
        val bottomWingHeightPx: Float,
        val holeHeightPx: Float,
        val badgeSizePx: Float,
        val badgeInnerCornerPx: Float,
        val iconOuterInsetPx: Float,
        val contentOuterInsetPx: Float,
        val cutoutInnerGapPx: Float,
        val iconNudgeXPx: Float,
        val iconNudgeYPx: Float,
        val isContentOnTop: Boolean,
        val mode: VerticalPillMode = VerticalPillMode.SYMMETRIC_AROUND_HOLE,
        val dropletOnTop: Boolean = isContentOnTop,
    )

    data class ConcentricExpandedGeometry(
        val leftPx: Float,
        val topPx: Float,
        val widthPx: Float,
        val cornerRadiusPx: Float,
        val innerPodCornerPx: Float,
        val maxHeightPx: Float = 0f,
        val extraTopPadPx: Float = 0f,
        val extraStartPadPx: Float = 0f,
        val extraEndPadPx: Float = 0f,
    )

    private val metricsCache = WeakHashMap<Bitmap, GlyphOpticalMetrics>()

    fun analyzeGlyphOpticalMetrics(bitmap: Bitmap?): GlyphOpticalMetrics {
        if (
            bitmap == null ||
                bitmap.isRecycled ||
                bitmap.width <= 2 ||
                bitmap.height <= 2 ||
                bitmap.config == Bitmap.Config.HARDWARE
        ) {
            return GlyphOpticalMetrics.NEUTRAL
        }
        synchronized(metricsCache) {
            metricsCache[bitmap]?.let { return it }
        }

        val w = bitmap.width
        val h = bitmap.height
        var minX = w
        var maxX = -1
        var minY = h
        var maxY = -1
        var weightedX = 0.0
        var weightedY = 0.0
        var totalAlpha = 0.0

        val step = max(1, min(w, h) / 24)
        val scanned =
            runCatching {
                var y = 0
                while (y < h) {
                    var x = 0
                    while (x < w) {
                        val a = AndroidColor.alpha(bitmap.getPixel(x, y))
                        if (a > 24) {
                            if (x < minX) minX = x
                            if (x > maxX) maxX = x
                            if (y < minY) minY = y
                            if (y > maxY) maxY = y
                            val weight = a.toDouble()
                            weightedX += (x + 0.5) * weight
                            weightedY += (y + 0.5) * weight
                            totalAlpha += weight
                        }
                        x += step
                    }
                    y += step
                }
                true
            }.getOrDefault(false)
        if (!scanned) {
            return GlyphOpticalMetrics.NEUTRAL
        }

        val computed =
            if (maxX < minX || totalAlpha <= 0.0) {
                GlyphOpticalMetrics.NEUTRAL
            } else {
                val boxCenterX = (minX + maxX + 1) * 0.5
                val boxCenterY = (minY + maxY + 1) * 0.5
                val centroidX = weightedX / totalAlpha
                val centroidY = weightedY / totalAlpha
                GlyphOpticalMetrics(
                    inkLeftRatio = (minX.toFloat() / w.toFloat()).coerceIn(0f, 0.32f),
                    inkRightRatio = ((w - 1 - maxX).toFloat() / w.toFloat()).coerceIn(0f, 0.32f),
                    inkTopRatio = (minY.toFloat() / h.toFloat()).coerceIn(0f, 0.32f),
                    inkBottomRatio = ((h - 1 - maxY).toFloat() / h.toFloat()).coerceIn(0f, 0.32f),
                    centroidBiasXRatio = ((centroidX - boxCenterX) / w).toFloat().coerceIn(-0.14f, 0.14f),
                    centroidBiasYRatio = ((centroidY - boxCenterY) / h).toFloat().coerceIn(-0.14f, 0.14f),
                )
            }
        synchronized(metricsCache) {
            if (metricsCache.size > 64) metricsCache.clear()
            metricsCache[bitmap] = computed
        }
        return computed
    }

    fun classifyLeftVisualKind(item: IslandItem): LeftVisualKind {
        val hasProgressRing =
            item.chipMode != IslandChipMode.PROGRESS_RING &&
                item.progressData?.let { !it.indeterminate && it.max > 0 } == true
        return when {
            // Compact album cover & caller avatar & progress ring are all 1:1 concentric circles
            (item.style == IslandTemplateStyle.MEDIA && item.largeBitmap != null) ||
                hasProgressRing ||
                (item.style == IslandTemplateStyle.CALL && item.largeBitmap != null) ->
                LeftVisualKind.CONCENTRIC_CIRCLE
            else -> LeftVisualKind.UNFRAMED_GLYPH
        }
    }

    fun computeConcentricExpandedGeometry(
        cutout: CutoutGeometry,
        density: Float,
    ): ConcentricExpandedGeometry {
        val dp = { v: Float -> v * density }
        val targetInsetPx = dp(10.5f)
        val screenR = if (cutout.screenCornerRadiusPx > 0f) cutout.screenCornerRadiusPx else dp(32f)
        val minAllowedCorner = min(screenR, dp(14f))
        val screenH = if (cutout.screenHeightPx > 0f) cutout.screenHeightPx else dp(800f)

        if (cutout.isVertical) {
            val edgeInsetPx =
                if (cutout.anchorEdge == IslandAnchorEdge.LEFT && cutout.holeRect.left > dp(8f)) {
                    min(targetInsetPx, (cutout.holeRect.left - dp(2f)).coerceAtLeast(dp(7f)))
                } else if (cutout.anchorEdge == IslandAnchorEdge.RIGHT &&
                    cutout.screenWidthPx - cutout.holeRect.right > dp(8f)
                ) {
                    min(
                        targetInsetPx,
                        (cutout.screenWidthPx - cutout.holeRect.right - dp(2f))
                            .coerceAtLeast(dp(7f)),
                    )
                } else {
                    targetInsetPx
                }
            val concentricCornerPx = (screenR - edgeInsetPx).coerceAtLeast(minAllowedCorner)
            val innerPodCornerPx = (concentricCornerPx - dp(9f)).coerceIn(dp(12f), dp(18f))
            val widthPx = min(dp(396f), cutout.screenWidthPx * 0.50f).coerceAtLeast(dp(260f))
            val leftPx =
                if (cutout.anchorEdge == IslandAnchorEdge.LEFT) {
                    edgeInsetPx
                } else {
                    (cutout.screenWidthPx - edgeInsetPx - widthPx).coerceAtLeast(edgeInsetPx)
                }
            val extraStart =
                if (cutout.anchorEdge == IslandAnchorEdge.LEFT && cutout.hasEmbeddedHole) {
                    (cutout.holeRect.right + dp(6f) - leftPx).coerceAtLeast(0f)
                } else {
                    0f
                }
            val extraEnd =
                if (cutout.anchorEdge == IslandAnchorEdge.RIGHT && cutout.hasEmbeddedHole) {
                    ((leftPx + widthPx) - (cutout.holeRect.left - dp(6f))).coerceAtLeast(0f)
                } else {
                    0f
                }
            return ConcentricExpandedGeometry(
                leftPx = leftPx,
                topPx = edgeInsetPx,
                widthPx = widthPx,
                cornerRadiusPx = concentricCornerPx,
                innerPodCornerPx = innerPodCornerPx,
                maxHeightPx = (screenH - edgeInsetPx * 2f).coerceAtLeast(dp(160f)),
                extraTopPadPx = 0f,
                extraStartPadPx = extraStart,
                extraEndPadPx = extraEnd,
            )
        }

        // Wide screens (tablets, unfolded foldables, wide phones, no-cutout landscape >= 456dp):
        // Center floating card capped at 412dp instead of stretching full screen width!
        val screenWDp = cutout.screenWidthPx / density.coerceAtLeast(1f)
        val isWideFloating = screenWDp >= 456f

        val insetPx =
            if (!isWideFloating && cutout.hasEmbeddedHole && cutout.holeRect.top > dp(8f)) {
                min(targetInsetPx, (cutout.holeRect.top - dp(2f)).coerceAtLeast(dp(7f)))
            } else if (isWideFloating) {
                dp(12f)
            } else {
                targetInsetPx
            }

        val widthPx =
            if (isWideFloating) {
                min(dp(412f), cutout.screenWidthPx - insetPx * 2f).coerceAtLeast(dp(260f))
            } else {
                (cutout.screenWidthPx - insetPx * 2f).coerceAtLeast(dp(220f))
            }

        val leftPx =
            if (isWideFloating) {
                (cutout.centerX - widthPx * 0.5f)
                    .coerceIn(insetPx, (cutout.screenWidthPx - widthPx - insetPx).coerceAtLeast(insetPx))
            } else {
                insetPx
            }

        val concentricCornerPx =
            if (isWideFloating) {
                dp(28f)
            } else {
                (screenR - insetPx).coerceAtLeast(minAllowedCorner)
            }
        val innerPodCornerPx = (concentricCornerPx - dp(9f)).coerceIn(dp(12f), dp(18f))

        // Top cutout avoidance ONLY when the physical cutout horizontally intersects the expanded card
        val rawHole = cutout.rawPhysicalCutoutRect ?: if (cutout.hasEmbeddedHole) cutout.holeRect else null
        val overlapsPhysCutout =
            rawHole != null &&
                rawHole.right > leftPx + dp(4f) &&
                rawHole.left < (leftPx + widthPx) - dp(4f) &&
                rawHole.top < insetPx + dp(56f)
        val extraTopPad =
            if (overlapsPhysCutout && rawHole != null) {
                ((rawHole.bottom + dp(5f)) - (insetPx + dp(12f))).coerceAtLeast(0f)
            } else {
                0f
            }

        return ConcentricExpandedGeometry(
            leftPx = leftPx,
            topPx = insetPx,
            widthPx = widthPx,
            cornerRadiusPx = concentricCornerPx,
            innerPodCornerPx = innerPodCornerPx,
            maxHeightPx = (screenH - insetPx * 2f).coerceAtLeast(dp(180f)),
            extraTopPadPx = extraTopPad,
            extraStartPadPx = 0f,
            extraEndPadPx = 0f,
        )
    }

    fun computeVerticalCapsule(
        item: IslandItem,
        cutout: CutoutGeometry,
        density: Float,
        fontScale: Float,
        verticalLineCount: Int,
        glyphMetrics: GlyphOpticalMetrics,
        reserveTrailingDroplet: Boolean = false,
    ): VerticalCapsuleSpec {
        val dp = { v: Float -> v * density }
        val pillWidthPx =
            ceil(
                max(
                    if (cutout.hasCenterTopCutout) cutout.holeRect.width() + dp(13.5f) else 0f,
                    dp(35.5f),
                )
            )
        val holeHeightPx =
            if (cutout.hasCenterTopCutout) ceil(cutout.holeRect.height()) else ceil(dp(20f))
        val cutoutInnerGapPx = ceil(if (cutout.hasCenterTopCutout) dp(6.5f) else dp(4f))

        val leftKind = classifyLeftVisualKind(item)
        val badgeSizePx: Float
        val iconOuterInsetPx: Float
        val badgeInnerCornerPx: Float
        val nudgeXPx: Float
        val nudgeYPx: Float
        when (leftKind) {
            LeftVisualKind.CONCENTRIC_CIRCLE -> {
                val margin = dp(3.8f)
                badgeSizePx = (pillWidthPx - margin * 2f).coerceAtLeast(dp(24f))
                iconOuterInsetPx = (pillWidthPx - badgeSizePx) * 0.5f
                badgeInnerCornerPx = badgeSizePx * 0.5f
                nudgeXPx = 0f
                nudgeYPx = 0f
            }
            LeftVisualKind.ROUNDED_SQUARE_ART -> {
                val margin = dp(4.8f)
                badgeSizePx = (pillWidthPx - margin * 2f).coerceAtLeast(dp(22f))
                iconOuterInsetPx = margin + dp(0.8f)
                badgeInnerCornerPx = (badgeSizePx * 0.30f).coerceIn(dp(6.5f), dp(9f))
                nudgeXPx = 0f
                nudgeYPx = 0f
            }
            LeftVisualKind.UNFRAMED_GLYPH -> {
                val capH = 14.2f * density * fontScale * 0.76f
                badgeSizePx = (capH * 1.98f).coerceIn(dp(20.5f), pillWidthPx - dp(12.5f))
                iconOuterInsetPx = ((pillWidthPx - badgeSizePx) * 0.5f + dp(1.2f)).coerceAtLeast(dp(6.8f))
                badgeInnerCornerPx = dp(3.5f)
                nudgeXPx = (-glyphMetrics.centroidBiasXRatio * badgeSizePx * 0.78f).coerceIn(-dp(1.8f), dp(1.8f))
                nudgeYPx = (-glyphMetrics.centroidBiasYRatio * badgeSizePx * 0.78f).coerceIn(-dp(1.5f), dp(1.5f))
            }
        }

        // Physical bezel continuity:
        // - Portrait (0°): [Icon] (CAM) [Text/Wave]  (Droplet on Right)
        // - Left Landscape (90° CCW, camera on LEFT edge):
        //     (Droplet on Top) / [Text/Wave on Top] / (CAM) / [Icon on Bottom]
        // - Right Landscape (270° CW, camera on RIGHT edge):
        //     [Icon on Top] / (CAM) / [Text/Wave on Bottom] / (Droplet on Bottom)
        val isContentOnTop = cutout.anchorEdge == IslandAnchorEdge.LEFT
        val contentOuterInsetPx =
            when (item.chipMode) {
                IslandChipMode.PROGRESS_RING,
                IslandChipMode.LOADING_INDICATOR ->
                    ceil(((pillWidthPx - dp(23f)) * 0.5f).coerceAtLeast(dp(6.0f)))
                IslandChipMode.SMALL_ICON ->
                    ceil(((pillWidthPx - dp(20f)) * 0.5f).coerceAtLeast(dp(6.5f)))
                else -> ceil(dp(11.5f))
            }
        val contentHeightPx =
            when (item.chipMode) {
                IslandChipMode.WAVEFORM -> ceil(dp(22f))
                IslandChipMode.PROGRESS_RING,
                IslandChipMode.LOADING_INDICATOR -> ceil(dp(23f))
                IslandChipMode.SMALL_ICON -> ceil(dp(20f))
                IslandChipMode.ICON_ONLY -> 0f
                else -> {
                    val rows = verticalLineCount.coerceIn(1, 5)
                    val perRowPx = 15.8f * density * fontScale
                    ceil(rows * perRowPx + (rows - 1).coerceAtLeast(0) * dp(1.0f) + dp(4.0f))
                }
            }

        val screenH = if (cutout.screenHeightPx > 0f) cutout.screenHeightPx else dp(380f)
        val dropletFootprint = if (reserveTrailingDroplet) pillWidthPx + dp(6f) else 0f
        val safeEdgeMargin = dp(24f)
        val holeTop =
            if (cutout.hasCenterTopCutout) cutout.holeRect.top else (cutout.centerY - holeHeightPx * 0.5f)
        val holeBottom =
            if (cutout.hasCenterTopCutout) cutout.holeRect.bottom else (cutout.centerY + holeHeightPx * 0.5f)

        val minIconWing = ceil(iconOuterInsetPx + badgeSizePx + cutoutInnerGapPx)
        val rawContentWing = ceil(cutoutInnerGapPx + contentHeightPx + contentOuterInsetPx)

        val pillLeftPx =
            (cutout.centerX - pillWidthPx * 0.5f)
                .coerceIn(dp(4f), (cutout.screenWidthPx - pillWidthPx - dp(4f)).coerceAtLeast(dp(4f)))

        when (cutout.verticalPillMode) {
            VerticalPillMode.GROW_DOWN_FROM_TOP_HOLE -> {
                // Top-left / top-right corner punch-hole in landscape: hugs lens at top, grows DOWN
                val holeRimPad = ((pillWidthPx - cutout.holeRect.height()) * 0.5f).coerceAtLeast(dp(5f))
                val pillTopPx = (cutout.holeRect.top - holeRimPad).coerceAtLeast(dp(6f))
                val holeLeadH = (cutout.holeRect.bottom - pillTopPx).coerceAtLeast(holeHeightPx)
                val maxTotalH =
                    min(
                        (screenH - dp(16f) - dropletFootprint - pillTopPx).coerceAtLeast(dp(112f)),
                        dp(216f),
                    )
                val desiredH =
                    ceil(holeLeadH + cutoutInnerGapPx + badgeSizePx + dp(7.5f) + contentHeightPx + contentOuterInsetPx)
                val pillHeightPx = desiredH.coerceIn(dp(112f), max(dp(112f), maxTotalH))
                return VerticalCapsuleSpec(
                    pillLeftPx = pillLeftPx,
                    pillTopPx = pillTopPx,
                    pillWidthPx = pillWidthPx,
                    pillHeightPx = pillHeightPx,
                    topWingHeightPx = holeLeadH,
                    bottomWingHeightPx = (pillHeightPx - holeLeadH).coerceAtLeast(dp(40f)),
                    holeHeightPx = holeHeightPx,
                    badgeSizePx = badgeSizePx,
                    badgeInnerCornerPx = badgeInnerCornerPx,
                    iconOuterInsetPx = iconOuterInsetPx,
                    contentOuterInsetPx = contentOuterInsetPx,
                    cutoutInnerGapPx = cutoutInnerGapPx,
                    iconNudgeXPx = nudgeXPx,
                    iconNudgeYPx = nudgeYPx,
                    isContentOnTop = false,
                    mode = VerticalPillMode.GROW_DOWN_FROM_TOP_HOLE,
                    dropletOnTop = false,
                )
            }

            VerticalPillMode.GROW_UP_FROM_BOTTOM_HOLE -> {
                // Bottom-left / bottom-right corner punch-hole in landscape: hugs lens at bottom, grows UP
                val holeRimPad = ((pillWidthPx - cutout.holeRect.height()) * 0.5f).coerceAtLeast(dp(5f))
                val pillBottomPx = (cutout.holeRect.bottom + holeRimPad).coerceAtMost(screenH - dp(6f))
                val holeTrailH = (pillBottomPx - cutout.holeRect.top).coerceAtLeast(holeHeightPx)
                val maxTotalH =
                    min(
                        (pillBottomPx - dp(16f) - dropletFootprint).coerceAtLeast(dp(112f)),
                        dp(216f),
                    )
                val desiredH =
                    ceil(contentOuterInsetPx + contentHeightPx + dp(7.5f) + badgeSizePx + cutoutInnerGapPx + holeTrailH)
                val pillHeightPx = desiredH.coerceIn(dp(112f), max(dp(112f), maxTotalH))
                val pillTopPx = pillBottomPx - pillHeightPx
                return VerticalCapsuleSpec(
                    pillLeftPx = pillLeftPx,
                    pillTopPx = pillTopPx,
                    pillWidthPx = pillWidthPx,
                    pillHeightPx = pillHeightPx,
                    topWingHeightPx = (pillHeightPx - holeTrailH).coerceAtLeast(dp(40f)),
                    bottomWingHeightPx = holeTrailH,
                    holeHeightPx = holeHeightPx,
                    badgeSizePx = badgeSizePx,
                    badgeInnerCornerPx = badgeInnerCornerPx,
                    iconOuterInsetPx = iconOuterInsetPx,
                    contentOuterInsetPx = contentOuterInsetPx,
                    cutoutInnerGapPx = cutoutInnerGapPx,
                    iconNudgeXPx = nudgeXPx,
                    iconNudgeYPx = nudgeYPx,
                    isContentOnTop = true,
                    mode = VerticalPillMode.GROW_UP_FROM_BOTTOM_HOLE,
                    dropletOnTop = true,
                )
            }

            VerticalPillMode.SYMMETRIC_AROUND_HOLE -> {
                val finalTopWing: Float
                val finalBotWing: Float
                if (isContentOnTop) {
                    val maxTopWing = floor((holeTop - safeEdgeMargin - dropletFootprint).coerceAtLeast(dp(40f)))
                    val maxBotWing = floor((screenH - safeEdgeMargin - holeBottom).coerceAtLeast(dp(40f)))
                    finalTopWing = rawContentWing.coerceIn(dp(38f), maxTopWing)
                    finalBotWing = max(minIconWing, finalTopWing * 0.72f).coerceIn(dp(38f), maxBotWing)
                } else {
                    val maxTopWing = floor((holeTop - safeEdgeMargin).coerceAtLeast(dp(40f)))
                    val maxBotWing = floor((screenH - safeEdgeMargin - dropletFootprint - holeBottom).coerceAtLeast(dp(40f)))
                    finalBotWing = rawContentWing.coerceIn(dp(38f), maxBotWing)
                    finalTopWing = max(minIconWing, finalBotWing * 0.72f).coerceIn(dp(38f), maxTopWing)
                }

                val pillTopPx = holeTop - finalTopWing
                val pillHeightPx = (holeBottom + finalBotWing) - pillTopPx

                return VerticalCapsuleSpec(
                    pillLeftPx = pillLeftPx,
                    pillTopPx = pillTopPx,
                    pillWidthPx = pillWidthPx,
                    pillHeightPx = pillHeightPx,
                    topWingHeightPx = finalTopWing,
                    bottomWingHeightPx = finalBotWing,
                    holeHeightPx = holeHeightPx,
                    badgeSizePx = badgeSizePx,
                    badgeInnerCornerPx = badgeInnerCornerPx,
                    iconOuterInsetPx = iconOuterInsetPx,
                    contentOuterInsetPx = contentOuterInsetPx,
                    cutoutInnerGapPx = cutoutInnerGapPx,
                    iconNudgeXPx = nudgeXPx,
                    iconNudgeYPx = nudgeYPx,
                    isContentOnTop = isContentOnTop,
                    mode = VerticalPillMode.SYMMETRIC_AROUND_HOLE,
                    dropletOnTop = isContentOnTop,
                )
            }
        }
    }

    fun computeSymmetricCapsule(
        item: IslandItem,
        cutout: CutoutGeometry,
        density: Float,
        fontScale: Float,
        rawRightContentWidthPx: Int,
        effectiveTextSp: Float,
        glyphMetrics: GlyphOpticalMetrics,
        leftSafeLimitPx: Float,
        rightSafeLimitPx: Float,
        reserveTrailingDroplet: Boolean = false,
        allowSmartLeftSwap: Boolean = true,
        overridePillHeightPx: Float? = null,
    ): SymmetricCapsuleSpec {
        val dp = { v: Float -> v * density }

        val pillHeightPx =
            overridePillHeightPx
                ?: ceil(
                    max(
                        if (cutout.hasCenterTopCutout) cutout.holeRect.height() + dp(13.5f) else 0f,
                        dp(35.5f),
                    )
                )
        val pillRadiusPx = pillHeightPx * 0.5f
        val holeWidthPx =
            if (cutout.hasCenterTopCutout) ceil(cutout.holeRect.width()) else ceil(dp(8f))
        val cutoutInnerGapPx =
            ceil(
                if (cutout.hasCenterTopCutout) {
                    if (reserveTrailingDroplet) dp(5.2f) else dp(7.0f)
                } else {
                    dp(4f)
                }
            )

        val leftKind = classifyLeftVisualKind(item)
        val leftBadgeSizePx: Float
        val leftOuterInsetPx: Float
        val leftInnerCornerPx: Float
        val nudgeXPx: Float
        val nudgeYPx: Float

        when (leftKind) {
            LeftVisualKind.CONCENTRIC_CIRCLE -> {
                val concentricMargin = dp(3.8f)
                leftBadgeSizePx = (pillHeightPx - concentricMargin * 2f).coerceAtLeast(dp(24f))
                leftOuterInsetPx = (pillHeightPx - leftBadgeSizePx) * 0.5f
                leftInnerCornerPx = leftBadgeSizePx * 0.5f
                nudgeXPx = 0f
                nudgeYPx = 0f
            }

            LeftVisualKind.ROUNDED_SQUARE_ART -> {
                val topBottomMargin = dp(4.8f)
                leftBadgeSizePx = (pillHeightPx - topBottomMargin * 2f).coerceAtLeast(dp(22f))
                leftOuterInsetPx = topBottomMargin + dp(0.9f)
                leftInnerCornerPx = (leftBadgeSizePx * 0.30f).coerceIn(dp(6.5f), dp(9f))
                nudgeXPx = 0f
                nudgeYPx = 0f
            }

            LeftVisualKind.UNFRAMED_GLYPH -> {
                val capHeightPx = 14.2f * density * fontScale * 0.76f
                leftBadgeSizePx = (capHeightPx * 1.98f).coerceIn(dp(20.5f), pillHeightPx - dp(12.5f))
                val geometricMargin = (pillHeightPx - leftBadgeSizePx) * 0.5f
                val excessTransparentBearing =
                    (glyphMetrics.inkLeftRatio - 0.06f).coerceAtLeast(0f) * leftBadgeSizePx
                leftOuterInsetPx =
                    (geometricMargin + dp(1.4f) - excessTransparentBearing).coerceAtLeast(dp(6.8f))
                leftInnerCornerPx = dp(3.5f)
                nudgeXPx =
                    (-glyphMetrics.centroidBiasXRatio * leftBadgeSizePx * 0.78f)
                        .coerceIn(-dp(1.8f), dp(1.8f))
                nudgeYPx =
                    (-glyphMetrics.centroidBiasYRatio * leftBadgeSizePx * 0.78f)
                        .coerceIn(-dp(1.5f), dp(1.5f))
            }
        }

        val rightOuterInsetPx: Float =
            ceil(
                when (item.chipMode) {
                    IslandChipMode.WAVEFORM -> {
                        if (reserveTrailingDroplet) {
                            dp(8.5f)
                        } else {
                            ((pillHeightPx - dp(23f)) * 0.5f + dp(3.8f)).coerceAtLeast(dp(10.0f))
                        }
                    }

                    IslandChipMode.PROGRESS_RING ->
                        ((pillHeightPx - dp(24f)) * 0.5f).coerceAtLeast(dp(5.5f))

                    IslandChipMode.LOADING_INDICATOR ->
                        ((pillHeightPx - dp(25f)) * 0.5f).coerceAtLeast(dp(5.5f))

                    IslandChipMode.SMALL_ICON ->
                        ((pillHeightPx - dp(21f)) * 0.5f).coerceAtLeast(dp(6.5f))

                    IslandChipMode.ICON_ONLY -> dp(11f)

                    IslandChipMode.CHRONOMETER_DOWN,
                    IslandChipMode.CHRONOMETER_UP,
                    IslandChipMode.TEXT -> {
                        val capHeightPx = effectiveTextSp * density * fontScale * 0.76f
                        val capHalfPx = capHeightPx * 0.5f
                        val sagittaPx =
                            pillRadiusPx -
                                sqrt(max(0f, pillRadiusPx * pillRadiusPx - capHalfPx * capHalfPx))
                        val sampleText =
                            if (item.chipMode == IslandChipMode.TEXT) (item.chipText ?: "")
                            else "00:08"
                        val scriptBearingPx =
                            computeTrailingCharacterOpticalBearing(sampleText, density)
                        if (reserveTrailingDroplet) {
                            (dp(6.2f) + sagittaPx + scriptBearingPx * 0.65f)
                                .coerceAtLeast(dp(8.0f))
                        } else {
                            val verticalCapMarginPx = (pillHeightPx - capHeightPx) * 0.40f
                            (verticalCapMarginPx + sagittaPx + scriptBearingPx)
                                .coerceAtLeast(dp(10.2f))
                        }
                    }

                    else -> dp(11f)
                }
            )

        val leftMinWingPx = ceil(leftOuterInsetPx + leftBadgeSizePx + cutoutInnerGapPx)
        val rightEffectiveContentPx =
            when (item.chipMode) {
                IslandChipMode.ICON_ONLY -> 0f
                IslandChipMode.PROGRESS_RING -> ceil(dp(24f))
                IslandChipMode.LOADING_INDICATOR -> ceil(dp(25f))
                IslandChipMode.SMALL_ICON -> ceil(dp(21f))
                else -> (rawRightContentWidthPx + 3).toFloat()
            }
        val rightMinWingPx = ceil(cutoutInnerGapPx + rightEffectiveContentPx + rightOuterInsetPx)

        // iOS rule: detached 1:1 circular secondary capsule is ALWAYS fixed on the right (trailing) side.
        val dropletFootprintPx =
            if (reserveTrailingDroplet) pillHeightPx + dp(4.0f) else 0f
        val effectiveRightSafeLimitPx = rightSafeLimitPx - dropletFootprintPx

        val holeLeft =
            if (cutout.hasCenterTopCutout) cutout.holeRect.left else (cutout.centerX - holeWidthPx * 0.5f)
        val holeRight =
            if (cutout.hasCenterTopCutout) cutout.holeRect.right else (cutout.centerX + holeWidthPx * 0.5f)

        val pillTopPx = (cutout.centerY - pillHeightPx * 0.5f).coerceAtLeast(dp(3.5f))

        when (cutout.horizontalPillMode) {
            HorizontalPillMode.GROW_RIGHT_FROM_LEFT_HOLE -> {
                // Anchors directly onto the top-left lens and extends smoothly to the right:
                // [ (lens) | gap | badge | 8dp | content | rightOuterInset ]  (droplet on right)
                val holeRimPad = ((pillHeightPx - cutout.holeRect.height()) * 0.5f).coerceAtLeast(dp(5f))
                val pillLeftPx = (cutout.holeRect.left - holeRimPad).coerceAtLeast(dp(6f))
                val holeLeadWidth = (cutout.holeRect.right - pillLeftPx).coerceAtLeast(holeWidthPx)
                val maxTotalWidth =
                    min(
                        (effectiveRightSafeLimitPx - pillLeftPx).coerceAtLeast(dp(118f)),
                        dp(248f),
                    )
                val contentGapPx = if (item.chipMode == IslandChipMode.ICON_ONLY) 0f else dp(8f)
                val fixedOverhead = holeLeadWidth + cutoutInnerGapPx + leftBadgeSizePx + contentGapPx + rightOuterInsetPx
                val desiredWidth = ceil(fixedOverhead + rightEffectiveContentPx)
                val minWidth = ceil(holeLeadWidth + cutoutInnerGapPx + leftBadgeSizePx + rightOuterInsetPx).coerceAtLeast(dp(84f))
                val pillWidthPx = desiredWidth.coerceIn(minWidth, max(minWidth, maxTotalWidth))
                val usableContent = (pillWidthPx - fixedOverhead).coerceAtLeast(dp(16f))
                return SymmetricCapsuleSpec(
                    pillLeftPx = pillLeftPx,
                    pillTopPx = pillTopPx,
                    pillWidthPx = pillWidthPx,
                    pillHeightPx = pillHeightPx,
                    leftWingWidthPx = holeLeadWidth,
                    rightWingWidthPx = (pillWidthPx - holeLeadWidth).coerceAtLeast(dp(40f)),
                    wingWidthPx = (pillWidthPx - holeLeadWidth).coerceAtLeast(dp(40f)),
                    holeWidthPx = holeWidthPx,
                    leftVisualKind = leftKind,
                    leftBadgeSizePx = leftBadgeSizePx,
                    leftInnerCornerPx = leftInnerCornerPx,
                    leftOuterInsetPx = leftOuterInsetPx,
                    leftCutoutGapPx = cutoutInnerGapPx,
                    iconNudgeXPx = nudgeXPx,
                    iconNudgeYPx = nudgeYPx,
                    rightOuterInsetPx = rightOuterInsetPx,
                    rightCutoutGapPx = cutoutInnerGapPx,
                    usableRightContentWidthPx = usableContent,
                    isRightContentClamped = rightEffectiveContentPx > usableContent + 1f,
                    isTextPlacedOnLeft = false,
                    mode = HorizontalPillMode.GROW_RIGHT_FROM_LEFT_HOLE,
                    dropletOnLeft = false,
                )
            }

            HorizontalPillMode.GROW_LEFT_FROM_RIGHT_HOLE -> {
                // Mirror design for top-right punch-hole: anchors onto right lens and grows leftward:
                // (droplet on left)  [ rightOuterInset | content | 8dp | badge | gap | (lens) ]
                val holeRimPad = ((pillHeightPx - cutout.holeRect.height()) * 0.5f).coerceAtLeast(dp(5f))
                val pillRightPx = (cutout.holeRect.right + holeRimPad).coerceAtMost(cutout.screenWidthPx - dp(6f))
                val holeTrailWidth = (pillRightPx - cutout.holeRect.left).coerceAtLeast(holeWidthPx)
                val maxTotalWidth =
                    min(
                        (pillRightPx - (leftSafeLimitPx + dropletFootprintPx)).coerceAtLeast(dp(118f)),
                        dp(248f),
                    )
                val contentGapPx = if (item.chipMode == IslandChipMode.ICON_ONLY) 0f else dp(8f)
                val fixedOverhead = rightOuterInsetPx + contentGapPx + leftBadgeSizePx + cutoutInnerGapPx + holeTrailWidth
                val desiredWidth = ceil(fixedOverhead + rightEffectiveContentPx)
                val minWidth = ceil(rightOuterInsetPx + leftBadgeSizePx + cutoutInnerGapPx + holeTrailWidth).coerceAtLeast(dp(84f))
                val pillWidthPx = desiredWidth.coerceIn(minWidth, max(minWidth, maxTotalWidth))
                val pillLeftPx = pillRightPx - pillWidthPx
                val usableContent = (pillWidthPx - fixedOverhead).coerceAtLeast(dp(16f))
                return SymmetricCapsuleSpec(
                    pillLeftPx = pillLeftPx,
                    pillTopPx = pillTopPx,
                    pillWidthPx = pillWidthPx,
                    pillHeightPx = pillHeightPx,
                    leftWingWidthPx = (pillWidthPx - holeTrailWidth).coerceAtLeast(dp(40f)),
                    rightWingWidthPx = holeTrailWidth,
                    wingWidthPx = (pillWidthPx - holeTrailWidth).coerceAtLeast(dp(40f)),
                    holeWidthPx = holeWidthPx,
                    leftVisualKind = leftKind,
                    leftBadgeSizePx = leftBadgeSizePx,
                    leftInnerCornerPx = leftInnerCornerPx,
                    leftOuterInsetPx = leftOuterInsetPx,
                    leftCutoutGapPx = cutoutInnerGapPx,
                    iconNudgeXPx = nudgeXPx,
                    iconNudgeYPx = nudgeYPx,
                    rightOuterInsetPx = rightOuterInsetPx,
                    rightCutoutGapPx = cutoutInnerGapPx,
                    usableRightContentWidthPx = usableContent,
                    isRightContentClamped = rightEffectiveContentPx > usableContent + 1f,
                    isTextPlacedOnLeft = false,
                    mode = HorizontalPillMode.GROW_LEFT_FROM_RIGHT_HOLE,
                    dropletOnLeft = true,
                )
            }

            HorizontalPillMode.FLOATING_COMPACT_NO_HOLE -> {
                // Clean hole-free compact pill (UDC phone, tablet, foldable inner screen,
                // or split-mode center pill on left/right punch-hole devices):
                // Tight [ leftOuterInset | badge | 8dp | content | rightOuterInset ] with ZERO dead gap!
                val innerGapPx = if (item.chipMode == IslandChipMode.ICON_ONLY) 0f else dp(8.0f)
                val fixedOverhead = leftOuterInsetPx + leftBadgeSizePx + innerGapPx + rightOuterInsetPx
                val desiredWidth = ceil(fixedOverhead + rightEffectiveContentPx)
                val minPillWidth =
                    if (item.chipMode == IslandChipMode.ICON_ONLY) {
                        max(pillHeightPx + dp(12f), dp(54f))
                    } else {
                        max(pillHeightPx + dp(24f), dp(72f))
                    }
                val maxSpan =
                    min(
                        (effectiveRightSafeLimitPx - leftSafeLimitPx).coerceAtLeast(minPillWidth),
                        dp(248f),
                    )
                val pillWidthPx = desiredWidth.coerceIn(minPillWidth, max(minPillWidth, maxSpan))
                val pillLeftPx =
                    (cutout.centerX - pillWidthPx * 0.5f)
                        .coerceIn(
                            leftSafeLimitPx,
                            (effectiveRightSafeLimitPx - pillWidthPx).coerceAtLeast(leftSafeLimitPx),
                        )
                val usableContent = (pillWidthPx - fixedOverhead).coerceAtLeast(dp(16f))
                val leftHalf = leftOuterInsetPx + leftBadgeSizePx + innerGapPx * 0.5f
                return SymmetricCapsuleSpec(
                    pillLeftPx = pillLeftPx,
                    pillTopPx = pillTopPx,
                    pillWidthPx = pillWidthPx,
                    pillHeightPx = pillHeightPx,
                    leftWingWidthPx = leftHalf,
                    rightWingWidthPx = (pillWidthPx - leftHalf).coerceAtLeast(dp(32f)),
                    wingWidthPx = max(leftHalf, (pillWidthPx - leftHalf).coerceAtLeast(dp(32f))),
                    holeWidthPx = 0f,
                    leftVisualKind = leftKind,
                    leftBadgeSizePx = leftBadgeSizePx,
                    leftInnerCornerPx = leftInnerCornerPx,
                    leftOuterInsetPx = leftOuterInsetPx,
                    leftCutoutGapPx = innerGapPx,
                    iconNudgeXPx = nudgeXPx,
                    iconNudgeYPx = nudgeYPx,
                    rightOuterInsetPx = rightOuterInsetPx,
                    rightCutoutGapPx = innerGapPx,
                    usableRightContentWidthPx = usableContent,
                    isRightContentClamped = rightEffectiveContentPx > usableContent + 1f,
                    isTextPlacedOnLeft = false,
                    mode = HorizontalPillMode.FLOATING_COMPACT_NO_HOLE,
                    dropletOnLeft = false,
                )
            }

            HorizontalPillMode.SYMMETRIC_AROUND_HOLE -> {
                val maxWingCap = dp(128f)
                val minWingFloor =
                    ceil(
                        if (cutout.isNarrowScreen) dp(34f)
                        else if (reserveTrailingDroplet) dp(37f)
                        else dp(41f)
                    )
                val maxLeftSafeWing = min(floor((holeLeft - leftSafeLimitPx).coerceAtLeast(minWingFloor)), maxWingCap)
                val maxRightSafeWing = min(floor((effectiveRightSafeLimitPx - holeRight).coerceAtLeast(minWingFloor)), maxWingCap)
                val maxSymmetricWingPx = min(maxLeftSafeWing, maxRightSafeWing)

                val putTextOnLeft =
                    allowSmartLeftSwap &&
                        (item.chipMode == IslandChipMode.TEXT ||
                            item.chipMode == IslandChipMode.CHRONOMETER_UP ||
                            item.chipMode == IslandChipMode.CHRONOMETER_DOWN) &&
                        rightMinWingPx > maxRightSafeWing &&
                        maxLeftSafeWing > maxRightSafeWing

                val finalLeftWingPx: Float
                val finalRightWingPx: Float
                val isContentClamped: Boolean
                val usableContentWidthPx: Float
                val pillWidthPx: Float
                val pillLeftPx: Float

                if (putTextOnLeft) {
                    finalLeftWingPx = max(minWingFloor, maxLeftSafeWing)
                    finalRightWingPx = max(minWingFloor, maxRightSafeWing)
                    isContentClamped = rightMinWingPx > finalLeftWingPx
                    usableContentWidthPx =
                        (finalLeftWingPx - cutoutInnerGapPx - rightOuterInsetPx).coerceAtLeast(dp(16f))
                    pillLeftPx = holeLeft - finalLeftWingPx
                    pillWidthPx = (holeRight + finalRightWingPx) - pillLeftPx
                } else {
                    val wingWidthPx =
                        ceil(max(minWingFloor, max(leftMinWingPx, rightMinWingPx)))
                            .coerceIn(minWingFloor, max(minWingFloor, maxSymmetricWingPx))
                    finalLeftWingPx = wingWidthPx
                    finalRightWingPx = wingWidthPx
                    isContentClamped = rightMinWingPx > wingWidthPx
                    usableContentWidthPx =
                        (wingWidthPx - cutoutInnerGapPx - rightOuterInsetPx).coerceAtLeast(dp(16f))
                    pillWidthPx = wingWidthPx * 2f + holeWidthPx
                    pillLeftPx = cutout.centerX - pillWidthPx * 0.5f
                }

                return SymmetricCapsuleSpec(
                    pillLeftPx = pillLeftPx,
                    pillTopPx = pillTopPx,
                    pillWidthPx = pillWidthPx,
                    pillHeightPx = pillHeightPx,
                    leftWingWidthPx = finalLeftWingPx,
                    rightWingWidthPx = finalRightWingPx,
                    wingWidthPx = max(finalLeftWingPx, finalRightWingPx),
                    holeWidthPx = holeWidthPx,
                    leftVisualKind = leftKind,
                    leftBadgeSizePx = leftBadgeSizePx,
                    leftInnerCornerPx = leftInnerCornerPx,
                    leftOuterInsetPx = leftOuterInsetPx,
                    leftCutoutGapPx = cutoutInnerGapPx,
                    iconNudgeXPx = nudgeXPx,
                    iconNudgeYPx = nudgeYPx,
                    rightOuterInsetPx = rightOuterInsetPx,
                    rightCutoutGapPx = cutoutInnerGapPx,
                    usableRightContentWidthPx = usableContentWidthPx,
                    isRightContentClamped = isContentClamped,
                    isTextPlacedOnLeft = putTextOnLeft,
                    mode = HorizontalPillMode.SYMMETRIC_AROUND_HOLE,
                    dropletOnLeft = false,
                )
            }
        }
    }

    private fun computeTrailingCharacterOpticalBearing(text: String, density: Float): Float {
        val trimmed = text.trimEnd()
        if (trimmed.isEmpty()) return 0f
        val last = trimmed.last()
        return when {
            isCjkIdeograph(last) -> 1.7f * density
            last == '1' -> -0.6f * density
            last == '%' || last == '0' || last == '8' || last == ')' || last == 's' -> 0.2f * density
            last.isDigit() -> 0.6f * density
            else -> 1.0f * density
        }
    }

    private fun isCjkIdeograph(ch: Char): Boolean {
        val code = ch.code
        return (code in 0x4E00..0x9FFF) ||
            (code in 0x3400..0x4DBF) ||
            (code in 0xF900..0xFAFF)
    }
}

@Composable
fun IslandText(
    text: String,
    color: Color = MaterialTheme.colorScheme.onSurface,
    fontSize: TextUnit = 13.sp,
    fontWeight: FontWeight = FontWeight.Medium,
    styleOverride: TextStyle? = null,
    maxLines: Int = 1,
    softWrap: Boolean = maxLines > 1,
    overflow: TextOverflow = TextOverflow.Ellipsis,
    tabularNums: Boolean = false,
    letterSpacing: TextUnit =
        if (tabularNums) 0.sp else if (fontSize.value < 11.5f) (-0.35).sp else (-0.15).sp,
    textAlign: TextAlign = TextAlign.Start,
    modifier: Modifier = Modifier,
) {
    val fallbackFontFamily = MaterialTheme.typography.labelLarge.fontFamily
    val base =
        styleOverride
            ?: MaterialTheme.typography.labelLarge.copy(
                fontSize = fontSize,
                fontWeight = fontWeight,
            )
    BasicText(
        text = text,
        maxLines = maxLines,
        softWrap = softWrap,
        overflow = overflow,
        modifier = modifier,
        style =
            base.merge(
                TextStyle(
                    color = color,
                    fontFamily = base.fontFamily ?: fallbackFontFamily,
                    textAlign = textAlign,
                    letterSpacing = if (styleOverride != null && !tabularNums) base.letterSpacing else letterSpacing,
                    fontFeatureSettings = if (tabularNums) "tnum" else base.fontFeatureSettings,
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                    lineHeightStyle =
                        LineHeightStyle(
                            alignment = LineHeightStyle.Alignment.Center,
                            trim = LineHeightStyle.Trim.Both,
                            mode = LineHeightStyle.Mode.Tight,
                        ),
                )
            ),
    )
}

@Composable
fun LiveChronometerText(
    baseElapsedRealtimeMs: Long,
    isCountDown: Boolean,
    color: Color,
    fontSize: TextUnit = 13.sp,
    fontWeight: FontWeight = FontWeight.SemiBold,
    styleOverride: TextStyle? = null,
    overflow: TextOverflow = TextOverflow.Clip,
    modifier: Modifier = Modifier,
) {
    var nowElapsed by remember(baseElapsedRealtimeMs) {
        mutableLongStateOf(SystemClock.elapsedRealtime())
    }
    LaunchedEffect(baseElapsedRealtimeMs, isCountDown) {
        while (true) {
            val now = SystemClock.elapsedRealtime()
            nowElapsed = now
            val delta = if (isCountDown) max(0L, baseElapsedRealtimeMs - now) else max(0L, now - baseElapsedRealtimeMs)
            val delayMs =
                if (isCountDown) {
                    if (delta == 0L) 60_000L else ((delta - 1L) % 1000L) + 16L
                } else {
                    (1000L - (delta % 1000L)).coerceIn(50L, 1000L) + 16L
                }
            delay(delayMs)
        }
    }
    val deltaMs =
        if (isCountDown) max(0L, baseElapsedRealtimeMs - nowElapsed)
        else max(0L, nowElapsed - baseElapsedRealtimeMs)
    val totalSec = deltaMs / 1000L
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    val formatted =
        if (hrs > 0L) String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
        else String.format(Locale.US, "%02d:%02d", mins, secs)

    IslandText(
        text = formatted,
        color = color,
        fontSize = fontSize,
        fontWeight = fontWeight,
        styleOverride = styleOverride,
        maxLines = 1,
        softWrap = false,
        overflow = overflow,
        tabularNums = true,
        modifier = modifier,
    )
}

private val SilentSpectrum = FloatArray(6)

internal val LocalIslandAudioSpectrumFlow =
    staticCompositionLocalOf<StateFlow<FloatArray>?> { null }

@Composable
fun MusicWaveformBars(
    isPlaying: Boolean,
    spectrumLevels: FloatArray = SilentSpectrum,
    accentColor: Color,
    barCount: Int = 6,
    barWidth: Dp = 2.10.dp,
    maxBarHeight: Dp = 15.6.dp,
    modifier: Modifier = Modifier,
) {
    val spectrumFlow = LocalIslandAudioSpectrumFlow.current
    val renderedLevels = remember(barCount) { FloatArray(barCount) }
    val frameTick = remember { mutableIntStateOf(0) }
    val hostView = LocalView.current
    val latestPlaying by rememberUpdatedState(isPlaying)
    val latestSpectrum by rememberUpdatedState(spectrumLevels)

    // Draw-only 0-recomposition waveform animation synced to display VSync.
    LaunchedEffect(isPlaying, barCount, spectrumFlow) {
        var prevNanos = 0L
        while (true) {
            val nowNanos = withFrameNanos { it }
            val dtSec =
                if (prevNanos == 0L) {
                    val refreshHz = (hostView.display?.refreshRate ?: 60f).coerceIn(30f, 240f)
                    1f / refreshHz
                } else {
                    ((nowNanos - prevNanos) * 1e-9f).coerceIn(0.001f, 0.050f)
                }
            prevNanos = nowNanos

            val playing = latestPlaying
            val targets = spectrumFlow?.value ?: latestSpectrum
            var anyNonZero = false
            var anyChanged = false

            for (i in 0 until barCount) {
                val target =
                    if (playing && i < targets.size) targets[i].coerceIn(0f, 1f) else 0f
                val cur = renderedLevels[i]
                val tau =
                    when {
                        target > cur -> 0.030f
                        playing -> 0.068f
                        else -> 0.260f
                    }
                val blend = 1f - exp(-dtSec / tau)
                val next = cur + (target - cur) * blend
                val settled = if (target == 0f && next < 0.003f) 0f else next
                if (kotlin.math.abs(settled - cur) > 0.0005f) {
                    renderedLevels[i] = settled
                    anyChanged = true
                }
                if (settled > 0.003f) {
                    anyNonZero = true
                }
            }
            if (anyChanged) {
                frameTick.intValue = frameTick.intValue + 1
            }

            if (!playing && !anyNonZero) {
                break
            }
        }
    }

    val animatedAccentState = animateColorAsState(targetValue = accentColor, label = "aviumWaveformAccent")
    val barGap = 1.9.dp
    val totalWidth = barWidth * barCount + barGap * (barCount - 1).coerceAtLeast(0)

    Box(
        modifier =
            modifier
                .width(totalWidth)
                .height(maxBarHeight)
                .drawBehind {
                    // Read frameTick in Draw phase only (0 Composition/Layout work per frame)
                    val unusedTick = frameTick.intValue
                    if (unusedTick < 0) return@drawBehind
                    val tint = animatedAccentState.value
                    val bwPx = barWidth.toPx()
                    val gapPx = barGap.toPx()
                    val minH = 2.2.dp.toPx()
                    val maxH = size.height.coerceAtLeast(minH)
                    val dynH = (maxH - minH).coerceAtLeast(1f)
                    val corner = CornerRadius(bwPx * 0.5f, bwPx * 0.5f)
                    val playingNow = latestPlaying
                    for (i in 0 until barCount) {
                        val lvl = renderedLevels[i].coerceIn(0f, 1f)
                        val bh = minH + dynH * lvl
                        val barAlpha =
                            if (!playingNow && lvl < 0.02f) 0.52f
                            else (0.90f + 0.10f * lvl).coerceIn(0.52f, 1.0f)
                        val x = i * (bwPx + gapPx)
                        val y = (size.height - bh) * 0.5f
                        drawRoundRect(
                            color = tint.copy(alpha = barAlpha),
                            topLeft = Offset(x, y),
                            size = Size(bwPx, bh),
                            cornerRadius = corner,
                        )
                    }
                }
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun IslandM3ELoadingIndicator(
    accentColor: Color,
    size: Dp = 25.dp,
    modifier: Modifier = Modifier,
) {
    LoadingIndicator(
        modifier = modifier.size(size),
        color = accentColor,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun IslandM3ECircularProgress(
    fraction: Float,
    accentColor: Color,
    size: Dp,
    strokeWidth: Dp = 2.4.dp,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val clamped = fraction.coerceIn(0f, 1f)
    val animatedProgress by
        animateFloatAsState(
            targetValue = clamped,
            animationSpec = WavyProgressIndicatorDefaults.ProgressAnimationSpec,
            label = "islandM3ECircularProgress",
        )
    val strokePx = with(density) { strokeWidth.toPx() }
    val ringStroke =
        remember(strokePx) { Stroke(width = strokePx, cap = StrokeCap.Round) }
    val wavelengthDp = (size * 0.32f).coerceIn(6.8.dp, 10.5.dp)

    CircularWavyProgressIndicator(
        progress = { animatedProgress },
        modifier = modifier.size(size),
        color = accentColor,
        trackColor = accentColor.copy(alpha = 0.24f),
        stroke = ringStroke,
        trackStroke = ringStroke,
        gapSize = 2.2.dp,
        amplitude = { p -> if (p <= 0.04f || p >= 0.98f) 0f else 1f },
        wavelength = wavelengthDp,
        waveSpeed = wavelengthDp,
    )
}

@Composable
fun DrawableOrBitmapBadge(
    bitmap: Bitmap?,
    drawable: Drawable?,
    accentColor: Color,
    style: IslandTemplateStyle,
    size: Dp,
    cornerRadius: Dp = size / 2,
    tintSmallDrawable: Boolean = true,
    progressRingFraction: Float? = null,
    modifier: Modifier = Modifier,
) {
    val displayBitmap =
        remember(bitmap, drawable) {
            bitmap ?: drawableToBitmapCached(drawable, 96)
        }
    val isFullArt = bitmap != null

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        if (progressRingFraction != null) {
            IslandM3ECircularProgress(
                fraction = progressRingFraction,
                accentColor = accentColor,
                size = size,
                strokeWidth = 2.0.dp,
            )
        }

        val innerSize =
            if (progressRingFraction != null) {
                if (isFullArt) (size * 0.64f).coerceIn(11.dp, (size - 8.6.dp).coerceAtLeast(11.dp))
                else (size * 0.56f).coerceIn(11.dp, (size - 9.8.dp).coerceAtLeast(11.dp))
            } else {
                size
            }
        if (displayBitmap != null) {
            val rememberedImageBitmap = remember(displayBitmap) { displayBitmap.asImageBitmap() }
            Image(
                bitmap = rememberedImageBitmap,
                contentDescription = null,
                contentScale = if (isFullArt) ContentScale.Crop else ContentScale.Fit,
                colorFilter =
                    if (!isFullArt && tintSmallDrawable) ColorFilter.tint(accentColor) else null,
                modifier =
                    Modifier.size(innerSize)
                        .clip(
                            if (isFullArt) {
                                RoundedCornerShape(cornerRadius)
                            } else {
                                RoundedCornerShape(2.dp)
                            }
                        ),
            )
        } else {
            Box(
                modifier =
                    Modifier.size(innerSize * 0.55f)
                        .clip(CircleShape)
                        .background(accentColor)
            )
        }
    }
}

/**
 * Android 17 Promoted Notification (`notification_template_promoted_progress.xml`) styled in
 * Material 3 Expressive: optional flanking start/end tonal icon containers + 10.dp thick
 * pill-capped segmented track with expressive gap separation and floating tracker badge.
 */
@Composable
fun SegmentedProgressBar(
    progressData: IslandProgressData,
    palette: IslandM3EPalette,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "M3EIndetProgress")
    val shimmer by
        transition.animateFloat(
            initialValue = -0.25f,
            targetValue = 1.25f,
            animationSpec =
                infiniteRepeatable(
                    animation = tween(1150, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                ),
            label = "shimmerX",
        )

    val trackerImage = remember(progressData.trackerBitmap) {
        progressData.trackerBitmap?.asImageBitmap()
    }
    val startImage = remember(progressData.startBitmap) {
        progressData.startBitmap?.asImageBitmap()
    }
    val endImage = remember(progressData.endBitmap) {
        progressData.endBitmap?.asImageBitmap()
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (startImage != null) {
            Box(
                modifier =
                    Modifier.size(26.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = startImage,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
        }

        Box(
            modifier = Modifier.weight(1f).height(26.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Canvas(modifier = Modifier.fillMaxWidth().height(26.dp)) {
                if (size.width <= 16f) return@Canvas
                val trackH = 9.5.dp.toPx()
                val cy = size.height / 2f
                val sideInset = if (trackerImage != null) 10.dp.toPx() else 5.dp.toPx()
                val trackLeft = sideInset
                val trackRight = (size.width - sideInset).coerceAtLeast(trackLeft + 10f)
                val trackW = trackRight - trackLeft
                val gapPx = 4.dp.toPx()
                val pillRadius = CornerRadius(trackH / 2f, trackH / 2f)

                if (progressData.indeterminate) {
                    drawRoundRect(
                        color = palette.surfaceContainerHighest,
                        topLeft = Offset(trackLeft, cy - trackH / 2f),
                        size = Size(trackW, trackH),
                        cornerRadius = pillRadius,
                    )
                    val barW = trackW * 0.38f
                    val sLeft = (trackLeft + shimmer * trackW - barW / 2f).coerceIn(trackLeft, trackRight)
                    val sRight = (trackLeft + shimmer * trackW + barW / 2f).coerceIn(trackLeft, trackRight)
                    if (sRight - sLeft > 4f) {
                        drawRoundRect(
                            color = palette.primary,
                            topLeft = Offset(sLeft, cy - trackH / 2f),
                            size = Size(sRight - sLeft, trackH),
                            cornerRadius = pillRadius,
                        )
                    }
                    return@Canvas
                }

                val totalWeight =
                    progressData.segments.sumOf { it.weight.toDouble() }.toFloat().coerceAtLeast(1f)
                val segCount = progressData.segments.size
                val totalGaps = gapPx * max(0, segCount - 1)
                val usableW = (trackW - totalGaps).coerceAtLeast(10f)
                val progressX = trackLeft + trackW * progressData.fraction

                var cursorX = trackLeft
                for ((idx, seg) in progressData.segments.withIndex()) {
                    val segW = usableW * (seg.weight / totalWeight)
                    val segColor =
                        if (segCount == 1 && progressData.styledByProgress) palette.primary
                        else Color(seg.colorArgb)

                    if (progressData.styledByProgress && segCount == 1) {
                        // M3E split-pill progress with distinct active & remaining capsules
                        val fillW = (progressX - cursorX).coerceIn(0f, segW)
                        val splitGap = if (fillW > 4f && segW - fillW > 4f) 3.5.dp.toPx() else 0f
                        if (fillW > 1.5f) {
                            drawRoundRect(
                                color = segColor,
                                topLeft = Offset(cursorX, cy - trackH / 2f),
                                size = Size((fillW - splitGap * 0.5f).coerceAtLeast(2f), trackH),
                                cornerRadius = pillRadius,
                            )
                        }
                        val remStart = cursorX + fillW + splitGap * 0.5f
                        val remW = (cursorX + segW) - remStart
                        if (remW > 1.5f) {
                            drawRoundRect(
                                color = palette.surfaceContainerHighest,
                                topLeft = Offset(remStart, cy - trackH / 2f),
                                size = Size(remW, trackH),
                                cornerRadius = pillRadius,
                            )
                        }
                    } else {
                        val isFuture = cursorX > progressX + 2f
                        drawRoundRect(
                            color = if (isFuture) segColor.copy(alpha = 0.26f) else segColor,
                            topLeft = Offset(cursorX, cy - trackH / 2f),
                            size = Size(segW, trackH),
                            cornerRadius = pillRadius,
                        )
                    }
                    cursorX += segW + if (idx < segCount - 1) gapPx else 0f
                }

                for (pt in progressData.points) {
                    val px = trackLeft + trackW * pt.fraction
                    drawCircle(
                        color = palette.cardSurface,
                        radius = 5.2.dp.toPx(),
                        center = Offset(px, cy),
                    )
                    drawCircle(
                        color = Color(pt.colorArgb),
                        radius = 3.4.dp.toPx(),
                        center = Offset(px, cy),
                    )
                }

                if (trackerImage != null) {
                    val d = 24.dp.toPx().toInt()
                    drawCircle(
                        color = palette.cardSurface,
                        radius = 13.dp.toPx(),
                        center = Offset(progressX, cy),
                    )
                    drawImage(
                        image = trackerImage,
                        dstOffset = IntOffset((progressX - d / 2f).toInt(), (cy - d / 2f).toInt()),
                        dstSize = IntSize(d, d),
                    )
                } else {
                    drawCircle(
                        color = palette.cardSurface,
                        radius = 7.5.dp.toPx(),
                        center = Offset(progressX, cy),
                    )
                    drawCircle(
                        color = palette.primary,
                        radius = 5.2.dp.toPx(),
                        center = Offset(progressX, cy),
                    )
                }
            }
        }

        if (endImage != null) {
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier =
                    Modifier.size(26.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(palette.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    bitmap = endImage,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

private const val MAX_DRAWABLE_BITMAP_CACHE_ENTRIES = 48
private val drawableBitmapCache = WeakHashMap<Drawable, Pair<Int, Bitmap>>()

internal fun drawableToBitmapCached(d: Drawable?, maxPx: Int): Bitmap? {
    if (d == null) return null
    if (d is BitmapDrawable && d.bitmap != null && !d.bitmap.isRecycled) return d.bitmap
    synchronized(drawableBitmapCache) {
        drawableBitmapCache[d]?.let { (cachedMax, bmp) ->
            if (cachedMax == maxPx && !bmp.isRecycled) return bmp
        }
    }
    return try {
        val copy = d.constantState?.newDrawable()?.mutate() ?: d.mutate()
        val w = copy.intrinsicWidth.takeIf { it > 0 } ?: maxPx
        val h = copy.intrinsicHeight.takeIf { it > 0 } ?: maxPx
        val bmp = Bitmap.createBitmap(w.coerceAtMost(maxPx), h.coerceAtMost(maxPx), Bitmap.Config.ARGB_8888)
        val c = AndroidCanvas(bmp)
        copy.setBounds(0, 0, bmp.width, bmp.height)
        copy.draw(c)
        synchronized(drawableBitmapCache) {
            if (drawableBitmapCache.size >= MAX_DRAWABLE_BITMAP_CACHE_ENTRIES) {
                drawableBitmapCache.clear()
            }
            drawableBitmapCache[d] = maxPx to bmp
        }
        bmp
    } catch (_: Throwable) {
        null
    }
}

/**
 * Splits a compact chip string into smart upright vertical lines for Landscape Vertical Island:
 * - CJK characters stack 1 per line upright ("7分钟" -> ["7", "分", "钟"])
 * - Short ASCII/numeric tokens stay grouped upright up to 3 chars ("改至 B12" -> ["改", "至", "B12"],
 *   "00:15" -> ["00", ":", "15"]) so times, percentages, and gate codes stay effortlessly readable
 *   inside a 35.5dp vertical capsule.
 */
fun splitVerticalChipLines(raw: String): List<String> {
    if (raw.isBlank()) return emptyList()
    val lines = ArrayList<String>(6)
    val asciiBuf = StringBuilder()
    for (ch in raw) {
        if (ch.isWhitespace()) {
            if (asciiBuf.isNotEmpty()) {
                lines.add(asciiBuf.toString())
                asciiBuf.setLength(0)
            }
            continue
        }
        if (ch == ':') {
            if (asciiBuf.isNotEmpty()) {
                lines.add(asciiBuf.toString())
                asciiBuf.setLength(0)
            }
            lines.add(":")
            continue
        }
        val isAsciiToken =
            ch in '0'..'9' || ch in 'A'..'Z' || ch in 'a'..'z' || ch == '%' || ch == '.'
        if (isAsciiToken) {
            asciiBuf.append(ch)
            if (asciiBuf.length >= 3) {
                lines.add(asciiBuf.toString())
                asciiBuf.setLength(0)
            }
        } else {
            if (asciiBuf.isNotEmpty()) {
                lines.add(asciiBuf.toString())
                asciiBuf.setLength(0)
            }
            lines.add(ch.toString())
        }
    }
    if (asciiBuf.isNotEmpty()) {
        lines.add(asciiBuf.toString())
    }
    return lines.take(16)
}

/**
 * Single-line compact chip text that automatically switches to smooth Apple-style continuous
 * marquee scrolling with soft edge fade gradients ONLY when the text exceeds the available slot
 * width. When the text fits normally, renders with zero fade and zero animation overhead.
 */
@Composable
fun MarqueeIslandText(
    text: String,
    color: Color = MaterialTheme.colorScheme.onSurface,
    fontSize: TextUnit = 13.sp,
    fontWeight: FontWeight = FontWeight.SemiBold,
    tabularNums: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val gapPx = with(density) { 28.dp.roundToPx() }
    val scrollOffset = remember(text) { Animatable(0f) }
    var measuredTextW by remember(text) { mutableIntStateOf(0) }
    var measuredViewportW by remember(text) { mutableIntStateOf(0) }

    LaunchedEffect(text, measuredTextW, measuredViewportW) {
        scrollOffset.snapTo(0f)
        if (measuredTextW > measuredViewportW + 1 && measuredViewportW > 0) {
            val loopDist = (measuredTextW + gapPx).toFloat()
            val speedPxPerSec = with(density) { 34.dp.toPx() }.coerceAtLeast(30f)
            val durationMs = ((loopDist / speedPxPerSec) * 1000f).roundToInt().coerceAtLeast(1800)
            while (true) {
                delay(1200L)
                scrollOffset.animateTo(
                    targetValue = loopDist,
                    animationSpec = tween(durationMillis = durationMs, easing = LinearEasing),
                )
                scrollOffset.snapTo(0f)
            }
        }
    }

    val isOverflowing = measuredTextW > measuredViewportW + 1 && measuredViewportW > 0

    Layout(
        content = {
            IslandText(
                text = text,
                color = color,
                fontSize = fontSize,
                fontWeight = fontWeight,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                tabularNums = tabularNums,
            )
            IslandText(
                text = text,
                color = color,
                fontSize = fontSize,
                fontWeight = fontWeight,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
                tabularNums = tabularNums,
            )
        },
        modifier =
            modifier
                .clipToBounds()
                .then(
                    if (isOverflowing) {
                        Modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                            .drawWithContent {
                                drawContent()
                                if (size.width > 1f) {
                                    val fadePx = min(14.dp.toPx(), size.width * 0.24f)
                                    val fadeFrac = (fadePx / size.width).coerceIn(0.02f, 0.35f)
                                    val loopDist = (measuredTextW + gapPx).toFloat().coerceAtLeast(1f)
                                    val off = scrollOffset.value
                                    val leftFade =
                                        min(
                                            (off / fadePx.coerceAtLeast(1f)).coerceIn(0f, 1f),
                                            ((loopDist - off) / fadePx.coerceAtLeast(1f)).coerceIn(0f, 1f),
                                        )
                                    drawRect(
                                        brush =
                                            Brush.horizontalGradient(
                                                0f to Color.Black.copy(alpha = 1f - leftFade),
                                                fadeFrac to Color.Black,
                                                (1f - fadeFrac) to Color.Black,
                                                1f to Color.Transparent,
                                            ),
                                        blendMode = BlendMode.DstIn,
                                    )
                                }
                            }
                    } else {
                        Modifier
                    }
                ),
    ) { measurables, constraints ->
        val loose =
            Constraints(
                minWidth = 0,
                maxWidth = Constraints.Infinity,
                minHeight = 0,
                maxHeight = constraints.maxHeight,
            )
        val first = measurables[0].measure(loose)
        val viewportW =
            if (constraints.hasBoundedWidth) min(first.width, constraints.maxWidth)
            else first.width
        val overflowing = first.width > viewportW + 1 && viewportW > 0
        if (measuredTextW != first.width) measuredTextW = first.width
        if (measuredViewportW != viewportW) measuredViewportW = viewportW
        val second = if (overflowing) measurables[1].measure(loose) else null
        layout(viewportW.coerceAtLeast(1), first.height.coerceAtLeast(1)) {
            if (overflowing && second != null) {
                val off = scrollOffset.value.roundToInt()
                first.place(-off, 0)
                second.place(-off + first.width + gapPx, 0)
            } else {
                first.place(0, 0)
            }
        }
    }
}

@Composable
fun VerticalCompactChipText(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val lines = remember(text) { splitVerticalChipLines(text) }
    val density = LocalDensity.current
    val gapPx = with(density) { 18.dp.roundToPx() }
    val scrollOffset = remember(text) { Animatable(0f) }
    var measuredContentH by remember(text) { mutableIntStateOf(0) }
    var measuredViewportH by remember(text) { mutableIntStateOf(0) }

    LaunchedEffect(text, measuredContentH, measuredViewportH) {
        scrollOffset.snapTo(0f)
        if (measuredContentH > measuredViewportH + 1 && measuredViewportH > 0) {
            val loopDist = (measuredContentH + gapPx).toFloat()
            val speedPxPerSec = with(density) { 26.dp.toPx() }.coerceAtLeast(24f)
            val durationMs = ((loopDist / speedPxPerSec) * 1000f).roundToInt().coerceAtLeast(1800)
            while (true) {
                delay(1200L)
                scrollOffset.animateTo(
                    targetValue = loopDist,
                    animationSpec = tween(durationMillis = durationMs, easing = LinearEasing),
                )
                scrollOffset.snapTo(0f)
            }
        }
    }

    val isOverflowing = measuredContentH > measuredViewportH + 1 && measuredViewportH > 0

    val columnContent: @Composable () -> Unit = {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
        ) {
            for (seg in lines) {
                val sp =
                    when {
                        seg.length >= 3 -> 10.2.sp
                        seg.length == 2 -> 11.4.sp
                        else -> 12.0.sp
                    }
                val lh = (sp.value * 1.20f).sp
                IslandText(
                    text = seg,
                    color = color,
                    fontSize = sp,
                    fontWeight = FontWeight.SemiBold,
                    styleOverride =
                        MaterialTheme.typography.labelSmall.copy(
                            fontSize = sp,
                            lineHeight = lh,
                            fontWeight = FontWeight.SemiBold,
                        ),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                    tabularNums = seg.any { it.isDigit() },
                )
            }
        }
    }

    Layout(
        content = {
            columnContent()
            columnContent()
        },
        modifier =
            modifier
                .clipToBounds()
                .then(
                    if (isOverflowing) {
                        Modifier.graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                            .drawWithContent {
                                drawContent()
                                if (size.height > 1f) {
                                    val fadePx = min(12.dp.toPx(), size.height * 0.24f)
                                    val fadeFrac = (fadePx / size.height).coerceIn(0.02f, 0.35f)
                                    val loopDist = (measuredContentH + gapPx).toFloat().coerceAtLeast(1f)
                                    val off = scrollOffset.value
                                    val topFade =
                                        min(
                                            (off / fadePx.coerceAtLeast(1f)).coerceIn(0f, 1f),
                                            ((loopDist - off) / fadePx.coerceAtLeast(1f)).coerceIn(0f, 1f),
                                        )
                                    drawRect(
                                        brush =
                                            Brush.verticalGradient(
                                                0f to Color.Black.copy(alpha = 1f - topFade),
                                                fadeFrac to Color.Black,
                                                (1f - fadeFrac) to Color.Black,
                                                1f to Color.Transparent,
                                            ),
                                        blendMode = BlendMode.DstIn,
                                    )
                                }
                            }
                    } else {
                        Modifier
                    }
                ),
    ) { measurables, constraints ->
        val loose =
            Constraints(
                minWidth = 0,
                maxWidth = constraints.maxWidth,
                minHeight = 0,
                maxHeight = Constraints.Infinity,
            )
        val first = measurables[0].measure(loose)
        val viewportH =
            if (constraints.hasBoundedHeight) min(first.height, constraints.maxHeight)
            else first.height
        val overflowing = first.height > viewportH + 1 && viewportH > 0
        if (measuredContentH != first.height) measuredContentH = first.height
        if (measuredViewportH != viewportH) measuredViewportH = viewportH
        val second = if (overflowing) measurables[1].measure(loose) else null
        layout(first.width.coerceAtLeast(1), viewportH.coerceAtLeast(1)) {
            if (overflowing && second != null) {
                val off = scrollOffset.value.roundToInt()
                first.place(0, -off)
                second.place(0, -off + first.height + gapPx)
            } else {
                first.place(0, 0)
            }
        }
    }
}

@Composable
fun VerticalLiveChronometerText(
    baseElapsedRealtimeMs: Long,
    isCountDown: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
    var nowMs by remember(baseElapsedRealtimeMs) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(baseElapsedRealtimeMs, isCountDown) {
        while (true) {
            val now = SystemClock.elapsedRealtime()
            nowMs = now
            val delta = if (isCountDown) max(0L, baseElapsedRealtimeMs - now) else max(0L, now - baseElapsedRealtimeMs)
            val totalMin = (delta / 1000L) / 60L
            val delayMs =
                if (totalMin >= 60L) {
                    if (isCountDown) ((delta - 1L) % 60_000L) + 50L
                    else (60_000L - (delta % 60_000L)).coerceIn(250L, 60_000L) + 50L
                } else {
                    if (isCountDown) {
                        if (delta == 0L) 60_000L else ((delta - 1L) % 1000L) + 16L
                    } else {
                        (1000L - (delta % 1000L)).coerceIn(50L, 1000L) + 16L
                    }
                }
            delay(delayMs)
        }
    }
    val deltaMs =
        if (isCountDown) max(0L, baseElapsedRealtimeMs - nowMs)
        else max(0L, nowMs - baseElapsedRealtimeMs)
    val totalSec = deltaMs / 1000L
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    val formatted =
        if (mins >= 60L) {
            val hrs = mins / 60L
            val remMin = mins % 60L
            String.format(Locale.US, "%d:%02d", hrs, remMin)
        } else {
            String.format(Locale.US, "%02d:%02d", mins, secs)
        }
    VerticalCompactChipText(
        text = formatted,
        color = color,
        modifier = modifier,
    )
}
