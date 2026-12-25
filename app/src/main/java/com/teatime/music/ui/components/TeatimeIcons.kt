package com.teatime.music.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 极轻量内置矢量图标集（替代体积庞大的 material-icons-extended，彻底减少 35MB+ 未裁剪 DEX 体积）。
 */
object TeatimeIcons {

    private fun icon(
        name: String,
        fill: Boolean = true,
        strokeWidth: Float = 2f,
        block: PathBuilder.() -> Unit,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        if (fill) {
            path(fill = SolidColor(Color.Black), pathBuilder = block)
        } else {
            path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = strokeWidth,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block,
            )
        }
    }.build()

    val Pause: ImageVector by lazy {
        icon("Pause") {
            moveTo(6f, 5f); horizontalLineTo(10f); verticalLineTo(19f); horizontalLineTo(6f); close()
            moveTo(14f, 5f); horizontalLineTo(18f); verticalLineTo(19f); horizontalLineTo(14f); close()
        }
    }

    val SkipNext: ImageVector by lazy {
        icon("SkipNext") {
            moveTo(6f, 18f); lineTo(14.5f, 12f); lineTo(6f, 6f); close()
            moveTo(16f, 6f); horizontalLineTo(18f); verticalLineTo(18f); horizontalLineTo(16f); close()
        }
    }

    val SkipPrevious: ImageVector by lazy {
        icon("SkipPrevious") {
            moveTo(6f, 6f); horizontalLineTo(8f); verticalLineTo(18f); horizontalLineTo(6f); close()
            moveTo(9.5f, 12f); lineTo(18f, 18f); verticalLineTo(6f); close()
        }
    }

    val Repeat: ImageVector by lazy {
        icon("Repeat", fill = false) {
            moveTo(17f, 2f); lineTo(21f, 6f); lineTo(17f, 10f)
            moveTo(3f, 11f); verticalLineTo(9f); arcTo(3f, 3f, 0f, false, true, 6f, 6f); horizontalLineTo(20f)
            moveTo(7f, 22f); lineTo(3f, 18f); lineTo(7f, 14f)
            moveTo(21f, 13f); verticalLineTo(15f); arcTo(3f, 3f, 0f, false, true, 18f, 18f); horizontalLineTo(4f)
        }
    }

    val RepeatOne: ImageVector by lazy {
        icon("RepeatOne", fill = false) {
            moveTo(17f, 2f); lineTo(21f, 6f); lineTo(17f, 10f)
            moveTo(3f, 11f); verticalLineTo(9f); arcTo(3f, 3f, 0f, false, true, 6f, 6f); horizontalLineTo(20f)
            moveTo(7f, 22f); lineTo(3f, 18f); lineTo(7f, 14f)
            moveTo(21f, 13f); verticalLineTo(15f); arcTo(3f, 3f, 0f, false, true, 18f, 18f); horizontalLineTo(4f)
            moveTo(12f, 9.5f); verticalLineTo(14.5f)
            moveTo(10.8f, 10.6f); lineTo(12f, 9.5f)
        }
    }

    val Shuffle: ImageVector by lazy {
        icon("Shuffle", fill = false) {
            moveTo(16f, 3f); horizontalLineTo(21f); verticalLineTo(8f)
            moveTo(4f, 20f); lineTo(21f, 3f)
            moveTo(21f, 16f); verticalLineTo(21f); horizontalLineTo(16f)
            moveTo(15f, 15f); lineTo(21f, 21f)
            moveTo(4f, 4f); lineTo(9f, 9f)
        }
    }

    val QueueMusic: ImageVector by lazy {
        icon("QueueMusic", fill = false) {
            moveTo(3f, 6f); horizontalLineTo(15f)
            moveTo(3f, 10f); horizontalLineTo(15f)
            moveTo(3f, 14f); horizontalLineTo(11f)
            moveTo(16f, 17f); arcTo(2f, 2f, 0f, true, true, 16f, 17.01f)
            moveTo(18f, 17f); verticalLineTo(9f); lineTo(21f, 8f)
        }
    }

    val PlaylistAdd: ImageVector by lazy {
        icon("PlaylistAdd", fill = false) {
            moveTo(3f, 6f); horizontalLineTo(15f)
            moveTo(3f, 11f); horizontalLineTo(15f)
            moveTo(3f, 16f); horizontalLineTo(11f)
            moveTo(17f, 14f); verticalLineTo(20f)
            moveTo(14f, 17f); horizontalLineTo(20f)
        }
    }

    val PlaylistPlay: ImageVector by lazy {
        icon("PlaylistPlay", fill = false) {
            moveTo(3f, 6f); horizontalLineTo(15f)
            moveTo(3f, 11f); horizontalLineTo(15f)
            moveTo(3f, 16f); horizontalLineTo(11f)
            moveTo(16f, 14f); lineTo(21f, 17f); lineTo(16f, 20f); close()
        }
    }

    val QueuePlayNext: ImageVector by lazy {
        icon("QueuePlayNext", fill = false) {
            moveTo(3f, 6f); horizontalLineTo(14f)
            moveTo(3f, 11f); horizontalLineTo(12f)
            moveTo(3f, 16f); horizontalLineTo(10f)
            moveTo(15f, 13f); lineTo(21f, 16.5f); lineTo(15f, 20f); close()
        }
    }

    val FormatListBulleted: ImageVector by lazy {
        icon("FormatListBulleted", fill = false) {
            moveTo(8f, 6f); horizontalLineTo(21f)
            moveTo(8f, 12f); horizontalLineTo(21f)
            moveTo(8f, 18f); horizontalLineTo(21f)
            moveTo(3.5f, 6f); horizontalLineTo(3.51f)
            moveTo(3.5f, 12f); horizontalLineTo(3.51f)
            moveTo(3.5f, 18f); horizontalLineTo(3.51f)
        }
    }

    val MusicNote: ImageVector by lazy {
        icon("MusicNote", fill = false) {
            moveTo(9f, 18f); verticalLineTo(5f); lineTo(19f, 3f); verticalLineTo(16f)
            moveTo(9f, 18f); arcTo(2.5f, 2.5f, 0f, true, true, 6.5f, 15.5f); arcTo(2.5f, 2.5f, 0f, false, true, 9f, 18f)
            moveTo(19f, 16f); arcTo(2.5f, 2.5f, 0f, true, true, 16.5f, 13.5f); arcTo(2.5f, 2.5f, 0f, false, true, 19f, 16f)
        }
    }

    val LibraryMusic: ImageVector by lazy {
        icon("LibraryMusic", fill = false) {
            moveTo(7f, 4f); horizontalLineTo(19f); arcTo(2f, 2f, 0f, false, true, 21f, 6f)
            verticalLineTo(16f); arcTo(2f, 2f, 0f, false, true, 19f, 18f); horizontalLineTo(7f)
            arcTo(2f, 2f, 0f, false, true, 5f, 16f); verticalLineTo(6f); arcTo(2f, 2f, 0f, false, true, 7f, 4f)
            moveTo(3f, 8f); verticalLineTo(19f); arcTo(2f, 2f, 0f, false, false, 5f, 21f); horizontalLineTo(17f)
            moveTo(13f, 13.5f); verticalLineTo(8f); lineTo(16.5f, 7.2f)
            moveTo(13f, 13.5f); arcTo(1.5f, 1.5f, 0f, true, true, 11.5f, 12f)
        }
    }

    val Album: ImageVector by lazy {
        icon("Album", fill = false) {
            moveTo(12f, 3f); arcTo(9f, 9f, 0f, true, true, 11.99f, 3f)
            moveTo(12f, 9.5f); arcTo(2.5f, 2.5f, 0f, true, true, 11.99f, 9.5f)
        }
    }

    val GraphicEq: ImageVector by lazy {
        icon("GraphicEq", fill = false) {
            moveTo(4f, 10f); verticalLineTo(14f)
            moveTo(8f, 6f); verticalLineTo(18f)
            moveTo(12f, 3f); verticalLineTo(21f)
            moveTo(16f, 7f); verticalLineTo(17f)
            moveTo(20f, 10f); verticalLineTo(14f)
        }
    }

    val History: ImageVector by lazy {
        icon("History", fill = false) {
            moveTo(3f, 12f); arcTo(9f, 9f, 0f, true, false, 6f, 5.3f); lineTo(3f, 8f)
            moveTo(3f, 3f); verticalLineTo(8f); horizontalLineTo(8f)
            moveTo(12f, 7f); verticalLineTo(12f); lineTo(15.5f, 14f)
        }
    }

    val FolderOpen: ImageVector by lazy {
        icon("FolderOpen", fill = false) {
            moveTo(3f, 7f); arcTo(2f, 2f, 0f, false, true, 5f, 5f); horizontalLineTo(9.5f); lineTo(11.5f, 7f)
            horizontalLineTo(19f); arcTo(2f, 2f, 0f, false, true, 21f, 9f)
            verticalLineTo(17f); arcTo(2f, 2f, 0f, false, true, 19f, 19f); horizontalLineTo(5f)
            arcTo(2f, 2f, 0f, false, true, 3f, 17f); close()
        }
    }

    val Hub: ImageVector by lazy {
        icon("Hub", fill = false) {
            moveTo(12f, 9f); arcTo(3f, 3f, 0f, true, true, 11.99f, 9f)
            moveTo(12f, 3f); verticalLineTo(9f)
            moveTo(5f, 19f); lineTo(9.5f, 14.5f)
            moveTo(19f, 19f); lineTo(14.5f, 14.5f)
            moveTo(5f, 7f); lineTo(9.2f, 10.2f)
            moveTo(19f, 7f); lineTo(14.8f, 10.2f)
        }
    }

    val Download: ImageVector by lazy {
        icon("Download", fill = false) {
            moveTo(12f, 4f); verticalLineTo(15f)
            moveTo(7f, 10f); lineTo(12f, 15f); lineTo(17f, 10f)
            moveTo(4f, 19f); horizontalLineTo(20f)
        }
    }

    val DownloadDone: ImageVector by lazy {
        icon("DownloadDone", fill = false) {
            moveTo(5f, 11.5f); lineTo(9.5f, 16f); lineTo(19f, 6.5f)
            moveTo(5f, 20f); horizontalLineTo(19f)
        }
    }

    val Upload: ImageVector by lazy {
        icon("Upload", fill = false) {
            moveTo(12f, 15f); verticalLineTo(4f)
            moveTo(7f, 9f); lineTo(12f, 4f); lineTo(17f, 9f)
            moveTo(4f, 19f); horizontalLineTo(20f)
        }
    }

    val CloudDownload: ImageVector by lazy {
        icon("CloudDownload", fill = false) {
            moveTo(7f, 18f); horizontalLineTo(6.5f); arcTo(4.5f, 4.5f, 0f, false, true, 6.1f, 9.05f)
            arcTo(6f, 6f, 0f, false, true, 17.8f, 7.6f); arcTo(4f, 4f, 0f, false, true, 18f, 15.5f)
            moveTo(12f, 12f); verticalLineTo(20f)
            moveTo(9f, 17f); lineTo(12f, 20f); lineTo(15f, 17f)
        }
    }

    val DeleteOutline: ImageVector by lazy {
        icon("DeleteOutline", fill = false) {
            moveTo(4f, 7f); horizontalLineTo(20f)
            moveTo(9f, 4f); horizontalLineTo(15f)
            moveTo(6f, 7f); lineTo(7f, 19f); arcTo(2f, 2f, 0f, false, false, 9f, 21f)
            horizontalLineTo(15f); arcTo(2f, 2f, 0f, false, false, 17f, 19f); lineTo(18f, 7f)
            moveTo(10f, 11f); verticalLineTo(17f)
            moveTo(14f, 11f); verticalLineTo(17f)
        }
    }

    val Lyrics: ImageVector by lazy {
        icon("Lyrics", fill = false) {
            moveTo(4f, 5f); horizontalLineTo(16f); arcTo(2f, 2f, 0f, false, true, 18f, 7f)
            verticalLineTo(14f); arcTo(2f, 2f, 0f, false, true, 16f, 16f); horizontalLineTo(9f)
            lineTo(5f, 20f); verticalLineTo(16f); horizontalLineTo(4f)
            arcTo(2f, 2f, 0f, false, true, 2f, 14f); verticalLineTo(7f); arcTo(2f, 2f, 0f, false, true, 4f, 5f)
            moveTo(6f, 9f); horizontalLineTo(14f)
            moveTo(6f, 12.5f); horizontalLineTo(11f)
        }
    }

    val SwapHoriz: ImageVector by lazy {
        icon("SwapHoriz", fill = false) {
            moveTo(4f, 8f); horizontalLineTo(20f)
            moveTo(16f, 4f); lineTo(20f, 8f); lineTo(16f, 12f)
            moveTo(20f, 16f); horizontalLineTo(4f)
            moveTo(8f, 12f); lineTo(4f, 16f); lineTo(8f, 20f)
        }
    }

    val MoreHoriz: ImageVector by lazy {
        icon("MoreHoriz") {
            moveTo(6f, 10.2f); arcTo(1.8f, 1.8f, 0f, true, true, 5.99f, 10.2f)
            moveTo(12f, 10.2f); arcTo(1.8f, 1.8f, 0f, true, true, 11.99f, 10.2f)
            moveTo(18f, 10.2f); arcTo(1.8f, 1.8f, 0f, true, true, 17.99f, 10.2f)
        }
    }

    val ContentCut: ImageVector by lazy {
        icon("ContentCut", fill = false) {
            moveTo(6f, 6f); arcTo(2.5f, 2.5f, 0f, true, true, 5.99f, 6f)
            moveTo(6f, 15.5f); arcTo(2.5f, 2.5f, 0f, true, true, 5.99f, 15.5f)
            moveTo(8.2f, 7.6f); lineTo(20f, 18f)
            moveTo(8.2f, 16.4f); lineTo(20f, 6f)
        }
    }

    val Speed: ImageVector by lazy {
        icon("Speed", fill = false) {
            moveTo(4f, 17f); arcTo(8.5f, 8.5f, 0f, true, true, 20f, 17f)
            moveTo(12f, 14f); lineTo(16.5f, 9.5f)
            moveTo(12f, 14f); arcTo(1.2f, 1.2f, 0f, true, true, 11.99f, 14f)
        }
    }

    val Timer: ImageVector by lazy {
        icon("Timer", fill = false) {
            moveTo(9f, 3f); horizontalLineTo(15f)
            moveTo(12f, 6f); arcTo(7.5f, 7.5f, 0f, true, true, 11.99f, 6f)
            moveTo(12f, 9.5f); verticalLineTo(13.5f); lineTo(14.5f, 15f)
        }
    }

    val NetworkCheck: ImageVector by lazy {
        icon("NetworkCheck", fill = false) {
            moveTo(3f, 10f); arcTo(13f, 13f, 0f, false, true, 21f, 10f)
            moveTo(6.5f, 13.5f); arcTo(8f, 8f, 0f, false, true, 17.5f, 13.5f)
            moveTo(10f, 17f); arcTo(3f, 3f, 0f, false, true, 14f, 17f)
            moveTo(12f, 20f); horizontalLineTo(12.01f)
        }
    }

    val Key: ImageVector by lazy {
        icon("Key", fill = false) {
            moveTo(7.5f, 15.5f); arcTo(4f, 4f, 0f, true, true, 7.51f, 15.5f)
            moveTo(10.5f, 11.5f); lineTo(20f, 11.5f)
            moveTo(17f, 11.5f); verticalLineTo(15f)
            moveTo(20f, 11.5f); verticalLineTo(14.5f)
        }
    }
}
