package com.goingdark.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Connection and navigation marks. They are single-weight line icons so they
 * sit in the same ink as the type in both palettes. Every icon is tinted
 * by the component that uses it.
 */
object MonoIcons {
    private fun outline(name: String, data: String) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
            pathData = PathParser().parsePathString(data).toNodes(),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.7f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()

    val Diagnostics = outline("Diagnostics",
        "M3,7 H6 M10,7 H21 M6,7 a2,2 0 1,0 4,0 a2,2 0 1,0 -4,0 " +
            "M3,17 H14 M18,17 H21 M14,17 a2,2 0 1,0 4,0 a2,2 0 1,0 -4,0")
    val Sun = outline("Online",
        "M7,12 a5,5 0 1,0 10,0 a5,5 0 1,0 -10,0 M12,1 V3 M12,21 V23 " +
            "M1,12 H3 M21,12 H23 M4.2,4.2 l1.5,1.5 M18.3,18.3 l1.5,1.5 " +
            "M4.2,19.8 l1.5,-1.5 M18.3,5.7 l1.5,-1.5")
    val Moon = outline("Offline", "M21,13 C20.5,17.6 16.7,21 12,21 C7,21 3,17 3,12 C3,7.3 6.4,3.5 11,3 C9.9,5.9 10.6,9.1 12.8,11.2 C14.9,13.4 18.1,14.1 21,13 Z")
    val Down = outline("Down", "M5,9 L12,16 L19,9")
    val Check = outline("Done", "M4,12 L10,18 L20,6")

    val Wifi: ImageVector by lazy(LazyThreadSafetyMode.NONE) {
        ImageVector.Builder(
            name = "WiFi",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(2.8f, 8.7f)
                quadTo(12f, 1.6f, 21.2f, 8.7f)
                moveTo(6.6f, 12.4f)
                quadTo(12f, 7.7f, 17.4f, 12.4f)
                moveTo(10.1f, 16.1f)
                quadTo(12f, 14.4f, 13.9f, 16.1f)
                moveTo(12f, 19.3f)
                curveTo(12.45f, 19.3f, 12.8f, 19.65f, 12.8f, 20.1f)
                curveTo(12.8f, 20.55f, 12.45f, 20.9f, 12f, 20.9f)
                curveTo(11.55f, 20.9f, 11.2f, 20.55f, 11.2f, 20.1f)
                curveTo(11.2f, 19.65f, 11.55f, 19.3f, 12f, 19.3f)
                close()
            }
        }.build()
    }

    val Data: ImageVector by lazy(LazyThreadSafetyMode.NONE) {
        ImageVector.Builder(
            name = "Mobile data",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(8.4f, 13.8f)
                lineTo(8.4f, 3.6f)
                moveTo(4.9f, 7.1f)
                lineTo(8.4f, 3.6f)
                lineTo(11.9f, 7.1f)
                moveTo(15.6f, 10.2f)
                lineTo(15.6f, 20.4f)
                moveTo(12.1f, 16.9f)
                lineTo(15.6f, 20.4f)
                lineTo(19.1f, 16.9f)
            }
        }.build()
    }

    val Calls: ImageVector by lazy(LazyThreadSafetyMode.NONE) {
        val handset = "M6.62,10.79c1.44,2.83 3.76,5.14 6.59,6.59l2.2,-2.2c0.27,-0.27 " +
            "0.67,-0.36 1.02,-0.24 1.12,0.37 2.33,0.57 3.57,0.57 0.55,0 1,0.45 " +
            "1,1V20c0,0.55 -0.45,1 -1,1 -9.39,0 -17,-7.61 -17,-17 0,-0.55 0.45,-1 " +
            "1,-1h3.5c0.55,0 1,0.45 1,1 0,1.25 0.2,2.45 0.57,3.57 0.11,0.35 0.03,0.74 " +
            "-0.25,1.02l-2.2,2.2z"
        ImageVector.Builder(
            name = "Calls",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).addPath(
            pathData = PathParser().parsePathString(handset).toNodes(),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.7f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()
    }

    val Warning: ImageVector by lazy(LazyThreadSafetyMode.NONE) {
        ImageVector.Builder(
            name = "Warning",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(12f, 3.2f)
                lineTo(22f, 20.4f)
                lineTo(2f, 20.4f)
                close()
                moveTo(12f, 9f)
                lineTo(12f, 14.2f)
                moveTo(12f, 17.2f)
                lineTo(12f, 17.5f)
            }
        }.build()
    }

    val Cross: ImageVector by lazy(LazyThreadSafetyMode.NONE) {
        ImageVector.Builder(
            name = "Error",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            ) {
                moveTo(5.5f, 5.5f)
                lineTo(18.5f, 18.5f)
                moveTo(18.5f, 5.5f)
                lineTo(5.5f, 18.5f)
            }
        }.build()
    }
}
