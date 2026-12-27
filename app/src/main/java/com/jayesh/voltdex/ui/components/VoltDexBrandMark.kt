package com.jayesh.voltdex.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cable
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material.icons.outlined.ElectricalServices
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Outlet
import androidx.compose.material.icons.outlined.Power
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.ToggleOn
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Custom minimal geometric lightning-bolt vector mark for VoltDex.
 */
val VoltDexBoltVector: ImageVector by lazy {
    ImageVector.Builder(
        name = "VoltDexBolt",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(fill = SolidColor(Color.White)) {
            moveTo(13.4f, 2.5f)
            lineTo(5.2f, 13.1f)
            horizontalLineTo(11.3f)
            lineTo(10.1f, 21.5f)
            lineTo(18.8f, 10.6f)
            horizontalLineTo(12.6f)
            close()
        }
    }.build()
}

@Composable
fun VoltDexBrandMark(
    modifier: Modifier = Modifier,
    size: Dp = 32.dp
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.primary),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = VoltDexBoltVector,
            contentDescription = "VoltDex brand mark",
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(size * 0.65f)
        )
    }
}

fun categoryIconFor(categoryName: String): ImageVector = when (categoryName.lowercase()) {
    "switches" -> Icons.Outlined.ToggleOn
    "sockets" -> Icons.Outlined.Outlet
    "wires" -> Icons.Outlined.Cable
    "mcbs" -> Icons.Outlined.ElectricalServices
    "rccbs" -> Icons.Outlined.Shield
    "distribution boards" -> Icons.Outlined.GridView
    "fan regulators" -> Icons.Outlined.Tune
    "modular plates" -> Icons.Outlined.CropSquare
    "led lights" -> Icons.Outlined.Lightbulb
    "extension boards" -> Icons.Outlined.Power
    "bell switches" -> Icons.Outlined.Notifications
    else -> Icons.Outlined.Extension
}

fun categoryDisplayLabel(categoryName: String): String = when (categoryName) {
    "Electrical accessories" -> "Accessories"
    "Distribution boards" -> "Distribution Boards"
    "Fan regulators" -> "Fan Regulators"
    "Modular plates" -> "Modular Plates"
    "LED lights" -> "LED Lights"
    "Extension boards" -> "Extension Boards"
    "Bell switches" -> "Bell Switches"
    else -> categoryName
}

fun companyMonogram(companyName: String): String {
    val words = companyName.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
    return when {
        words.size >= 2 -> "${words[0].first()}${words[1].first()}".uppercase()
        companyName.length >= 2 -> companyName.take(2).uppercase()
        else -> companyName.uppercase()
    }
}
