package com.streamforge.cloudstream

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Exact 1:1 Kotlin port of Web `src/lib/pipGeometry.ts` for the native YouTube-style
 * top-docked player, drag-to-minimize mini floating card, rubber-band edge resistance,
 * portrait fullscreen pull-down transition, and docked detail drawer geometry.
 *
 * All coordinates and dimensions are expressed in logical dp (1:1 with Web CSS px).
 */
data class NativePipRect(
    val x: Float,
    val y: Float,
    val width: Float,
)

data class NativeViewportSize(
    val width: Float,
    val height: Float,
)

data class NativeYoutubeTransitionFrame(
    val x: Float,
    val y: Float,
    val width: Float,
    val videoHeight: Float,
    val headerHeight: Float,
    val totalHeight: Float,
    val borderRadius: Float,
    val shadowOpacity: Float,
    val rightEdge: Float,
)

data class NativeCompanionListMotion(
    val translateY: Float,
    val opacity: Float,
    val interactive: Boolean,
)

data class NativeMiniPipBounds(
    val minX: Float,
    val maxX: Float,
    val minY: Float,
    val maxY: Float,
    val width: Float,
    val totalHeight: Float,
)

data class NativePortraitFullscreenFrame(
    val x: Float,
    val y: Float,
    val width: Float,
    val height: Float,
    val backdropOpacity: Float,
    val topCurtainOffset: Float,
    val sheetTranslateY: Float,
    val sheetScale: Float,
    val sheetOpacity: Float,
    val sheetInteractive: Boolean,
)

object NativeYoutubeGeometry {
    const val PIP_MIN_WIDTH = 140f
    const val PIP_MAX_WIDTH = 760f
    const val PIP_SAFE_MARGIN = 8f
    const val PIP_DEFAULT_HEADER_HEIGHT = 0f

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    fun clamp01(value: Float): Float {
        if (!value.isFinite()) return 0f
        return value.coerceIn(0f, 1f)
    }

    fun sanitizeAspectRatio(videoWidth: Int, videoHeight: Int): Float {
        if (videoWidth <= 0 || videoHeight <= 0) return 16f / 9f
        val raw = videoWidth.toFloat() / videoHeight.toFloat()
        return if (raw.isFinite()) raw.coerceIn(0.45f, 2.8f) else 16f / 9f
    }

    fun formatAspectRatioLabel(videoWidth: Int, videoHeight: Int): String {
        if (videoWidth <= 0 || videoHeight <= 0) return ""
        val ratio = videoWidth.toFloat() / videoHeight.toFloat()
        val presets = listOf(
            (16f / 9f) to "16:9",
            (4f / 3f) to "4:3",
            1f to "1:1",
            (9f / 16f) to "9:16",
            (3f / 4f) to "3:4",
            (21f / 9f) to "21:9",
            (16f / 10f) to "16:10",
        )
        for ((value, label) in presets) {
            if (abs(ratio - value) / value <= 0.06f) return label
        }
        return if (ratio >= 1f) {
            String.format(java.util.Locale.US, "%.1f:1", ratio)
        } else {
            String.format(java.util.Locale.US, "1:%.1f", 1f / ratio)
        }
    }

    fun getMaxPipWidth(
        viewport: NativeViewportSize,
        aspectRatio: Float,
        headerHeight: Float = PIP_DEFAULT_HEADER_HEIGHT,
    ): Float {
        val safeRatio = (if (aspectRatio.isFinite() && aspectRatio > 0f) aspectRatio else 16f / 9f).coerceIn(0.45f, 2.8f)
        val maxByW = max(PIP_MIN_WIDTH, viewport.width - PIP_SAFE_MARGIN * 2f)
        val availH = max(90f, viewport.height - PIP_SAFE_MARGIN * 2f - headerHeight)
        val maxByH = max(PIP_MIN_WIDTH, availH * safeRatio)
        return floor(min(PIP_MAX_WIDTH, min(maxByW, maxByH)))
    }

    fun clampPipRect(
        rect: NativePipRect,
        viewport: NativeViewportSize,
        aspectRatio: Float,
        headerHeight: Float = PIP_DEFAULT_HEADER_HEIGHT,
        topSafeInset: Float = PIP_SAFE_MARGIN,
        bottomSafeInset: Float = PIP_SAFE_MARGIN,
    ): NativePipRect {
        val safeRatio = (if (aspectRatio.isFinite() && aspectRatio > 0f) aspectRatio else 16f / 9f).coerceIn(0.45f, 2.8f)
        val maxWidth = getMaxPipWidth(viewport, safeRatio, headerHeight)
        val width = rect.width.coerceIn(PIP_MIN_WIDTH, maxWidth).roundToInt().toFloat()
        val totalHeight = (width / safeRatio + headerHeight).roundToInt().toFloat()
        val minX = PIP_SAFE_MARGIN
        val maxX = max(minX, viewport.width - width - PIP_SAFE_MARGIN)
        val minY = max(PIP_SAFE_MARGIN, topSafeInset)
        val maxY = max(minY, viewport.height - totalHeight - max(PIP_SAFE_MARGIN, bottomSafeInset))
        return NativePipRect(
            x = rect.x.coerceIn(minX, maxX).roundToInt().toFloat(),
            y = rect.y.coerceIn(minY, maxY).roundToInt().toFloat(),
            width = width,
        )
    }

    fun getYoutubeExpandedWidth(viewport: NativeViewportSize): Float {
        return if (viewport.width < 1024f) {
            max(PIP_MIN_WIDTH, viewport.width.roundToInt().toFloat())
        } else {
            max(PIP_MIN_WIDTH, min(1040f, (viewport.width - 48f).roundToInt().toFloat()))
        }
    }

    fun getYoutubeMiniWidth(
        viewport: NativeViewportSize,
        aspectRatio: Float,
        headerHeight: Float = PIP_DEFAULT_HEADER_HEIGHT,
        preferredWidth: Float? = null,
    ): Float {
        val safeRatio = (if (aspectRatio.isFinite() && aspectRatio > 0f) aspectRatio else 16f / 9f).coerceIn(0.45f, 2.8f)
        val halfScreenDefault = if (viewport.width < 640f) {
            (viewport.width / 2f).roundToInt().toFloat()
        } else {
            min(340f, (viewport.width / 2f).roundToInt().toFloat())
        }
        val target = if (preferredWidth != null && preferredWidth.isFinite() && preferredWidth >= PIP_MIN_WIDTH) {
            preferredWidth
        } else {
            halfScreenDefault
        }
        val maxWidth = getMaxPipWidth(viewport, safeRatio, headerHeight)
        return target.coerceIn(PIP_MIN_WIDTH, maxWidth).roundToInt().toFloat()
    }

    fun getYoutubeExpandedRect(
        viewport: NativeViewportSize,
        aspectRatio: Float,
        topBarBottom: Float,
        headerHeight: Float = PIP_DEFAULT_HEADER_HEIGHT,
    ): NativeYoutubeTransitionFrame {
        val safeRatio = (if (aspectRatio.isFinite() && aspectRatio > 0f) aspectRatio else 16f / 9f).coerceIn(0.45f, 2.8f)
        val width = getYoutubeExpandedWidth(viewport)
        val maxVideoH = max(140f, ((viewport.height - topBarBottom) * 0.52f).roundToInt().toFloat())
        val rawVideoH = width / safeRatio
        val videoHeight = min(maxVideoH, rawVideoH).roundToInt().toFloat()
        val x = if (viewport.width < 1024f) 0f else ((viewport.width - width) / 2f).roundToInt().toFloat()
        val y = max(0f, topBarBottom.roundToInt().toFloat())
        return NativeYoutubeTransitionFrame(
            x = x,
            y = y,
            width = width,
            videoHeight = videoHeight,
            headerHeight = headerHeight,
            totalHeight = videoHeight + headerHeight,
            borderRadius = 0f,
            shadowOpacity = 0f,
            rightEdge = x + width,
        )
    }

    fun getYoutubeMiniRect(
        viewport: NativeViewportSize,
        aspectRatio: Float,
        headerHeight: Float = PIP_DEFAULT_HEADER_HEIGHT,
        preferredWidth: Float? = null,
        bottomMargin: Float? = null,
        rightMargin: Float? = null,
    ): NativeYoutubeTransitionFrame {
        val safeRatio = (if (aspectRatio.isFinite() && aspectRatio > 0f) aspectRatio else 16f / 9f).coerceIn(0.45f, 2.8f)
        val rMargin = rightMargin ?: if (viewport.width < 640f) 10f else 16f
        val bMargin = bottomMargin ?: if (viewport.width < 640f) 16f else 20f
        val width = getYoutubeMiniWidth(viewport, safeRatio, headerHeight, preferredWidth)
        val videoHeight = (width / safeRatio).roundToInt().toFloat()
        val totalHeight = videoHeight + headerHeight
        val x = max(PIP_SAFE_MARGIN, (viewport.width - width - rMargin).roundToInt().toFloat())
        val y = max(PIP_SAFE_MARGIN, (viewport.height - totalHeight - bMargin).roundToInt().toFloat())
        return NativeYoutubeTransitionFrame(
            x = x,
            y = y,
            width = width,
            videoHeight = videoHeight,
            headerHeight = headerHeight,
            totalHeight = totalHeight,
            borderRadius = 14f,
            shadowOpacity = 1f,
            rightEdge = x + width,
        )
    }

    fun computeYoutubeTransitionFrame(
        progress: Float,
        viewport: NativeViewportSize,
        aspectRatio: Float,
        topBarBottom: Float,
        expandedHeaderHeight: Float = PIP_DEFAULT_HEADER_HEIGHT,
        miniHeaderHeight: Float = PIP_DEFAULT_HEADER_HEIGHT,
        preferredMiniWidth: Float? = null,
        customMiniRect: NativePipRect? = null,
        bottomMargin: Float? = null,
    ): NativeYoutubeTransitionFrame {
        val t = clamp01(progress)
        val safeRatio = (if (aspectRatio.isFinite() && aspectRatio > 0f) aspectRatio else 16f / 9f).coerceIn(0.45f, 2.8f)
        val expanded = getYoutubeExpandedRect(
            viewport = viewport,
            aspectRatio = safeRatio,
            topBarBottom = topBarBottom,
            headerHeight = expandedHeaderHeight,
        )
        val baseMini = getYoutubeMiniRect(
            viewport = viewport,
            aspectRatio = safeRatio,
            headerHeight = miniHeaderHeight,
            preferredWidth = preferredMiniWidth,
            bottomMargin = bottomMargin,
        )
        val mini = if (customMiniRect != null) {
            val clamped = clampPipRect(
                rect = customMiniRect,
                viewport = viewport,
                aspectRatio = safeRatio,
                headerHeight = miniHeaderHeight,
                topSafeInset = topBarBottom + 4f,
                bottomSafeInset = bottomMargin ?: 16f,
            )
            val vh = (clamped.width / safeRatio).roundToInt().toFloat()
            NativeYoutubeTransitionFrame(
                x = clamped.x,
                y = clamped.y,
                width = clamped.width,
                videoHeight = vh,
                headerHeight = miniHeaderHeight,
                totalHeight = vh + miniHeaderHeight,
                borderRadius = 14f,
                shadowOpacity = 1f,
                rightEdge = clamped.x + clamped.width,
            )
        } else {
            baseMini
        }

        val rightProgress = t.toDouble().pow(1.35).toFloat()
        val rightEdge = lerp(expanded.rightEdge, mini.rightEdge, rightProgress)
        val width = lerp(expanded.width, mini.width, t)
        val videoHeight = lerp(expanded.videoHeight, mini.videoHeight, t)
        val headerHeight = lerp(expanded.headerHeight, mini.headerHeight, t)
        val x = if (customMiniRect != null) lerp(expanded.x, mini.x, t) else rightEdge - width
        val y = lerp(expanded.y, mini.y, t)

        return NativeYoutubeTransitionFrame(
            x = x,
            y = y,
            width = width,
            videoHeight = videoHeight,
            headerHeight = headerHeight,
            totalHeight = videoHeight + headerHeight,
            borderRadius = lerp(0f, 14f, t),
            shadowOpacity = clamp01(t * 1.15f),
            rightEdge = x + width,
        )
    }

    fun computeCompanionListMotion(progress: Float): NativeCompanionListMotion {
        val t = clamp01(progress)
        val fadeWindow = 0.42f
        val normFade = clamp01(t / fadeWindow)
        val opacity = if (normFade >= 1f) 0f else max(0f, 1f - normFade)
        val translateY = min(1f, t / 0.72f) * 52f
        return NativeCompanionListMotion(
            translateY = translateY,
            opacity = opacity,
            interactive = t < 0.14f,
        )
    }

    fun applyRubberBand(overshoot: Float, dimension: Float, coeff: Float = 0.52f): Float {
        if (!overshoot.isFinite() || overshoot == 0f) return 0f
        val safeDim = max(60f, dimension)
        val a = abs(overshoot)
        val banded = (safeDim * a * coeff) / (safeDim + a * coeff)
        return if (overshoot < 0f) -banded else banded
    }

    fun getMiniPipBounds(
        rectWidth: Float,
        viewport: NativeViewportSize,
        aspectRatio: Float,
        headerHeight: Float = PIP_DEFAULT_HEADER_HEIGHT,
        topSafeInset: Float = PIP_SAFE_MARGIN,
        bottomSafeInset: Float = PIP_SAFE_MARGIN,
    ): NativeMiniPipBounds {
        val safeRatio = (if (aspectRatio.isFinite() && aspectRatio > 0f) aspectRatio else 16f / 9f).coerceIn(0.45f, 2.8f)
        val maxWidth = getMaxPipWidth(viewport, safeRatio, headerHeight)
        val width = rectWidth.coerceIn(PIP_MIN_WIDTH, maxWidth).roundToInt().toFloat()
        val totalHeight = (width / safeRatio + headerHeight).roundToInt().toFloat()
        val minX = PIP_SAFE_MARGIN
        val maxX = max(minX, viewport.width - width - PIP_SAFE_MARGIN)
        val minY = max(PIP_SAFE_MARGIN, topSafeInset)
        val maxY = max(minY, viewport.height - totalHeight - max(PIP_SAFE_MARGIN, bottomSafeInset))
        return NativeMiniPipBounds(
            minX = minX,
            maxX = maxX,
            minY = minY,
            maxY = maxY,
            width = width,
            totalHeight = totalHeight,
        )
    }

    fun applyRubberBandRect(
        rect: NativePipRect,
        viewport: NativeViewportSize,
        aspectRatio: Float,
        headerHeight: Float = PIP_DEFAULT_HEADER_HEIGHT,
        topSafeInset: Float = PIP_SAFE_MARGIN,
        bottomSafeInset: Float = PIP_SAFE_MARGIN,
    ): NativePipRect {
        val bounds = getMiniPipBounds(rect.width, viewport, aspectRatio, headerHeight, topSafeInset, bottomSafeInset)
        var x = rect.x
        var y = rect.y
        if (x < bounds.minX) {
            x = bounds.minX + applyRubberBand(x - bounds.minX, max(120f, viewport.width * 0.45f))
        } else if (x > bounds.maxX) {
            x = bounds.maxX + applyRubberBand(x - bounds.maxX, max(120f, viewport.width * 0.45f))
        }
        if (y < bounds.minY) {
            y = bounds.minY + applyRubberBand(y - bounds.minY, max(120f, viewport.height * 0.35f))
        } else if (y > bounds.maxY) {
            y = bounds.maxY + applyRubberBand(y - bounds.maxY, max(120f, viewport.height * 0.35f))
        }
        return NativePipRect(x = x, y = y, width = bounds.width)
    }

    fun hasPlayerCrossedScreenCenter(frameY: Float, frameHeight: Float, viewportHeight: Float): Boolean {
        if (!frameY.isFinite() || !frameHeight.isFinite() || !viewportHeight.isFinite()) return false
        return frameY + frameHeight / 2f >= viewportHeight / 2f
    }

    fun hasDrawerCrossedRegionCenter(drawerOffsetY: Float, regionHeight: Float): Boolean {
        if (!drawerOffsetY.isFinite() || !regionHeight.isFinite() || regionHeight <= 0f) return false
        return drawerOffsetY >= regionHeight / 2f
    }

    fun computePortraitFullscreenFrame(
        progress: Float,
        viewport: NativeViewportSize,
        aspectRatio: Float,
        topBarBottom: Float,
    ): NativePortraitFullscreenFrame {
        val t = clamp01(progress)
        val safeRatio = (if (aspectRatio.isFinite() && aspectRatio > 0f) aspectRatio else 16f / 9f).coerceIn(0.45f, 2.8f)
        val docked = getYoutubeExpandedRect(
            viewport = viewport,
            aspectRatio = safeRatio,
            topBarBottom = topBarBottom,
            headerHeight = 0f,
        )
        var fsW = viewport.width
        var fsH = fsW / safeRatio
        if (fsH > viewport.height) {
            fsH = viewport.height
            fsW = fsH * safeRatio
        }
        val fsX = (viewport.width - fsW) / 2f
        val fsY = (viewport.height - fsH) / 2f

        val width = lerp(docked.width, fsW, t)
        val height = lerp(docked.videoHeight, fsH, t)
        val x = lerp(docked.x, fsX, t)
        val y = lerp(docked.y, fsY, t)

        val fadeNorm = clamp01(t / 0.62f)
        val sheetOpacity = if (fadeNorm >= 1f) 0f else max(0f, 1f - fadeNorm.toDouble().pow(1.2).toFloat())
        val sheetScale = lerp(1f, 0.94f, t)
        val sheetTranslateY = lerp(0f, 56f, t)
        val backdropOpacity = clamp01(t * 1.25f).toDouble().pow(0.78).toFloat()

        return NativePortraitFullscreenFrame(
            x = x,
            y = y,
            width = width,
            height = height,
            backdropOpacity = backdropOpacity,
            topCurtainOffset = -topBarBottom * t,
            sheetTranslateY = sheetTranslateY,
            sheetScale = sheetScale,
            sheetOpacity = sheetOpacity,
            sheetInteractive = t < 0.1f,
        )
    }
}
