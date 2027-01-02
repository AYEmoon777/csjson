package com.streamforge.cloudstream

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * Zero-dependency Compose ImageVector icons matching the exact Lucide stroke icons
 * used in the original Web app (24x24 viewBox, 2f round stroke).
 */
object StreamForgeIcons {

    private fun lucideIcon(
        name: String,
        build: ImageVector.Builder.() -> Unit,
    ): ImageVector {
        return ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply(build).build()
    }

    private fun ImageVector.Builder.strokePath(pathData: String, strokeWidth: Float = 2f) {
        val nodes = PathParser().parsePathString(pathData).toNodes()
        addPath(
            pathData = nodes,
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = strokeWidth,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathFillType = PathFillType.NonZero,
        )
    }

    val Network: ImageVector by lazy {
        lucideIcon("Network") {
            strokePath("M10 16h4v4h-4z")
            strokePath("M16 16h6v6h-6z")
            strokePath("M2 16h6v6H2z")
            strokePath("M9 2h6v6H9z")
            strokePath("M5 16v-3a1 1 0 0 1 1-1h12a1 1 0 0 1 1 1v3")
            strokePath("M12 12V8")
        }
    }

    val Upload: ImageVector by lazy {
        lucideIcon("Upload") {
            strokePath("M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4")
            strokePath("M17 8l-5-5-5 5")
            strokePath("M12 3v12")
        }
    }

    val Download: ImageVector by lazy {
        lucideIcon("Download") {
            strokePath("M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4")
            strokePath("M7 10l5 5 5-5")
            strokePath("M12 15V3")
        }
    }

    val Play: ImageVector by lazy {
        lucideIcon("Play") {
            strokePath("M6 4l14 8-14 8V4z")
        }
    }

    val Trash: ImageVector by lazy {
        lucideIcon("Trash") {
            strokePath("M3 6h18")
            strokePath("M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6")
            strokePath("M8 6V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2")
            strokePath("M10 11v6")
            strokePath("M14 11v6")
        }
    }

    val Wrench: ImageVector by lazy {
        lucideIcon("Wrench") {
            strokePath("M14.7 6.3a1 1 0 0 0 0 1.4l1.6 1.6a1 1 0 0 0 1.4 0l3.77-3.77a6 6 0 0 1-7.94 7.94l-6.91 6.91a2.12 2.12 0 0 1-3-3l6.91-6.91a6 6 0 0 1 7.94-7.94l-3.76 3.76z")
        }
    }

    val Globe: ImageVector by lazy {
        lucideIcon("Globe") {
            strokePath("M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20z")
            strokePath("M2 12h20")
            strokePath("M12 2a15.3 15.3 0 0 1 4 10 15.3 15.3 0 0 1-4 10 15.3 15.3 0 0 1-4-10 15.3 15.3 0 0 1 4-10z")
        }
    }

    val ExternalLink: ImageVector by lazy {
        lucideIcon("ExternalLink") {
            strokePath("M15 3h6v6")
            strokePath("M10 14L21 3")
            strokePath("M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6")
        }
    }

    val ChevronRight: ImageVector by lazy {
        lucideIcon("ChevronRight") {
            strokePath("M9 18l6-6-6-6")
        }
    }

    val CheckCircle: ImageVector by lazy {
        lucideIcon("CheckCircle") {
            strokePath("M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20z")
            strokePath("M9 12l2 2 4-4")
        }
    }

    val AlertTriangle: ImageVector by lazy {
        lucideIcon("AlertTriangle") {
            strokePath("M10.29 3.86L1.82 18a2 2 0 0 0 1.71 3h16.94a2 2 0 0 0 1.71-3L13.71 3.86a2 2 0 0 0-3.42 0z")
            strokePath("M12 9v4")
            strokePath("M12 17h.01")
        }
    }

    val Plus: ImageVector by lazy {
        lucideIcon("Plus") {
            strokePath("M12 5v14")
            strokePath("M5 12h14")
        }
    }

    val Search: ImageVector by lazy {
        lucideIcon("Search") {
            strokePath("M11 3a8 8 0 1 0 0 16 8 8 0 0 0 0-16z")
            strokePath("M21 21l-4.35-4.35")
        }
    }

    val Copy: ImageVector by lazy {
        lucideIcon("Copy") {
            strokePath("M9 9h11a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H9a2 2 0 0 1-2-2v-9a2 2 0 0 1 2-2z")
            strokePath("M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1")
        }
    }

    val RefreshCw: ImageVector by lazy {
        lucideIcon("RefreshCw") {
            strokePath("M21 12a9 9 0 0 0-9-9 9.75 9.75 0 0 0-6.74 2.74L3 8")
            strokePath("M3 3v5h5")
            strokePath("M3 12a9 9 0 0 0 9 9 9.75 9.75 0 0 0 6.74-2.74L21 16")
            strokePath("M16 16h5v5")
        }
    }

    val Clock: ImageVector by lazy {
        lucideIcon("Clock") {
            strokePath("M12 2a10 10 0 1 0 0 20 10 10 0 0 0 0-20z")
            strokePath("M12 6v6l4 2")
        }
    }

    val Database: ImageVector by lazy {
        lucideIcon("Database") {
            strokePath("M12 2C7.03 2 3 3.34 3 5s4.03 3 9 3 9-1.34 9-3-4.03-3-9-3z")
            strokePath("M3 5v14c0 1.66 4.03 3 9 3s9-1.34 9-3V5")
            strokePath("M3 12c0 1.66 4.03 3 9 3s9-1.34 9-3")
        }
    }

    val Close: ImageVector by lazy {
        lucideIcon("Close") {
            strokePath("M18 6L6 18")
            strokePath("M6 6l12 12")
        }
    }

    val Check: ImageVector by lazy {
        lucideIcon("Check") {
            strokePath("M20 6L9 17l-5-5")
        }
    }

    val Languages: ImageVector by lazy {
        lucideIcon("Languages") {
            strokePath("M5 8l6 6")
            strokePath("M4 14l6-6 2-3")
            strokePath("M2 5h12")
            strokePath("M7 2h1")
            strokePath("M22 22l-5-10-5 10")
            strokePath("M14 18h6")
        }
    }

    val Share: ImageVector by lazy {
        lucideIcon("Share") {
            strokePath("M4 12v8a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-8")
            strokePath("M16 6l-4-4-4 4")
            strokePath("M12 2v13")
        }
    }

    val ArrowLeft: ImageVector by lazy {
        lucideIcon("ArrowLeft") {
            strokePath("M19 12H5")
            strokePath("M12 19l-7-7 7-7")
        }
    }

    val Layers: ImageVector by lazy {
        lucideIcon("Layers") {
            strokePath("M12 2L2 7l10 5 10-5-10-5z")
            strokePath("M2 17l10 5 10-5")
            strokePath("M2 12l10 5 10-5")
        }
    }

    val Pause: ImageVector by lazy {
        lucideIcon("Pause") {
            strokePath("M6 4h4v16H6z")
            strokePath("M14 4h4v16h-4z")
        }
    }

    val ChevronDown: ImageVector by lazy {
        lucideIcon("ChevronDown") {
            strokePath("M6 9l6 6 6-6")
        }
    }

    val Maximize2: ImageVector by lazy {
        lucideIcon("Maximize2") {
            strokePath("M15 3h6v6")
            strokePath("M9 21H3v-6")
            strokePath("M21 3l-7 7")
            strokePath("M3 21l7-7")
        }
    }

    val Minimize2: ImageVector by lazy {
        lucideIcon("Minimize2") {
            strokePath("M4 14h6v6")
            strokePath("M20 10h-6V4")
            strokePath("M14 10l7-7")
            strokePath("M3 21l7-7")
        }
    }

    val Rewind: ImageVector by lazy {
        lucideIcon("Rewind") {
            strokePath("M11 19l-9-7 9-7v14z")
            strokePath("M22 19l-9-7 9-7v14z")
        }
    }

    val FastForward: ImageVector by lazy {
        lucideIcon("FastForward") {
            strokePath("M13 19l9-7-9-7v14z")
            strokePath("M2 19l9-7-9-7v14z")
        }
    }

    val Volume2: ImageVector by lazy {
        lucideIcon("Volume2") {
            strokePath("M11 5L6 9H2v6h4l5 4V5z")
            strokePath("M15.54 8.46a5 5 0 0 1 0 7.07")
            strokePath("M19.07 4.93a10 10 0 0 1 0 14.14")
        }
    }

    val VolumeX: ImageVector by lazy {
        lucideIcon("VolumeX") {
            strokePath("M11 5L6 9H2v6h4l5 4V5z")
            strokePath("M23 9l-6 6")
            strokePath("M17 9l6 6")
        }
    }

    val Captions: ImageVector by lazy {
        lucideIcon("Captions") {
            strokePath("M4 5h16a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2z")
            strokePath("M7 15h4")
            strokePath("M15 15h2")
            strokePath("M7 11h2")
            strokePath("M13 11h4")
        }
    }

    val LayoutSingleWide: ImageVector by lazy {
        lucideIcon("LayoutSingleWide") {
            strokePath("M3 5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5z")
            strokePath("M3 19h18")
        }
    }

    val LayoutDoubleGrid: ImageVector by lazy {
        lucideIcon("LayoutDoubleGrid") {
            strokePath("M3 3h7v7H3z")
            strokePath("M14 3h7v7h-7z")
            strokePath("M14 14h7v7h-7z")
            strokePath("M3 14h7v7H3z")
        }
    }

    val LayoutCompactList: ImageVector by lazy {
        lucideIcon("LayoutCompactList") {
            strokePath("M8 6h13")
            strokePath("M8 12h13")
            strokePath("M8 18h13")
            strokePath("M3 6h.01")
            strokePath("M3 12h.01")
            strokePath("M3 18h.01")
        }
    }

    val SlidersHorizontal: ImageVector by lazy {
        lucideIcon("SlidersHorizontal") {
            strokePath("M21 4h-7")
            strokePath("M10 4H3")
            strokePath("M21 12h-9")
            strokePath("M8 12H3")
            strokePath("M21 20h-5")
            strokePath("M12 20H3")
            strokePath("M14 2v4")
            strokePath("M8 10v4")
            strokePath("M16 18v4")
        }
    }

    val Activity: ImageVector by lazy {
        lucideIcon("Activity") {
            strokePath("M22 12h-4l-3 9L9 3l-3 9H2")
        }
    }

    val Moon: ImageVector by lazy {
        lucideIcon("Moon") {
            strokePath("M21 12.79A9 9 0 1 1 11.21 3 7 7 0 0 0 21 12.79z")
        }
    }

    val Sun: ImageVector by lazy {
        lucideIcon("Sun") {
            strokePath("M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8z")
            strokePath("M12 2v2")
            strokePath("M12 20v2")
            strokePath("M4.93 4.93l1.41 1.41")
            strokePath("M17.66 17.66l1.41 1.41")
            strokePath("M2 12h2")
            strokePath("M20 12h2")
            strokePath("M6.34 17.66l-1.41 1.41")
            strokePath("M19.07 4.93l-1.41 1.41")
        }
    }

    val Wifi: ImageVector by lazy {
        lucideIcon("Wifi") {
            strokePath("M5 12.55a11 11 0 0 1 14.08 0")
            strokePath("M1.42 9a16 16 0 0 1 21.16 0")
            strokePath("M8.53 16.11a6 6 0 0 1 6.95 0")
            strokePath("M12 20h.01")
        }
    }
}
