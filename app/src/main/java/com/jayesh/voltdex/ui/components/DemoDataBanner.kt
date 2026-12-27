package com.jayesh.voltdex.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jayesh.voltdex.ui.theme.VoltDexThemeTokens

@Composable
fun DemoDataBadge(
    modifier: Modifier = Modifier,
    text: String = "Demo Data • Synthetic prices only"
) {
    val extended = VoltDexThemeTokens.colors
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = extended.demoBadgeBackground,
        border = BorderStroke(1.dp, extended.demoBadgeBorder)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Info,
                contentDescription = "Demo dataset notice",
                tint = extended.demoBadgeContent,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = extended.demoBadgeContent
            )
        }
    }
}
