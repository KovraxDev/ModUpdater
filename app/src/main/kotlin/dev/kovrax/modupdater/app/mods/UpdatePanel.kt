package dev.kovrax.modupdater.app.mods

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kovrax.modupdater.app.AppTheme
import dev.kovrax.modupdater.app.Design
import dev.kovrax.modupdater.core.backup.RollbackReport
import dev.kovrax.modupdater.core.backup.Snapshot
import dev.kovrax.modupdater.core.update.ModUpdateOutcome
import dev.kovrax.modupdater.core.update.UpdateProgress
import dev.kovrax.modupdater.core.update.UpdateReport
import dev.kovrax.modupdater.core.update.UpdateStage
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Which question the panel is asking before something changes `mods/`. */
enum class PendingConfirm { UPDATE, ROLLBACK }

/**
 * Inline card above the mod list: confirm → progress → summary, for "Update all" and
 * "Roll back last update". Inline instead of a dialog window so nothing pops up over the game.
 */
@Composable
fun UpdatePanel(
    run: UpdateRun,
    confirm: PendingConfirm?,
    updateCount: Int,
    lastBackup: Snapshot?,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onRollBack: () -> Unit,
    modifier: Modifier = Modifier,
    canRelaunch: Boolean = false,
    onCloseGame: () -> Unit = {},
    onRelaunch: () -> Unit = {},
) {
    val content: (@Composable () -> Unit)? = when {
        run is UpdateRun.Running -> { { Running(progressText(run.progress), run.progress) } }
        run == UpdateRun.RollingBack -> { { Running("Rolling back…", null) } }
        run == UpdateRun.CheckingGame -> { { Running("Checking whether Minecraft is running…", null) } }
        run is UpdateRun.GameRunning -> { { GameRunning(run, onCloseGame, onDismiss) } }
        run is UpdateRun.Done -> { { UpdateSummary(run.report, lastBackup != null, canRelaunch, onDismiss, onRollBack, onRelaunch) } }
        run is UpdateRun.RolledBack -> { { RollbackSummary(run.report, canRelaunch, onDismiss, onRelaunch) } }
        run is UpdateRun.Failed -> { { Message(run.message, AppTheme.colors.bad, onDismiss) } }
        confirm == PendingConfirm.UPDATE && updateCount > 0 -> { {
            Confirm(
                if (updateCount == 1) "Update 1 mod?" else "Update $updateCount mods?",
                "Close Minecraft first. Old jars are backed up to mods-backup and can be rolled back.",
                "Update", onConfirm, onCancel,
            )
        } }
        confirm == PendingConfirm.ROLLBACK && lastBackup != null -> { {
            val n = lastBackup.manifest.originals.size
            Confirm(
                "Roll back the update from ${lastBackup.timeText()}?",
                "Puts back ${if (n == 1) "1 old jar" else "$n old jars"} and removes the ones that update added. Close Minecraft first.",
                "Roll back", onConfirm, onCancel,
            )
        } }
        else -> null
    }
    if (content != null) {
        Surface(shape = Design.CardShape, color = MaterialTheme.colorScheme.surface, modifier = modifier.fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) { content() }
        }
    }
}

private val SnapshotTime = DateTimeFormatter.ofPattern("d MMM, HH:mm").withZone(ZoneId.systemDefault())

fun Snapshot.timeText(): String = SnapshotTime.format(createdAt)

@Composable
private fun Confirm(title: String, detail: String, action: String, onConfirm: () -> Unit, onCancel: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = AppTheme.colors.textSecondary)
        }
        TextButton(onClick = onCancel) { Text("Cancel") }
        Spacer(Modifier.width(8.dp))
        Button(onClick = onConfirm) { Text(action) }
    }
}

fun progressText(p: UpdateProgress?): String = when (p?.stage) {
    null -> "Starting…"
    UpdateStage.DOWNLOAD, UpdateStage.VERIFY, UpdateStage.CONFLICT -> "Downloading ${p.done} of ${p.total}…"
    UpdateStage.BACKUP -> "Backing up old jars…"
    UpdateStage.SWAP -> "Installing ${p.done} of ${p.total}…"
}

@Composable
private fun Running(text: String, p: UpdateProgress?) {
    Text(text, style = MaterialTheme.typography.titleSmall)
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

/** "Restored 3 jars · removed 3" plus a note when something was left alone. */
fun RollbackReport.summaryLine(): String {
    val r = restored.size
    val first = (if (r == 1) "Restored 1 jar" else "Restored $r jars") + " · removed ${removed.size}"
    return if (complete) first else "$first · ${problems.size} left alone"
}

@Composable
private fun GameRunning(run: UpdateRun.GameRunning, onClose: () -> Unit, onCancel: () -> Unit) {
    if (run.closing) {
        Running("Closing Minecraft…", null)
        return
    }
    val what = if (run.action == PendingConfirm.UPDATE) "update" else "roll back"
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Minecraft is running for this instance", style = MaterialTheme.typography.titleSmall, color = AppTheme.colors.warn)
            Text(
                run.note ?: "Close it to $what. This carries on by itself once the game has closed.",
                style = MaterialTheme.typography.bodySmall,
                color = AppTheme.colors.textSecondary,
            )
        }
        TextButton(onClick = onCancel) { Text("Cancel") }
        Spacer(Modifier.width(8.dp))
        Button(onClick = onClose) { Text("Close Minecraft") }
    }
}

@Composable
private fun UpdateSummary(
    report: UpdateReport,
    canRollBack: Boolean,
    canRelaunch: Boolean,
    onDismiss: () -> Unit,
    onRollBack: () -> Unit,
    onRelaunch: () -> Unit,
) {
    Row(verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                report.summaryLine(),
                style = MaterialTheme.typography.titleSmall,
                color = if (report.failed.isEmpty()) AppTheme.colors.good else AppTheme.colors.warn,
            )
            val lines = report.updated.map { r ->
                "${r.update.name}  ${r.update.check.currentVersion} → ${r.update.target.versionNumber}" to AppTheme.colors.textSecondary
            } + report.failed.map { r ->
                "${r.update.name}: ${(r.outcome as ModUpdateOutcome.Failed).reason}" to AppTheme.colors.bad
            } + report.problems.map { it to AppTheme.colors.warn }
            Lines(lines)
            if (report.updated.isNotEmpty() && !canRelaunch) {
                Text("You can start Minecraft again.", style = MaterialTheme.typography.bodySmall, color = AppTheme.colors.textSecondary)
            }
        }
        if (canRollBack && report.updated.isNotEmpty()) TextButton(onClick = onRollBack) { Text("Roll back") }
        if (canRelaunch) TextButton(onClick = onRelaunch) { Text("Launch again") }
        TextButton(onClick = onDismiss) { Text("OK") }
    }
}

@Composable
private fun RollbackSummary(report: RollbackReport, canRelaunch: Boolean, onDismiss: () -> Unit, onRelaunch: () -> Unit) {
    Row(verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                report.summaryLine(),
                style = MaterialTheme.typography.titleSmall,
                color = if (report.complete) AppTheme.colors.good else AppTheme.colors.warn,
            )
            Lines(report.problems.map { it to AppTheme.colors.warn })
        }
        if (canRelaunch) TextButton(onClick = onRelaunch) { Text("Launch again") }
        TextButton(onClick = onDismiss) { Text("OK") }
    }
}

/** Up to [MaxLines] small lines, then "and N more". */
@Composable
private fun Lines(lines: List<Pair<String, Color>>) {
    lines.take(MaxLines).forEach { (text, color) ->
        Text(text, style = MaterialTheme.typography.bodySmall, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (lines.size > MaxLines) {
        Text("and ${lines.size - MaxLines} more", style = MaterialTheme.typography.bodySmall, color = AppTheme.colors.textSecondary)
    }
}

private const val MaxLines = 8

@Composable
private fun Message(text: String, color: Color, onDismiss: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.titleSmall, color = color, modifier = Modifier.weight(1f))
        TextButton(onClick = onDismiss) { Text("OK") }
    }
}
