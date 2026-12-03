package com.example.aftermath.widget

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.size

internal val WidgetBackground = Color(0xFF1D1D1D)
internal val WidgetForeground = Color(0xFFF2F2F2)

@Composable
internal fun WidgetIconButton(icon: Int, description: String, action: Action) {
    Box(GlanceModifier.size(28.dp).clickable(action), contentAlignment = Alignment.Center) {
        Image(ImageProvider(icon), contentDescription = description, modifier = GlanceModifier.size(18.dp))
    }
}
