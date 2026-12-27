package com.example.aftermath.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.size
import com.example.aftermath.MainActivity

internal val WidgetBackground = Color(0xFF1D1D1D)
internal val WidgetForeground = Color(0xFFF2F2F2)
internal const val WIDGET_PAGE_ACTION = "com.example.aftermath.OPEN_WIDGET_PAGE"

internal fun openWidgetPage(context: Context, route: String): Action = actionStartActivity(
    Intent(context, MainActivity::class.java)
        .setAction(WIDGET_PAGE_ACTION)
        .setData(Uri.parse("aftermath://widget/$route"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
)

@Composable
internal fun WidgetIconButton(icon: Int, description: String, action: Action) {
    Box(GlanceModifier.size(28.dp).clickable(action), contentAlignment = Alignment.Center) {
        Image(ImageProvider(icon), contentDescription = description, modifier = GlanceModifier.size(18.dp))
    }
}
