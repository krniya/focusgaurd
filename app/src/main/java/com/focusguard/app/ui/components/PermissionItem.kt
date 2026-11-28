package com.focusguard.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.focusguard.app.ui.theme.Fg

/** Permission line with a live status: check mark when granted, "Allow" pill otherwise. */
@Composable
fun PermissionItem(title: String, subtitle: String, granted: Boolean, actionLabel: String = "Allow", onGrant: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.width(12.dp))
        if (granted) {
            Icon(Icons.Rounded.CheckCircle, "Granted", tint = Fg.Accent, modifier = Modifier.size(28.dp))
        } else {
            Text(
                actionLabel,
                color = Fg.OnCream,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(CircleShape).background(Fg.Cream).clickable(onClick = onGrant)
                    .padding(horizontal = 18.dp, vertical = 9.dp),
            )
        }
    }
}
