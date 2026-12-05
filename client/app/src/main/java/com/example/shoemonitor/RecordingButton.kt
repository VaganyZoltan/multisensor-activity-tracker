package com.example.shoemonitor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

/** Starts and stops the logging into a CSV file, which always contains both shoes. */
@Composable
fun RecordingButton(
    recording: RecordingState,
    canRecord: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Button(
            onClick = if (recording.isActive) onStop else onStart,
            enabled = recording.isActive || canRecord,
            shape = RoundedCornerShape(16.dp),
            colors = if (recording.isActive) {
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                )
            } else {
                ButtonDefaults.buttonColors()
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp),
        ) {
            Icon(
                painter = painterResource(if (recording.isActive) R.drawable.ic_stop else R.drawable.ic_record),
                contentDescription = null,
                modifier = Modifier.size(28.dp),
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                if (recording.isActive) "Naplózás leállítása" else "Naplózás indítása",
                style = MaterialTheme.typography.titleMedium,
            )
        }

        val counts = ShoeSide.entries.joinToString(" · ") {
            "${it.shortTitle}: ${recording.sampleCount(it)} minta"
        }
        val status = when {
            recording.isActive -> "Naplózás folyamatban – $counts"
            recording.samples.isNotEmpty() -> "Mentve a CSV fülre – $counts"
            !canRecord -> "A naplózáshoz csatlakoztass legalább egy cipőt"
            else -> null
        }
        status?.let { Text(it, style = MaterialTheme.typography.labelMedium) }
    }
}
