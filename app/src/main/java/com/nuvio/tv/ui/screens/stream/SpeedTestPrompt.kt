package com.nuvio.tv.ui.screens.stream

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nuvio.tv.keyboard.KeyboardDialog as Dialog
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.nuvio.tv.R
import com.nuvio.tv.ui.theme.NuvioTheme
import kotlin.math.roundToInt

/**
 * The speed test card for Play best. Three looks:
 * - [resultMbps] null: the one-time question, with Not now / Test now.
 * - [running]: progress while the ~10 second test runs (no buttons, no dismiss).
 * - [resultMbps] set: the measured speed (0 means the test could not finish), with a Play best button.
 * The caller decides what each button does.
 */
@Composable
internal fun SpeedTestPrompt(
    running: Boolean,
    resultMbps: Double?,
    onRun: () -> Unit,
    onNotNow: () -> Unit,
    onContinue: () -> Unit,
) {
    Dialog(onDismissRequest = { if (!running) onNotNow() }) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .background(NuvioTheme.colors.Background, RoundedCornerShape(16.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(
                    if (resultMbps != null) R.string.speed_test_result_title
                    else R.string.speed_test_prompt_title
                ),
                style = MaterialTheme.typography.titleLarge,
                color = NuvioTheme.colors.TextPrimary,
            )
            Text(
                text = when {
                    running -> stringResource(R.string.speed_test_prompt_running)
                    resultMbps == null -> stringResource(R.string.speed_test_prompt_body)
                    resultMbps > 0.0 -> stringResource(
                        R.string.speed_test_result_body,
                        resultMbps.roundToInt()
                    )
                    else -> stringResource(R.string.speed_test_result_failed)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = NuvioTheme.colors.TextSecondary,
            )
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
            ) {
                when {
                    running -> Unit
                    resultMbps == null -> {
                        Button(onClick = onNotNow) {
                            Text(stringResource(R.string.speed_test_prompt_not_now))
                        }
                        Button(onClick = onRun) {
                            Text(stringResource(R.string.speed_test_prompt_run))
                        }
                    }
                    else -> {
                        Button(onClick = onContinue) {
                            Text(stringResource(R.string.speed_test_result_continue))
                        }
                    }
                }
            }
        }
    }
}
