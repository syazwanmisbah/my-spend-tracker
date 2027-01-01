package com.personal.spendtracker

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import java.util.Locale

data class CategoryIconOption(
    val key: String,
    val label: String,
    val icon: ImageVector
)

object SpendIcons {

    private fun buildIcon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector {
        return ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply(block).build()
    }

    private fun ImageVector.Builder.stroke(
        width: Float = 2f,
        pathBuilder: PathBuilder.() -> Unit
    ) {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = pathBuilder
        )
    }

    private fun PathBuilder.circlePath(cx: Float, cy: Float, r: Float) {
        moveTo(cx - r, cy)
        arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, cx + r, cy)
        arcTo(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, cx - r, cy)
        close()
    }

    private fun PathBuilder.roundedRectPath(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        r: Float
    ) {
        moveTo(left + r, top)
        lineTo(right - r, top)
        quadTo(right, top, right, top + r)
        lineTo(right, bottom - r)
        quadTo(right, bottom, right - r, bottom)
        lineTo(left + r, bottom)
        quadTo(left, bottom, left, bottom - r)
        lineTo(left, top + r)
        quadTo(left, top, left + r, top)
        close()
    }

    // Core UI & Navigation Icons
    val Eye: ImageVector = buildIcon("Eye") {
        stroke {
            moveTo(2f, 12f)
            quadTo(7f, 5f, 12f, 5f)
            quadTo(17f, 5f, 22f, 12f)
            quadTo(17f, 19f, 12f, 19f)
            quadTo(7f, 19f, 2f, 12f)
            close()
            circlePath(12f, 12f, 3f)
        }
    }

    val EyeOff: ImageVector = buildIcon("EyeOff") {
        stroke {
            moveTo(2f, 12f)
            quadTo(7f, 5f, 12f, 5f)
            quadTo(17f, 5f, 22f, 12f)
            quadTo(17f, 19f, 12f, 19f)
            quadTo(7f, 19f, 2f, 12f)
            close()
            moveTo(4f, 4f)
            lineTo(20f, 20f)
        }
    }

    val Settings: ImageVector = buildIcon("Settings") {
        stroke(width = 2f) {
            circlePath(12f, 12f, 2.7f)
            circlePath(12f, 12f, 6.2f)
            moveTo(12f, 3.1f)
            lineTo(12f, 5.7f)
            moveTo(12f, 18.3f)
            lineTo(12f, 20.9f)
            moveTo(3.1f, 12f)
            lineTo(5.7f, 12f)
            moveTo(18.3f, 12f)
            lineTo(20.9f, 12f)
            moveTo(16.4f, 7.6f)
            lineTo(18.3f, 5.7f)
            moveTo(5.7f, 18.3f)
            lineTo(7.6f, 16.4f)
            moveTo(16.4f, 16.4f)
            lineTo(18.3f, 18.3f)
            moveTo(5.7f, 5.7f)
            lineTo(7.6f, 7.6f)
        }
    }

    val Sun: ImageVector = buildIcon("Sun") {
        stroke {
            circlePath(12f, 12f, 4f)
            moveTo(12f, 2.8f)
            lineTo(12f, 5.2f)
            moveTo(12f, 18.8f)
            lineTo(12f, 21.2f)
            moveTo(2.8f, 12f)
            lineTo(5.2f, 12f)
            moveTo(18.8f, 12f)
            lineTo(21.2f, 12f)
            moveTo(16.8f, 7.2f)
            lineTo(18.5f, 5.5f)
            moveTo(5.5f, 18.5f)
            lineTo(7.2f, 16.8f)
            moveTo(16.8f, 16.8f)
            lineTo(18.5f, 18.5f)
            moveTo(5.5f, 5.5f)
            lineTo(7.2f, 7.2f)
        }
    }

    val Moon: ImageVector = buildIcon("Moon") {
        stroke {
            moveTo(20.5f, 14.5f)
            arcTo(8.9f, 8.9f, 0f, isMoreThanHalf = true, isPositiveArc = true, 9.5f, 3.5f)
            arcTo(8.0f, 8.0f, 0f, isMoreThanHalf = false, isPositiveArc = false, 20.5f, 14.5f)
            close()
        }
    }

    val Info: ImageVector = buildIcon("Info") {
        stroke {
            circlePath(12f, 12f, 8.8f)
            moveTo(12f, 11.2f)
            lineTo(12f, 16.2f)
            circlePath(12f, 7.8f, 0.6f)
        }
    }

    val ChevronLeft: ImageVector = buildIcon("ChevronLeft") {
        stroke {
            moveTo(15f, 6f)
            lineTo(9f, 12f)
            lineTo(15f, 18f)
        }
    }

    val ChevronRight: ImageVector = buildIcon("ChevronRight") {
        stroke {
            moveTo(9f, 6f)
            lineTo(15f, 12f)
            lineTo(9f, 18f)
        }
    }

    val Plus: ImageVector = buildIcon("Plus") {
        stroke(width = 2.3f) {
            moveTo(12f, 5f)
            lineTo(12f, 19f)
            moveTo(5f, 12f)
            lineTo(19f, 12f)
        }
    }

    val Close: ImageVector = buildIcon("Close") {
        stroke(width = 2.1f) {
            moveTo(6f, 6f)
            lineTo(18f, 18f)
            moveTo(18f, 6f)
            lineTo(6f, 18f)
        }
    }

    val Check: ImageVector = buildIcon("Check") {
        stroke(width = 2.2f) {
            moveTo(5f, 12.5f)
            lineTo(9.8f, 17.2f)
            lineTo(19f, 7.5f)
        }
    }

    val Star: ImageVector = buildIcon("Star") {
        stroke {
            moveTo(12f, 3.5f)
            lineTo(14.6f, 8.8f)
            lineTo(20.5f, 9.6f)
            lineTo(16.2f, 13.8f)
            lineTo(17.2f, 19.6f)
            lineTo(12f, 16.9f)
            lineTo(6.8f, 19.6f)
            lineTo(7.8f, 13.8f)
            lineTo(3.5f, 9.6f)
            lineTo(9.4f, 8.8f)
            close()
        }
    }

    val Shield: ImageVector = buildIcon("Shield") {
        stroke {
            moveTo(12f, 3.2f)
            lineTo(19f, 6.2f)
            lineTo(19f, 11.8f)
            quadTo(19f, 17.5f, 12f, 20.8f)
            quadTo(5f, 17.5f, 5f, 11.8f)
            lineTo(5f, 6.2f)
            close()
            moveTo(9.2f, 12.2f)
            lineTo(11.2f, 14.2f)
            lineTo(15f, 10.2f)
        }
    }

    val Bell: ImageVector = buildIcon("Bell") {
        stroke {
            moveTo(6f, 16.5f)
            lineTo(18f, 16.5f)
            lineTo(16.8f, 14.5f)
            lineTo(16.8f, 10.2f)
            quadTo(16.8f, 5.5f, 12f, 5.5f)
            quadTo(7.2f, 5.5f, 7.2f, 10.2f)
            lineTo(7.2f, 14.5f)
            close()
            moveTo(12f, 3.5f)
            lineTo(12f, 5.5f)
            moveTo(10f, 19.2f)
            quadTo(12f, 21f, 14f, 19.2f)
        }
    }

    val Copy: ImageVector = buildIcon("Copy") {
        stroke {
            roundedRectPath(8.5f, 8.5f, 19.5f, 20f, 2f)
            moveTo(15.5f, 8.5f)
            lineTo(15.5f, 6f)
            quadTo(15.5f, 4f, 13.5f, 4f)
            lineTo(6.5f, 4f)
            quadTo(4.5f, 4f, 4.5f, 6f)
            lineTo(4.5f, 14.5f)
            quadTo(4.5f, 16.5f, 6.5f, 16.5f)
            lineTo(8.5f, 16.5f)
        }
    }

    val Sliders: ImageVector = buildIcon("Sliders") {
        stroke {
            moveTo(4f, 7f)
            lineTo(20f, 7f)
            circlePath(9f, 7f, 2f)
            moveTo(4f, 12f)
            lineTo(20f, 12f)
            circlePath(15f, 12f, 2f)
            moveTo(4f, 17f)
            lineTo(20f, 17f)
            circlePath(10.5f, 17f, 2f)
        }
    }

    val Search: ImageVector = buildIcon("Search") {
        stroke {
            circlePath(11f, 11f, 6.5f)
            moveTo(16f, 16f)
            lineTo(20.5f, 20.5f)
        }
    }

    val Filter: ImageVector = buildIcon("Filter") {
        stroke {
            moveTo(4f, 7f)
            lineTo(20f, 7f)
            moveTo(7f, 12f)
            lineTo(17f, 12f)
            moveTo(10f, 17f)
            lineTo(14f, 17f)
        }
    }

    val Sort: ImageVector = buildIcon("Sort") {
        stroke {
            moveTo(8f, 5f)
            lineTo(8f, 19f)
            moveTo(5f, 8f)
            lineTo(8f, 5f)
            lineTo(11f, 8f)
            moveTo(16f, 19f)
            lineTo(16f, 5f)
            moveTo(13f, 16f)
            lineTo(16f, 19f)
            lineTo(19f, 16f)
        }
    }

    val Calendar: ImageVector = buildIcon("Calendar") {
        stroke {
            roundedRectPath(3.5f, 5.5f, 20.5f, 20.5f, 2.3f)
            moveTo(3.5f, 10f)
            lineTo(20.5f, 10f)
            moveTo(8f, 3.5f)
            lineTo(8f, 7f)
            moveTo(16f, 3.5f)
            lineTo(16f, 7f)
        }
    }

    val Clock: ImageVector = buildIcon("Clock") {
        stroke {
            circlePath(12f, 12f, 8.5f)
            moveTo(12f, 7.5f)
            lineTo(12f, 12f)
            lineTo(15.5f, 14.2f)
        }
    }

    val Notes: ImageVector = buildIcon("Notes") {
        stroke {
            roundedRectPath(4.5f, 3.5f, 19.5f, 20.5f, 2.2f)
            moveTo(8f, 8.5f)
            lineTo(16f, 8.5f)
            moveTo(8f, 12.5f)
            lineTo(16f, 12.5f)
            moveTo(8f, 16.5f)
            lineTo(13f, 16.5f)
        }
    }

    val CreditCard: ImageVector = buildIcon("CreditCard") {
        stroke {
            roundedRectPath(3f, 5.5f, 21f, 18.5f, 2.4f)
            moveTo(3f, 10f)
            lineTo(21f, 10f)
            moveTo(7f, 14.8f)
            lineTo(11.5f, 14.8f)
        }
    }

    val MoreVert: ImageVector = buildIcon("MoreVert") {
        stroke(width = 2.2f) {
            circlePath(12f, 5.5f, 0.9f)
            circlePath(12f, 12f, 0.9f)
            circlePath(12f, 18.5f, 0.9f)
        }
    }

    val Edit: ImageVector = buildIcon("Edit") {
        stroke {
            moveTo(16.5f, 3.5f)
            lineTo(20.5f, 7.5f)
            lineTo(8f, 20f)
            lineTo(4f, 20f)
            lineTo(4f, 16f)
            close()
        }
    }

    val Trash: ImageVector = buildIcon("Trash") {
        stroke {
            moveTo(4f, 7f)
            lineTo(20f, 7f)
            moveTo(9f, 7f)
            lineTo(9f, 4.5f)
            lineTo(15f, 4.5f)
            lineTo(15f, 7f)
            moveTo(6.5f, 7f)
            lineTo(7.5f, 20f)
            lineTo(16.5f, 20f)
            lineTo(17.5f, 7f)
            moveTo(10f, 11f)
            lineTo(10f, 16.5f)
            moveTo(14f, 11f)
            lineTo(14f, 16.5f)
        }
    }

    val TrendUp: ImageVector = buildIcon("TrendUp") {
        stroke {
            moveTo(3f, 17f)
            lineTo(9f, 11f)
            lineTo(13f, 15f)
            lineTo(21f, 7f)
            moveTo(15f, 7f)
            lineTo(21f, 7f)
            lineTo(21f, 13f)
        }
    }

    val TrendDown: ImageVector = buildIcon("TrendDown") {
        stroke {
            moveTo(3f, 7f)
            lineTo(9f, 13f)
            lineTo(13f, 9f)
            lineTo(21f, 17f)
            moveTo(15f, 17f)
            lineTo(21f, 17f)
            lineTo(21f, 11f)
        }
    }

    val Wallet: ImageVector = buildIcon("Wallet") {
        stroke {
            roundedRectPath(3f, 6f, 21f, 19f, 2.5f)
            moveTo(16f, 12.5f)
            lineTo(21f, 12.5f)
            circlePath(16.5f, 12.5f, 0.8f)
            moveTo(5f, 6f)
            lineTo(17f, 3.8f)
            lineTo(17f, 6f)
        }
    }

    val PieChart: ImageVector = buildIcon("PieChart") {
        stroke {
            circlePath(12f, 12f, 8.5f)
            moveTo(12f, 3.5f)
            lineTo(12f, 12f)
            lineTo(19.5f, 15.5f)
        }
    }

    val Radar: ImageVector = buildIcon("Radar") {
        stroke {
            circlePath(12f, 12f, 2.2f)
            moveTo(7.5f, 16.5f)
            quadTo(4.5f, 12f, 7.5f, 7.5f)
            moveTo(16.5f, 7.5f)
            quadTo(19.5f, 12f, 16.5f, 16.5f)
            moveTo(4.8f, 19f)
            quadTo(0.8f, 12f, 4.8f, 5f)
            moveTo(19.2f, 5f)
            quadTo(23.2f, 12f, 19.2f, 19f)
        }
    }

    val Grid: ImageVector = buildIcon("Grid") {
        stroke {
            roundedRectPath(3.5f, 3.5f, 10.5f, 10.5f, 2f)
            roundedRectPath(13.5f, 3.5f, 20.5f, 10.5f, 2f)
            roundedRectPath(3.5f, 13.5f, 10.5f, 20.5f, 2f)
            roundedRectPath(13.5f, 13.5f, 20.5f, 20.5f, 2f)
        }
    }

    val BarChart: ImageVector = buildIcon("BarChart") {
        stroke {
            moveTo(4f, 20f)
            lineTo(20f, 20f)
            moveTo(7f, 20f)
            lineTo(7f, 12f)
            moveTo(12f, 20f)
            lineTo(12f, 6f)
            moveTo(17f, 20f)
            lineTo(17f, 9f)
        }
    }

    val FileExport: ImageVector = buildIcon("FileExport") {
        stroke {
            moveTo(14f, 3.5f)
            lineTo(6.5f, 3.5f)
            quadTo(5f, 3.5f, 5f, 5f)
            lineTo(5f, 19f)
            quadTo(5f, 20.5f, 6.5f, 20.5f)
            lineTo(17.5f, 20.5f)
            quadTo(19f, 20.5f, 19f, 19f)
            lineTo(19f, 8.5f)
            close()
            moveTo(14f, 3.5f)
            lineTo(14f, 8.5f)
            lineTo(19f, 8.5f)
            moveTo(9.5f, 14f)
            lineTo(15f, 14f)
            moveTo(12.8f, 11.8f)
            lineTo(15f, 14f)
            lineTo(12.8f, 16.2f)
        }
    }

    val CloudUpload: ImageVector = buildIcon("CloudUpload") {
        stroke {
            moveTo(6.5f, 18f)
            lineTo(5.5f, 18f)
            quadTo(2.5f, 18f, 2.5f, 14.8f)
            quadTo(2.5f, 12f, 5.5f, 11.5f)
            quadTo(6.5f, 6.5f, 12f, 6.5f)
            quadTo(17f, 6.5f, 18.2f, 11f)
            quadTo(21.5f, 11.5f, 21.5f, 14.8f)
            quadTo(21.5f, 18f, 18.5f, 18f)
            lineTo(17.5f, 18f)
            moveTo(12f, 20f)
            lineTo(12f, 12f)
            moveTo(9f, 14.8f)
            lineTo(12f, 11.8f)
            lineTo(15f, 14.8f)
        }
    }

    val CloudDownload: ImageVector = buildIcon("CloudDownload") {
        stroke {
            moveTo(6.5f, 18f)
            lineTo(5.5f, 18f)
            quadTo(2.5f, 18f, 2.5f, 14.8f)
            quadTo(2.5f, 12f, 5.5f, 11.5f)
            quadTo(6.5f, 6.5f, 12f, 6.5f)
            quadTo(17f, 6.5f, 18.2f, 11f)
            quadTo(21.5f, 11.5f, 21.5f, 14.8f)
            quadTo(21.5f, 18f, 18.5f, 18f)
            lineTo(17.5f, 18f)
            moveTo(12f, 11.5f)
            lineTo(12f, 19.5f)
            moveTo(9f, 16.8f)
            lineTo(12f, 19.8f)
            lineTo(15f, 16.8f)
        }
    }

    val Terminal: ImageVector = buildIcon("Terminal") {
        stroke {
            roundedRectPath(3f, 4.5f, 21f, 19.5f, 2.5f)
            moveTo(7f, 9.5f)
            lineTo(10.5f, 12.5f)
            lineTo(7f, 15.5f)
            moveTo(12.5f, 15.5f)
            lineTo(17f, 15.5f)
        }
    }

    // 18 Selectable Category Icons
    val Food: ImageVector = buildIcon("Food") {
        stroke {
            moveTo(7f, 4f)
            lineTo(7f, 11f)
            moveTo(5f, 4f)
            lineTo(5f, 8.5f)
            quadTo(5f, 11f, 7f, 11f)
            quadTo(9f, 11f, 9f, 8.5f)
            lineTo(9f, 4f)
            moveTo(7f, 11f)
            lineTo(7f, 20f)
            moveTo(16.5f, 4f)
            quadTo(19f, 4f, 19f, 9f)
            lineTo(19f, 13f)
            lineTo(16.5f, 13f)
            lineTo(16.5f, 20f)
            moveTo(16.5f, 4f)
            lineTo(16.5f, 13f)
        }
    }

    val Coffee: ImageVector = buildIcon("Coffee") {
        stroke {
            moveTo(4.5f, 9f)
            lineTo(16.5f, 9f)
            lineTo(15.5f, 16f)
            quadTo(15.2f, 19f, 10.5f, 19f)
            quadTo(5.8f, 19f, 5.5f, 16f)
            close()
            moveTo(16.5f, 10.5f)
            lineTo(18.5f, 10.5f)
            quadTo(20.5f, 10.5f, 20.5f, 12.8f)
            quadTo(20.5f, 15f, 18.2f, 15f)
            lineTo(15.8f, 15f)
            moveTo(8f, 4.5f)
            lineTo(8f, 6.5f)
            moveTo(12.5f, 4.5f)
            lineTo(12.5f, 6.5f)
        }
    }

    val Groceries: ImageVector = buildIcon("Groceries") {
        stroke {
            moveTo(3f, 4.5f)
            lineTo(6f, 4.5f)
            lineTo(8.2f, 15f)
            lineTo(18.5f, 15f)
            lineTo(20.5f, 7.5f)
            lineTo(6.8f, 7.5f)
            circlePath(9.5f, 19f, 1.4f)
            circlePath(17f, 19f, 1.4f)
        }
    }

    val Shopping: ImageVector = buildIcon("Shopping") {
        stroke {
            roundedRectPath(4.5f, 8f, 19.5f, 20f, 2.2f)
            moveTo(8.5f, 8f)
            lineTo(8.5f, 6.5f)
            quadTo(8.5f, 3.5f, 12f, 3.5f)
            quadTo(15.5f, 3.5f, 15.5f, 6.5f)
            lineTo(15.5f, 8f)
        }
    }

    val Transport: ImageVector = buildIcon("Transport") {
        stroke {
            moveTo(5f, 11f)
            lineTo(7f, 6f)
            lineTo(17f, 6f)
            lineTo(19f, 11f)
            roundedRectPath(3.5f, 11f, 20.5f, 17f, 2f)
            moveTo(6f, 17f)
            lineTo(6f, 19.5f)
            moveTo(18f, 17f)
            lineTo(18f, 19.5f)
            circlePath(7.5f, 14f, 1f)
            circlePath(16.5f, 14f, 1f)
        }
    }

    val Plane: ImageVector = buildIcon("Plane") {
        stroke {
            moveTo(12f, 3.5f)
            lineTo(13.5f, 9.5f)
            lineTo(20.5f, 13f)
            lineTo(20.5f, 15f)
            lineTo(13.5f, 13f)
            lineTo(13.5f, 18f)
            lineTo(16.5f, 20f)
            lineTo(16.5f, 21f)
            lineTo(12f, 19.8f)
            lineTo(7.5f, 21f)
            lineTo(7.5f, 20f)
            lineTo(10.5f, 18f)
            lineTo(10.5f, 13f)
            lineTo(3.5f, 15f)
            lineTo(3.5f, 13f)
            lineTo(10.5f, 9.5f)
            close()
        }
    }

    val Bills: ImageVector = buildIcon("Bills") {
        stroke {
            moveTo(13f, 3f)
            lineTo(5.5f, 13.5f)
            lineTo(12f, 13.5f)
            lineTo(11f, 21f)
            lineTo(18.5f, 10.5f)
            lineTo(12f, 10.5f)
            close()
        }
    }

    val Home: ImageVector = buildIcon("Home") {
        stroke {
            moveTo(3.5f, 11f)
            lineTo(12f, 4f)
            lineTo(20.5f, 11f)
            moveTo(5.5f, 9.5f)
            lineTo(5.5f, 20f)
            lineTo(18.5f, 20f)
            lineTo(18.5f, 9.5f)
            moveTo(10f, 20f)
            lineTo(10f, 14.5f)
            lineTo(14f, 14.5f)
            lineTo(14f, 20f)
        }
    }

    val Entertainment: ImageVector = buildIcon("Entertainment") {
        stroke {
            roundedRectPath(3.5f, 5f, 20.5f, 19f, 2.5f)
            moveTo(10f, 9.2f)
            lineTo(15.5f, 12f)
            lineTo(10f, 14.8f)
            close()
        }
    }

    val Healthcare: ImageVector = buildIcon("Healthcare") {
        stroke {
            moveTo(12f, 20f)
            quadTo(4f, 14.5f, 4f, 9.2f)
            quadTo(4f, 5f, 8f, 5f)
            quadTo(10.5f, 5f, 12f, 7.5f)
            quadTo(13.5f, 5f, 16f, 5f)
            quadTo(20f, 5f, 20f, 9.2f)
            quadTo(20f, 14.5f, 12f, 20f)
            moveTo(12f, 10f)
            lineTo(12f, 14f)
            moveTo(10f, 12f)
            lineTo(14f, 12f)
        }
    }

    val Fitness: ImageVector = buildIcon("Fitness") {
        stroke {
            moveTo(3.5f, 9.5f)
            lineTo(3.5f, 14.5f)
            moveTo(6.5f, 7.5f)
            lineTo(6.5f, 16.5f)
            moveTo(6.5f, 12f)
            lineTo(17.5f, 12f)
            moveTo(17.5f, 7.5f)
            lineTo(17.5f, 16.5f)
            moveTo(20.5f, 9.5f)
            lineTo(20.5f, 14.5f)
        }
    }

    val Education: ImageVector = buildIcon("Education") {
        stroke {
            moveTo(12f, 5f)
            lineTo(3f, 9.5f)
            lineTo(12f, 14f)
            lineTo(21f, 9.5f)
            close()
            moveTo(6.5f, 11.5f)
            lineTo(6.5f, 16.8f)
            quadTo(12f, 20f, 17.5f, 16.8f)
            lineTo(17.5f, 11.5f)
            moveTo(21f, 9.5f)
            lineTo(21f, 15.5f)
        }
    }

    val Gift: ImageVector = buildIcon("Gift") {
        stroke {
            roundedRectPath(3.5f, 8.5f, 20.5f, 12f, 1.2f)
            moveTo(5f, 12f)
            lineTo(5f, 20f)
            lineTo(19f, 20f)
            lineTo(19f, 12f)
            moveTo(12f, 8.5f)
            lineTo(12f, 20f)
            moveTo(12f, 8.5f)
            quadTo(7.5f, 8.5f, 7.5f, 5.8f)
            quadTo(7.5f, 3.8f, 10f, 4.5f)
            quadTo(12f, 5.2f, 12f, 8.5f)
            quadTo(12f, 5.2f, 14f, 4.5f)
            quadTo(16.5f, 3.8f, 16.5f, 5.8f)
            quadTo(16.5f, 8.5f, 12f, 8.5f)
        }
    }

    val Briefcase: ImageVector = buildIcon("Briefcase") {
        stroke {
            roundedRectPath(3.5f, 7.5f, 20.5f, 19.5f, 2.2f)
            moveTo(9f, 7.5f)
            lineTo(9f, 5.5f)
            quadTo(9f, 4f, 10.5f, 4f)
            lineTo(13.5f, 4f)
            quadTo(15f, 4f, 15f, 5.5f)
            lineTo(15f, 7.5f)
            moveTo(3.5f, 13f)
            lineTo(20.5f, 13f)
        }
    }

    val Electronics: ImageVector = buildIcon("Electronics") {
        stroke {
            roundedRectPath(6.5f, 3.5f, 17.5f, 20.5f, 2.2f)
            moveTo(10.5f, 6.2f)
            lineTo(13.5f, 6.2f)
            circlePath(12f, 17.5f, 0.9f)
        }
    }

    val Pets: ImageVector = buildIcon("Pets") {
        stroke {
            circlePath(6.5f, 9.5f, 1.6f)
            circlePath(10f, 6.5f, 1.6f)
            circlePath(14f, 6.5f, 1.6f)
            circlePath(17.5f, 9.5f, 1.6f)
            moveTo(8f, 15.5f)
            quadTo(8f, 12f, 12f, 12f)
            quadTo(16f, 12f, 16f, 15.5f)
            quadTo(16f, 19f, 12f, 19f)
            quadTo(8f, 19f, 8f, 15.5f)
            close()
        }
    }

    val Sparkles: ImageVector = buildIcon("Sparkles") {
        stroke {
            moveTo(12f, 3.5f)
            quadTo(12.5f, 11.5f, 20.5f, 12f)
            quadTo(12.5f, 12.5f, 12f, 20.5f)
            quadTo(11.5f, 12.5f, 3.5f, 12f)
            quadTo(11.5f, 11.5f, 12f, 3.5f)
            close()
        }
    }

    val Tag: ImageVector = buildIcon("Tag") {
        stroke {
            moveTo(3.5f, 12f)
            lineTo(3.5f, 4.5f)
            lineTo(11f, 4.5f)
            lineTo(20f, 13.5f)
            lineTo(13.5f, 20f)
            close()
            circlePath(7.8f, 8.2f, 1.1f)
        }
    }

    val CategoryIconOptions: List<CategoryIconOption> = listOf(
        CategoryIconOption("food", "Dining", Food),
        CategoryIconOption("coffee", "Coffee", Coffee),
        CategoryIconOption("groceries", "Groceries", Groceries),
        CategoryIconOption("shopping", "Shopping", Shopping),
        CategoryIconOption("transport", "Transport", Transport),
        CategoryIconOption("plane", "Travel", Plane),
        CategoryIconOption("bills", "Bills", Bills),
        CategoryIconOption("home", "Home", Home),
        CategoryIconOption("entertainment", "Media", Entertainment),
        CategoryIconOption("healthcare", "Health", Healthcare),
        CategoryIconOption("fitness", "Fitness", Fitness),
        CategoryIconOption("education", "Education", Education),
        CategoryIconOption("gift", "Gifts", Gift),
        CategoryIconOption("briefcase", "Work", Briefcase),
        CategoryIconOption("electronics", "Tech", Electronics),
        CategoryIconOption("pets", "Pets", Pets),
        CategoryIconOption("sparkles", "Care", Sparkles),
        CategoryIconOption("tag", "General", Tag)
    )

    private val optionByKey = CategoryIconOptions.associateBy { it.key.lowercase(Locale.US) }

    @Volatile
    private var customIconKeyMap: Map<String, String> = emptyMap()

    var iconRevision by mutableStateOf(0L)
        private set

    fun syncCustomIcons(customMap: Map<String, String>) {
        if (customIconKeyMap == customMap) return
        customIconKeyMap = customMap
        if (Looper.myLooper() == Looper.getMainLooper()) {
            iconRevision = System.currentTimeMillis()
        } else {
            Handler(Looper.getMainLooper()).post {
                iconRevision = System.currentTimeMillis()
            }
        }
    }

    fun byKey(iconKey: String): ImageVector? {
        return optionByKey[iconKey.trim().lowercase(Locale.US)]?.icon
    }

    fun defaultKeyFor(categoryName: String): String {
        val key = categoryName.trim().lowercase(Locale.US)
        customIconKeyMap[key]?.takeIf { it.isNotBlank() }?.let { return it }
        return when (key) {
            "food", "dining" -> "food"
            "coffee", "cafe", "drinks" -> "coffee"
            "transport", "fuel", "toll" -> "transport"
            "travel", "flight", "holiday" -> "plane"
            "shopping", "clothes" -> "shopping"
            "groceries", "mart", "supermarket" -> "groceries"
            "bills", "utilities", "telco" -> "bills"
            "home", "rent", "housing" -> "home"
            "entertainment", "movies", "games", "subscriptions" -> "entertainment"
            "healthcare", "health", "medical", "pharmacy" -> "healthcare"
            "fitness", "gym", "sports" -> "fitness"
            "education", "books", "study" -> "education"
            "gift", "gifts", "charity", "family" -> "gift"
            "work", "business", "office" -> "briefcase"
            "electronics", "tech", "gadgets" -> "electronics"
            "pets", "pet" -> "pets"
            "beauty", "personal care" -> "sparkles"
            else -> "tag"
        }
    }

    fun forCategory(
        categoryName: String,
        isIncome: Boolean = false,
        explicitKey: String = ""
    ): ImageVector {
        @Suppress("UNUSED_VARIABLE")
        val rev = iconRevision

        if (explicitKey.isNotBlank()) {
            byKey(explicitKey)?.let { return it }
        }

        val normalized = categoryName.trim().lowercase(Locale.US)
        if (normalized == "all") return Grid

        customIconKeyMap[normalized]?.let { savedKey ->
            byKey(savedKey)?.let { return it }
        }

        if (isIncome) return TrendUp
        if (normalized in setOf("income", "salary", "bonus", "freelance", "refund")) {
            return TrendUp
        }

        return byKey(defaultKeyFor(normalized)) ?: Tag
    }
}
