package com.mytube.app.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

object AppIcons {

    private fun buildIcon(
        name: String,
        block: ImageVector.Builder.() -> Unit
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply(block).build()

    private fun PathBuilder.drawCircle(cx: Float, cy: Float, r: Float) {
        val k = r * 0.55228475f
        moveTo(cx + r, cy)
        curveTo(cx + r, cy + k, cx + k, cy + r, cx, cy + r)
        curveTo(cx - k, cy + r, cx - r, cy + k, cx - r, cy)
        curveTo(cx - r, cy - k, cx - k, cy - r, cx, cy - r)
        curveTo(cx + k, cy - r, cx + r, cy - k, cx + r, cy)
        close()
    }

    val HomeFilled: ImageVector by lazy {
        buildIcon("HomeFilled") {
            path(
                fill = SolidColor(Color.White),
                pathFillType = PathFillType.EvenOdd
            ) {
                moveTo(12f, 3f)
                lineTo(3.5f, 10.2f)
                verticalLineTo(20.5f)
                horizontalLineTo(9.8f)
                verticalLineTo(14.5f)
                horizontalLineTo(14.2f)
                verticalLineTo(20.5f)
                horizontalLineTo(20.5f)
                verticalLineTo(10.2f)
                close()
            }
        }
    }

    val HomeOutline: ImageVector by lazy {
        buildIcon("HomeOutline") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3.4f)
                lineTo(4f, 10.2f)
                verticalLineTo(20f)
                horizontalLineTo(9.5f)
                verticalLineTo(14.2f)
                horizontalLineTo(14.5f)
                verticalLineTo(20f)
                horizontalLineTo(20f)
                verticalLineTo(10.2f)
                close()
            }
        }
    }

    val ShortsFilled: ImageVector by lazy {
        buildIcon("ShortsFilled") {
            path(
                fill = SolidColor(Color.White),
                pathFillType = PathFillType.EvenOdd
            ) {
                moveTo(14.8f, 2.6f)
                curveTo(16.6f, 1.5f, 18.9f, 2.8f, 18.9f, 4.9f)
                curveTo(18.9f, 5.9f, 18.4f, 6.8f, 17.6f, 7.3f)
                lineTo(15.6f, 8.6f)
                lineTo(17.7f, 9.8f)
                curveTo(18.5f, 10.3f, 19.1f, 11.2f, 19.1f, 12.2f)
                curveTo(19.1f, 13.3f, 18.5f, 14.3f, 17.5f, 14.9f)
                lineTo(9.2f, 19.9f)
                curveTo(7.4f, 21f, 5.1f, 19.7f, 5.1f, 17.6f)
                curveTo(5.1f, 16.6f, 5.6f, 15.7f, 6.4f, 15.2f)
                lineTo(8.4f, 13.9f)
                lineTo(6.3f, 12.7f)
                curveTo(5.5f, 12.2f, 4.9f, 11.3f, 4.9f, 10.3f)
                curveTo(4.9f, 9.2f, 5.5f, 8.2f, 6.5f, 7.6f)
                close()
                // Cutout play triangle
                moveTo(10.2f, 9.3f)
                verticalLineTo(14.7f)
                lineTo(14.9f, 12f)
                close()
            }
        }
    }

    val ShortsOutline: ImageVector by lazy {
        buildIcon("ShortsOutline") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.65f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(14.8f, 2.8f)
                curveTo(16.5f, 1.8f, 18.6f, 3.0f, 18.6f, 4.9f)
                curveTo(18.6f, 5.8f, 18.1f, 6.6f, 17.4f, 7.1f)
                lineTo(15.2f, 8.5f)
                lineTo(17.5f, 9.8f)
                curveTo(18.3f, 10.3f, 18.8f, 11.2f, 18.8f, 12.1f)
                curveTo(18.8f, 13.1f, 18.3f, 14.0f, 17.4f, 14.6f)
                lineTo(9.2f, 19.6f)
                curveTo(7.5f, 20.6f, 5.4f, 19.4f, 5.4f, 17.5f)
                curveTo(5.4f, 16.6f, 5.9f, 15.8f, 6.6f, 15.3f)
                lineTo(8.8f, 13.9f)
                lineTo(6.5f, 12.6f)
                curveTo(5.7f, 12.1f, 5.2f, 11.2f, 5.2f, 10.3f)
                curveTo(5.2f, 9.3f, 5.7f, 8.4f, 6.6f, 7.8f)
                close()
            }
            path(
                fill = SolidColor(Color.White)
            ) {
                moveTo(10.3f, 9.6f)
                verticalLineTo(14.4f)
                lineTo(14.5f, 12f)
                close()
            }
        }
    }

    val Plus: ImageVector by lazy {
        buildIcon("Plus") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(12f, 5f)
                verticalLineTo(19f)
                moveTo(5f, 12f)
                horizontalLineTo(19f)
            }
        }
    }

    val PlusCircle: ImageVector by lazy {
        buildIcon("PlusCircle") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.6f
            ) {
                drawCircle(12f, 12f, 9.2f)
            }
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(12f, 7.5f)
                verticalLineTo(16.5f)
                moveTo(7.5f, 12f)
                horizontalLineTo(16.5f)
            }
        }
    }

    val Search: ImageVector by lazy {
        buildIcon("Search") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round
            ) {
                drawCircle(10.6f, 10.6f, 6.4f)
                moveTo(15.4f, 15.4f)
                lineTo(20.2f, 20.2f)
            }
        }
    }

    val Bell: ImageVector by lazy {
        buildIcon("Bell") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 3f)
                curveTo(8.5f, 3f, 6f, 5.8f, 6f, 9.3f)
                verticalLineTo(14.5f)
                lineTo(4.2f, 17f)
                horizontalLineTo(19.8f)
                lineTo(18f, 14.5f)
                verticalLineTo(9.3f)
                curveTo(18f, 5.8f, 15.5f, 3f, 12f, 3f)
                close()
                moveTo(9.8f, 19f)
                curveTo(10.2f, 20.2f, 11f, 20.8f, 12f, 20.8f)
                curveTo(13f, 20.8f, 13.8f, 20.2f, 14.2f, 19f)
            }
        }
    }

    val MoreHoriz: ImageVector by lazy {
        buildIcon("MoreHoriz") {
            path(fill = SolidColor(Color.White)) {
                drawCircle(5.5f, 12f, 1.6f)
                drawCircle(12f, 12f, 1.6f)
                drawCircle(18.5f, 12f, 1.6f)
            }
        }
    }

    val MoreVert: ImageVector by lazy {
        buildIcon("MoreVert") {
            path(fill = SolidColor(Color.White)) {
                drawCircle(12f, 5.5f, 1.6f)
                drawCircle(12f, 12f, 1.6f)
                drawCircle(12f, 18.5f, 1.6f)
            }
        }
    }

    val ThumbUp: ImageVector by lazy {
        buildIcon("ThumbUp") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(7f, 10.5f)
                horizontalLineTo(3.5f)
                verticalLineTo(19.5f)
                horizontalLineTo(7f)
                close()
                moveTo(7f, 11.2f)
                lineTo(11.3f, 4.2f)
                curveTo(12.2f, 3.3f, 13.8f, 3.9f, 13.8f, 5.2f)
                verticalLineTo(9.8f)
                horizontalLineTo(18.8f)
                curveTo(20.1f, 9.8f, 20.9f, 11.0f, 20.6f, 12.2f)
                lineTo(19.2f, 17.8f)
                curveTo(18.9f, 18.9f, 18f, 19.5f, 16.9f, 19.5f)
                horizontalLineTo(7f)
            }
        }
    }

    val ThumbDown: ImageVector by lazy {
        buildIcon("ThumbDown") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(17f, 13.5f)
                horizontalLineTo(20.5f)
                verticalLineTo(4.5f)
                horizontalLineTo(17f)
                close()
                moveTo(17f, 12.8f)
                lineTo(12.7f, 19.8f)
                curveTo(11.8f, 20.7f, 10.2f, 20.1f, 10.2f, 18.8f)
                verticalLineTo(14.2f)
                horizontalLineTo(5.2f)
                curveTo(3.9f, 14.2f, 3.1f, 13.0f, 3.4f, 11.8f)
                lineTo(4.8f, 6.2f)
                curveTo(5.1f, 5.1f, 6f, 4.5f, 7.1f, 4.5f)
                horizontalLineTo(17f)
            }
        }
    }

    val HeartOutline: ImageVector by lazy {
        buildIcon("HeartOutline") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 20.2f)
                lineTo(4.7f, 13.2f)
                curveTo(2.4f, 11f, 2.5f, 7.3f, 4.9f, 5.3f)
                curveTo(7.1f, 3.5f, 10.1f, 4.1f, 12f, 6.5f)
                curveTo(13.9f, 4.1f, 16.9f, 3.5f, 19.1f, 5.3f)
                curveTo(21.5f, 7.3f, 21.6f, 11f, 19.3f, 13.2f)
                close()
            }
        }
    }

    val HeartFilled: ImageVector by lazy {
        buildIcon("HeartFilled") {
            path(fill = SolidColor(Color.White)) {
                moveTo(12f, 20.2f)
                lineTo(4.7f, 13.2f)
                curveTo(2.4f, 11f, 2.5f, 7.3f, 4.9f, 5.3f)
                curveTo(7.1f, 3.5f, 10.1f, 4.1f, 12f, 6.5f)
                curveTo(13.9f, 4.1f, 16.9f, 3.5f, 19.1f, 5.3f)
                curveTo(21.5f, 7.3f, 21.6f, 11f, 19.3f, 13.2f)
                close()
            }
        }
    }

    val Comment: ImageVector by lazy {
        buildIcon("Comment") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.65f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5.5f, 4.5f)
                horizontalLineTo(18.5f)
                curveTo(19.6f, 4.5f, 20.5f, 5.4f, 20.5f, 6.5f)
                verticalLineTo(15f)
                curveTo(20.5f, 16.1f, 19.6f, 17f, 18.5f, 17f)
                horizontalLineTo(9.5f)
                lineTo(5f, 20.2f)
                verticalLineTo(17f)
                horizontalLineTo(5.5f)
                curveTo(4.4f, 17f, 3.5f, 16.1f, 3.5f, 15f)
                verticalLineTo(6.5f)
                curveTo(3.5f, 5.4f, 4.4f, 4.5f, 5.5f, 4.5f)
                close()
                moveTo(8f, 9.2f)
                horizontalLineTo(16f)
                moveTo(8f, 12.6f)
                horizontalLineTo(13.2f)
            }
        }
    }

    val Bookmark: ImageVector by lazy {
        buildIcon("Bookmark") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6.5f, 4.2f)
                horizontalLineTo(17.5f)
                curveTo(18.1f, 4.2f, 18.5f, 4.6f, 18.5f, 5.2f)
                verticalLineTo(20f)
                lineTo(12f, 15.8f)
                lineTo(5.5f, 20f)
                verticalLineTo(5.2f)
                curveTo(5.5f, 4.6f, 5.9f, 4.2f, 6.5f, 4.2f)
                close()
            }
        }
    }

    val BookmarkFilled: ImageVector by lazy {
        buildIcon("BookmarkFilled") {
            path(fill = SolidColor(Color.White)) {
                moveTo(6.5f, 4.2f)
                horizontalLineTo(17.5f)
                curveTo(18.1f, 4.2f, 18.5f, 4.6f, 18.5f, 5.2f)
                verticalLineTo(20f)
                lineTo(12f, 15.8f)
                lineTo(5.5f, 20f)
                verticalLineTo(5.2f)
                curveTo(5.5f, 4.6f, 5.9f, 4.2f, 6.5f, 4.2f)
                close()
            }
        }
    }

    val Share: ImageVector by lazy {
        buildIcon("Share") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(14f, 5f)
                lineTo(20.5f, 11f)
                lineTo(14f, 17f)
                verticalLineTo(13.2f)
                curveTo(9f, 13.2f, 5.8f, 14.8f, 3.8f, 18.5f)
                curveTo(4.6f, 12.6f, 8.2f, 8.8f, 14f, 8.4f)
                close()
            }
        }
    }

    val Remix: ImageVector by lazy {
        buildIcon("Remix") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6.5f, 8.5f)
                curveTo(8.5f, 4.5f, 14.5f, 3.5f, 17.8f, 6.8f)
                moveTo(17.8f, 4f)
                verticalLineTo(7f)
                horizontalLineTo(14.8f)

                moveTo(17.5f, 15.5f)
                curveTo(15.5f, 19.5f, 9.5f, 20.5f, 6.2f, 17.2f)
                moveTo(6.2f, 20f)
                verticalLineTo(17f)
                horizontalLineTo(9.2f)

                moveTo(12f, 9.2f)
                verticalLineTo(14.8f)
                moveTo(9.2f, 12f)
                horizontalLineTo(14.8f)
            }
        }
    }

    val Sparkles: ImageVector by lazy {
        buildIcon("Sparkles") {
            path(fill = SolidColor(Color.White)) {
                moveTo(12f, 2.5f)
                lineTo(14.4f, 9.6f)
                lineTo(21.5f, 12f)
                lineTo(14.4f, 14.4f)
                lineTo(12f, 21.5f)
                lineTo(9.6f, 14.4f)
                lineTo(2.5f, 12f)
                lineTo(9.6f, 9.6f)
                close()
            }
        }
    }

    val MusicNote: ImageVector by lazy {
        buildIcon("MusicNote") {
            path(
                fill = SolidColor(Color.White)
            ) {
                moveTo(12f, 3.5f)
                verticalLineTo(15.2f)
                curveTo(11.3f, 14.8f, 10.4f, 14.5f, 9.5f, 14.5f)
                curveTo(7.4f, 14.5f, 5.8f, 16f, 5.8f, 17.8f)
                curveTo(5.8f, 19.6f, 7.4f, 21f, 9.5f, 21f)
                curveTo(11.6f, 21f, 13.5f, 19.5f, 13.5f, 17.5f)
                verticalLineTo(8f)
                lineTo(18.5f, 6.8f)
                verticalLineTo(4f)
                close()
            }
        }
    }

    val Clock: ImageVector by lazy {
        buildIcon("Clock") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                drawCircle(12f, 12f, 8.8f)
                moveTo(12f, 7.2f)
                verticalLineTo(12.2f)
                lineTo(15.4f, 14.3f)
            }
        }
    }

    val Playlist: ImageVector by lazy {
        buildIcon("Playlist") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(4f, 7f)
                horizontalLineTo(16f)
                moveTo(4f, 12f)
                horizontalLineTo(16f)
                moveTo(4f, 17f)
                horizontalLineTo(11f)
            }
            path(fill = SolidColor(Color.White)) {
                moveTo(14.8f, 14.2f)
                verticalLineTo(20f)
                lineTo(20f, 17.1f)
                close()
            }
        }
    }

    val LiveBroadcast: ImageVector by lazy {
        buildIcon("LiveBroadcast") {
            path(fill = SolidColor(Color.White)) {
                drawCircle(12f, 12f, 2.2f)
            }
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(8.3f, 8.3f)
                curveTo(6.3f, 10.3f, 6.3f, 13.7f, 8.3f, 15.7f)
                moveTo(15.7f, 8.3f)
                curveTo(17.7f, 10.3f, 17.7f, 13.7f, 15.7f, 15.7f)
                moveTo(5.6f, 5.6f)
                curveTo(2.1f, 9.1f, 2.1f, 14.9f, 5.6f, 18.4f)
                moveTo(18.4f, 5.6f)
                curveTo(21.9f, 9.1f, 21.9f, 14.9f, 18.4f, 18.4f)
            }
        }
    }

    val DownloadBar: ImageVector by lazy {
        buildIcon("DownloadBar") {
            path(fill = SolidColor(Color.White)) {
                moveTo(6f, 6f)
                horizontalLineTo(18f)
                lineTo(12f, 14.5f)
                close()
                moveTo(5f, 17.2f)
                horizontalLineTo(19f)
                verticalLineTo(19.5f)
                horizontalLineTo(5f)
                close()
            }
        }
    }

    val PlayFill: ImageVector by lazy {
        buildIcon("PlayFill") {
            path(fill = SolidColor(Color.White)) {
                moveTo(7f, 4.5f)
                verticalLineTo(19.5f)
                lineTo(19.5f, 12f)
                close()
            }
        }
    }

    val PauseFill: ImageVector by lazy {
        buildIcon("PauseFill") {
            path(fill = SolidColor(Color.White)) {
                moveTo(6.5f, 5f)
                horizontalLineTo(10.5f)
                verticalLineTo(19f)
                horizontalLineTo(6.5f)
                close()
                moveTo(13.5f, 5f)
                horizontalLineTo(17.5f)
                verticalLineTo(19f)
                horizontalLineTo(13.5f)
                close()
            }
        }
    }

    val Settings: ImageVector by lazy {
        buildIcon("Settings") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.65f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                drawCircle(12f, 12f, 3.2f)
                moveTo(12f, 2.8f)
                verticalLineTo(5.2f)
                moveTo(12f, 18.8f)
                verticalLineTo(21.2f)
                moveTo(2.8f, 12f)
                horizontalLineTo(5.2f)
                moveTo(18.8f, 12f)
                horizontalLineTo(21.2f)
                moveTo(5.5f, 5.5f)
                lineTo(7.2f, 7.2f)
                moveTo(16.8f, 16.8f)
                lineTo(18.5f, 18.5f)
                moveTo(18.5f, 5.5f)
                lineTo(16.8f, 7.2f)
                moveTo(7.2f, 16.8f)
                lineTo(5.5f, 18.5f)
                drawCircle(12f, 12f, 6.8f)
            }
        }
    }

    val ArrowBack: ImageVector by lazy {
        buildIcon("ArrowBack") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(19.5f, 12f)
                horizontalLineTo(5f)
                moveTo(11.2f, 5.8f)
                lineTo(5f, 12f)
                lineTo(11.2f, 18.2f)
            }
        }
    }

    val ChevronDown: ImageVector by lazy {
        buildIcon("ChevronDown") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6.5f, 9.5f)
                lineTo(12f, 15f)
                lineTo(17.5f, 9.5f)
            }
        }
    }

    val Close: ImageVector by lazy {
        buildIcon("Close") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(6f, 6f)
                lineTo(18f, 18f)
                moveTo(18f, 6f)
                lineTo(6f, 18f)
            }
        }
    }

    val Check: ImageVector by lazy {
        buildIcon("Check") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 2.1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4.8f, 12.6f)
                lineTo(9.8f, 17.6f)
                lineTo(19.2f, 7.2f)
            }
        }
    }

    val AccountCircle: ImageVector by lazy {
        buildIcon("AccountCircle") {
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.6f
            ) {
                drawCircle(12f, 12f, 9.2f)
                drawCircle(12f, 9.3f, 3f)
            }
            path(
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.6f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(6.6f, 18.6f)
                curveTo(7.9f, 15.8f, 16.1f, 15.8f, 17.4f, 18.6f)
            }
        }
    }

    val Verified: ImageVector by lazy {
        buildIcon("Verified") {
            path(fill = SolidColor(Color(0xFFAAAAAA))) {
                drawCircle(12f, 12f, 8.8f)
            }
            path(
                stroke = SolidColor(Color(0xFF0F0F0F)),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(8.3f, 12.2f)
                lineTo(10.8f, 14.7f)
                lineTo(15.8f, 9.5f)
            }
        }
    }
}
