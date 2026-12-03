package com.example.aftermath.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

internal enum class FinanceIcon(val path: String) {
    Home("M3 10.5 12 3l9 7.5V20a1 1 0 0 1-1 1h-5v-7H9v7H4a1 1 0 0 1-1-1Z"),
    Transactions("M3 7h16m-4-4 4 4-4 4m6 6H5m4-4-4 4 4 4"),
    Budget("M4 4h16a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1Zm-1 5h18m-12 4h6m-6 4h4"),
    Insights("M4 4v16h16M8 16v-3m5 3V9m5 7V6"),
    Settings("M10 3h4l.5 2.4 1.8 1 2.3-.7 2 3.5-1.8 1.6v2.1l1.8 1.6-2 3.5-2.3-.7-1.8 1L14 21h-4l-.5-2.4-1.8-1-2.3.7-2-3.5 1.8-1.6v-2.1L3.4 9.2l2-3.5 2.3.7 1.8-1Z M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6Z"),
    Back("m10 5-7 7 7 7m-7-7h18"),
    Left("m14 6-6 6 6 6"),
    Right("m10 6 6 6-6 6"),
    Down("m6 9 6 6 6-6"),
    Up("m6 15 6-6 6 6"),
    Add("M12 5v14M5 12h14"),
    Close("m6 6 12 12M18 6 6 18"),
    Check("m5 12 4 4 10-10"),
    Select("M10 3H5a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-5M8 10l4 4 8-9"),
    Calendar("M5 5h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2Zm2-2v4m10-4v4M3 10h18m-13 5h1m4 0h1m-6 3h1"),
    Refresh("M20 10a8 8 0 1 0 0 4m0-10v6h-6"),
    Undo("M4 6v6h6m-6 0 4.1-4.1A7 7 0 0 1 20 13a7 7 0 0 1-7 7"),
    Edit("m4 16 12-12a2.1 2.1 0 0 1 3 3L7 19l-4 1Zm10-10 3 3"),
    Trash("M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13M10 11v5m4-5v5"),
    Exclude("M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18ZM6 18 18 6"),
    Info("M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18Zm0 8v5m0-8h.01"),
    Copy("M9 9h10a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H9a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2ZM5 16H4a1 1 0 0 1-1-1V5a2 2 0 0 1 2-2h10a1 1 0 0 1 1 1v2"),
    Search("M10 3a7 7 0 1 0 0 14 7 7 0 0 0 0-14Zm5 12 6 6"),
    Credit("M17 7 7 17m0-8v8h8"),
    Debit("M7 17 17 7M9 7h8v8"),
    Account("M3 10 12 4l9 6m-18 0h18M5 20h14m-12-7v4m5-4v4m5-4v4"),
    Review("M5 4h14a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H9l-6 3V6a2 2 0 0 1 2-2Zm3 6h8m-8 4h5"),
    Bell("M6 9a6 6 0 0 1 12 0c0 5 2 6 2 7H4c0-1 2-2 2-7Zm4 10a2 2 0 0 0 4 0"),
    Shield("m12 3 8 3v6c0 5-4.5 7.7-8 9-3.5-1.3-8-4-8-9V6Zm-3 9 2 2 4-4"),
    Backup("M4 16v4h16v-4M12 16V4m-4 4 4-4 4 4"),
    Widget("M4 4h7v7H4Zm9 2 4-3 4 3-4 4Zm-9 7h7v7H4Zm9 0h7v7h-7Z"),
    Filter("M4 6h16M7 12h10m-7 6h4"),
    TrendUp("m3 17 6-6 4 4 7-8m-5 0h5v5"),
    TrendDown("m3 7 6 6 4-4 7 8m-5 0h5v-5"),
    Target("M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18Zm0 5a4 4 0 1 0 0 8 4 4 0 0 0 0-8Z")
}

@Composable
internal fun AppIcon(icon: FinanceIcon, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    val path = remember(icon) { PathParser().parsePathString(icon.path).toPath() }
    Canvas(modifier.size(20.dp)) {
        scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) {
            drawPath(path, tint, style = Stroke(width = 1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
internal fun IconTile(icon: FinanceIcon, tint: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Surface(modifier = Modifier.size(38.dp), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceVariant) {
        Box(contentAlignment = Alignment.Center) { AppIcon(icon, Modifier.size(18.dp), tint) }
    }
}
