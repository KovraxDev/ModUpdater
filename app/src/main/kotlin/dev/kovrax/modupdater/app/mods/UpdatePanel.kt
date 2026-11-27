package dev.kovrax.modupdater.app.mods

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.kovrax.modupdater.app.AppTheme
import dev.kovrax.modupdater.app.Design
import dev.kovrax.modupdater.core.update.ModUpdateOutcome
import dev.kovrax.modupdater.core.update.UpdateProgress
import dev.kovrax.modupdater.core.update.UpdateReport
import dev.kovrax.modupdater.core.update.UpdateStage

/**
 * Inline card above the mod list for "Update all": confirm → progress → result. Inline instead of
 * a dialog window so nothing pops up over the game (BRAIN.md: no focus stealing).
 */
@Composable
fun UpdatePanel(
    run: UpdateRun,
    confirming: Boolean,
    updateCount: Int,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val content: (@Composable () -> Unit)? = when {
        run is UpdateRun.Running -> { { Running(run) } }
        run is UpdateRun.Done -> { { Result(run.report, onDismiss) } }
        run is UpdateRun.Failed -> { { Message("Update failed: ${run.message}", AppTheme.colors.bad, onDismiss) } }
        confirming -> { { Confirm(updateCount, onConfirm, onCancel) } }
        else -> null
    }
    if (content != null) {
        Surface(shape = Design.CardShape, color = MaterialTheme.colorScheme.surface, modifier = modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) { content() }
        }
    }
}

@Composable
private fun Confirm(count: Int, onConfirm: () -> Unit, onCancel: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(if (count == 1) "Update 1 mod?" else "Update $count mods?", style = MaterialTheme.typography.titleSmall)
            Text(
                "Close Minecraft first. Old jars are backed up to mods-backup and can be rolled back.",
                style = MaterialTheme.typography.bodySmall,
                color = AppTheme.colors.textSecondary,
            )
        }
        TextButton(onClick = onCancel) { Text("Cancel") }
        Spacer(Modifier.padding(4.dp))
        Button(onClick = onConfirm) { Text("Update") }
    }
}

fun progressText(p: UpdateProgress?): String = when (p?.stage) {
    null -> "Starting…"
    UpdateStage.DOWNLOAD, UpdateStage.VERIFY -> "Downloading ${p.done} of ${p.total}…"
    UpdateStage.BACKUP -> "Backing up old jars…"
    UpdateStage.SWAP -> "Installing ${p.done} of ${p.total}…"
}

@Composable
private fun Running(run: UpdateRun.Running) {
    val p = run.progress
    Text(progressText(p), style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(10.dp))
    if (p == null || p.total == 0) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    } else {
        LinearProgressIndicator(progress = { p.done.toFloat() / p.total }, modifier = Modifier.fillMaxWidth())
    }
}

/** "Updated 11 mods · 1 failed". */
fun UpdateReport.summaryLine(): String {
    val ok = updated.size
    val bad = failed.size
    val first = if (ok == 1) "Updated 1 mod" else "Updated $ok mods"
    return if (bad == 0) first else "$first · $bad failed"
}

@Composable
private fun Result(report: UpdateReport, onDismiss: () -> Unit) {
    Row(verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                report.summaryLine(),
                style = MaterialTheme.typography.titleSmall,
                color = if (report.failed.isEmpty()) AppTheme.colors.good else AppTheme.colors.warn,
            )
            report.failed.take(MaxFailuresShown).forEach { r ->
                val f = r.outcome as ModUpdateOutcome.Failed
                Text(
                    "${r.update.name}: ${f.reason}",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppTheme.colors.textSecondary,
                )
            }
            if (report.failed.size > MaxFailuresShown) {
                Text("and ${report.failed.size - MaxFailuresShown} more", style = MaterialTheme.typography.bodySmall, color = AppTheme.colors.textSecondary)
            }
            report.problems.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = AppTheme.colors.warn) }
        }
        TextButton(onClick = onDismiss) { Text("OK") }
    }
}

private const val MaxFailuresShown = 5

@Composable
private fun Message(text: String, color: androidx.compose.ui.graphics.Color, onDismiss: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = color, modifier = Modifier.weight(1f))
        TextButton(onClick = onDismiss) { Text("OK") }
    }
}
