package com.jayesh.voltdex.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jayesh.voltdex.data.sync.SyncPhase
import com.jayesh.voltdex.data.sync.SyncUiState
import com.jayesh.voltdex.ui.theme.VoltDexThemeTokens
import java.text.DateFormat
import java.time.Instant
import java.util.Date

object SyncStatusText {
    fun formatLastUpdated(timestampMs: Long?): String {
        if (timestampMs == null || timestampMs <= 0L) return "Never"
        return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date(timestampMs))
    }

    fun formatPublishedAt(isoUtc: String?): String {
        val text = isoUtc?.trim().orEmpty()
        if (text.isEmpty()) return "—"
        return try {
            val epochMs = Instant.parse(text).toEpochMilli()
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(Date(epochMs))
        } catch (_: Exception) {
            "—"
        }
    }

    fun formatPhase(syncState: SyncUiState): String = when (val phase = syncState.phase) {
        SyncPhase.Idle -> when {
            syncState.catalogueVersion != null -> "Catalogue v${syncState.catalogueVersion}"
            else -> "Not synced yet"
        }
        SyncPhase.Checking -> "Checking for updates..."
        is SyncPhase.Downloading -> {
            val total = phase.totalCount
            if (total != null && total > 0) {
                "Updating catalogue (${phase.downloadedCount}/$total)"
            } else {
                "Updating catalogue..."
            }
        }
        SyncPhase.Activating -> "Updating catalogue..."
        SyncPhase.UpToDate -> "Up to date"
        SyncPhase.Offline -> "Offline — showing saved catalogue"
        SyncPhase.NotConfigured -> "Offline catalogue"
        is SyncPhase.Failed -> "Update failed — retry"
    }
}

@Composable
fun SyncStatusPill(
    syncState: SyncUiState,
    modifier: Modifier = Modifier,
    onRetry: (() -> Unit)? = null
) {
    val extended = VoltDexThemeTokens.colors
    val phase = syncState.phase
    val canRetry = onRetry != null && (phase is SyncPhase.Failed || phase is SyncPhase.Offline)
    val label = SyncStatusText.formatPhase(syncState)

    val tint = when (phase) {
        is SyncPhase.Failed -> MaterialTheme.colorScheme.error
        SyncPhase.UpToDate -> extended.price
        SyncPhase.Checking, is SyncPhase.Downloading, SyncPhase.Activating -> MaterialTheme.colorScheme.primary
        else -> extended.secondaryText
    }

    Surface(
        modifier = modifier.then(
            if (canRetry) Modifier.clickable { onRetry?.invoke() } else Modifier
        ),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, extended.border)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            when (phase) {
                SyncPhase.Checking, is SyncPhase.Downloading, SyncPhase.Activating -> {
                    CircularProgressIndicator(
                        modifier = Modifier.size(13.dp),
                        strokeWidth = 1.8.dp,
                        color = tint
                    )
                }
                SyncPhase.UpToDate -> Icon(
                    imageVector = Icons.Outlined.CheckCircle,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(15.dp)
                )
                SyncPhase.Offline, SyncPhase.NotConfigured -> Icon(
                    imageVector = Icons.Outlined.CloudOff,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(15.dp)
                )
                is SyncPhase.Failed -> Icon(
                    imageVector = Icons.Outlined.ErrorOutline,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(15.dp)
                )
                SyncPhase.Idle -> Icon(
                    imageVector = Icons.Outlined.Sync,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(15.dp)
                )
            }
            Text(
                text = if (syncState.catalogueVersion != null && phase == SyncPhase.UpToDate) {
                    "$label • v${syncState.catalogueVersion}"
                } else {
                    label
                },
                style = MaterialTheme.typography.labelMedium,
                color = tint
            )
        }
    }
}
