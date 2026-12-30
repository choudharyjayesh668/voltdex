package com.jayesh.voltdex.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jayesh.voltdex.R

@Composable
fun VoltDexBrandMark(modifier: Modifier = Modifier, size: Dp = 32.dp) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Image(
        painter = painterResource(if (dark) R.drawable.ic_voltdex_logo_dark else R.drawable.ic_voltdex_logo),
        contentDescription = null,
        modifier = modifier.size(size)
    )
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
