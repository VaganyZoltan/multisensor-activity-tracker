package com.example.shoemonitor

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat

/** Arbitrary limits of the demo, they are not validated */
private const val MEDIUM_RISK_PERCENT = 30f
private const val HIGH_RISK_PERCENT = 60f

/** Number of loads shown in the history and used for the average */
private const val RECENT_COUNT = 5

/** @param loads the evaluated loads of each shoe, newest last */
@Composable
fun SprainTab(
    loads: Map<ShoeSide, List<LoadResult>>,
    warning: SprainWarningSettings,
    onWarningChange: (SprainWarningSettings) -> Unit,
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(scrollState)
            .padding(start = 16.dp, end = 16.dp, top = statusChipSpace, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Bokaficam predikció (demo)", style = MaterialTheme.typography.titleLarge)
        val model = warning.model
        PrimaryTabRow(selectedTabIndex = model.ordinal) {
            SprainModel.entries.forEach { option ->
                Tab(
                    selected = model == option,
                    onClick = { onWarningChange(warning.copy(model = option)) },
                    text = { Text(option.tabTitle) },
                )
            }
        }
        Text(
            "${model.explanation} Kísérleti, nem orvosi eszköz.",
            style = MaterialTheme.typography.bodySmall,
        )
        WarningControls(warning, onWarningChange)
        ShoeSide.entries.forEach { side -> ShoeRiskCard(side, loads[side].orEmpty(), model) }
    }
}

/** Switches the notifications of both feet, the menu next to it selects their common threshold. */
@Composable
private fun WarningControls(settings: SprainWarningSettings, onChange: (SprainWarningSettings) -> Unit) {
    val context = LocalContext.current
    var isDenied by rememberSaveable { mutableStateOf(false) }
    var isMenuOpen by remember { mutableStateOf(false) }

    fun areNotificationsAllowed() = NotificationManagerCompat.from(context).areNotificationsEnabled()

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        isDenied = !isGranted
        if (isGranted) onChange(settings.copy(isEnabled = true))
    }

    fun toggle() {
        when {
            settings.isEnabled -> onChange(settings.copy(isEnabled = false))
            areNotificationsAllowed() -> {
                isDenied = false
                onChange(settings.copy(isEnabled = true))
            }

            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)

            else -> isDenied = true
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val label: @Composable RowScope.() -> Unit = {
                Icon(
                    painter = painterResource(R.drawable.ic_bell),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(if (settings.isEnabled) "Értesítések: be" else "Értesítések: ki")
            }
            // Filled while switched on
            if (settings.isEnabled) {
                Button(onClick = ::toggle, modifier = Modifier.weight(1f), content = label)
            } else {
                OutlinedButton(onClick = ::toggle, modifier = Modifier.weight(1f), content = label)
            }
            Box {
                OutlinedButton(onClick = { isMenuOpen = true }) {
                    Text("Határ: ${settings.model.formatThreshold(settings.thresholdPercent)} ▾")
                }
                DropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
                    SprainWarningSettings.THRESHOLD_OPTIONS.forEach { percent ->
                        DropdownMenuItem(
                            text = {
                                val mark = if (percent == settings.thresholdPercent) "✓ " else ""
                                Text(mark + settings.model.formatThreshold(percent))
                            },
                            onClick = {
                                isMenuOpen = false
                                onChange(settings.copy(thresholdPercent = percent))
                            },
                        )
                    }
                }
            }
        }
        if ((isDenied || settings.isEnabled) && !areNotificationsAllowed()) {
            Text(
                "Az alkalmazás értesítései le vannak tiltva a rendszerben.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
            TextButton(
                onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    )
                }
            ) { Text("Beállítások megnyitása") }
        }
    }
}

@Composable
private fun ShoeRiskCard(side: ShoeSide, loads: List<LoadResult>, model: SprainModel) {
    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(side.title, style = MaterialTheme.typography.titleMedium)
            val last = loads.lastOrNull()
            if (last == null) {
                Text("Még nem volt kiértékelhető terhelés.")
                return@Column
            }

            val value = model.value(last)
            // The risk levels are the same in both models
            val (color, label) = risk(last.outerEdgePercent)
            Text(model.format(value), style = MaterialTheme.typography.displayMedium, color = color)
            Text(label, color = color)
            LinearProgressIndicator(
                progress = { model.barFraction(value).coerceIn(0f, 1f) },
                color = color,
                modifier = Modifier.fillMaxWidth(),
            )
            Text("A1 = ${last.a1} · A2 = ${last.a2}")

            val recent = loads.takeLast(RECENT_COUNT)
            val average = recent.map { model.value(it) }.average().toFloat()
            Text("Utolsó ${recent.size} terhelés átlaga: ${model.format(average)}")
            Text(
                "Előzmény (legújabb elöl): " +
                    // Separated by semicolons, as the numbers may contain decimal commas
                    recent.reversed().joinToString("; ") { model.format(model.value(it)) },
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

private fun risk(percent: Float): Pair<Color, String> = when {
    // A2 / A1 of at least 1: the big toe gets as much load as the outer edge
    percent <= 0f -> Color(0xFF43A047) to "Gyakorlatilag nincs kockázat"
    percent >= HIGH_RISK_PERCENT -> Color(0xFFE53935) to "Nagy kockázat"
    percent >= MEDIUM_RISK_PERCENT -> Color(0xFFFB8C00) to "Közepes kockázat"
    else -> Color(0xFF43A047) to "Alacsony kockázat"
}
