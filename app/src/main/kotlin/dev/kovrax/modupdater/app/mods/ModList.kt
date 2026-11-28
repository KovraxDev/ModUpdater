package dev.kovrax.modupdater.app.mods

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.ImeAction
import dev.kovrax.modupdater.core.identify.SourceLink
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kovrax.modupdater.app.AppTheme
import dev.kovrax.modupdater.app.Design
import dev.kovrax.modupdater.core.check.CheckStatus
import dev.kovrax.modupdater.core.conflict.Conflict
import dev.kovrax.modupdater.core.conflict.Severity
import dev.kovrax.modupdater.core.mod.ModReader
import dev.kovrax.modupdater.core.source.Channel
import dev.kovrax.modupdater.core.source.SourceKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/** Keep / Link a source / Unlink / Undo on rows with no fitting version ([rowActions]). */
data class RowActions(
    val onKeep: (ModRow) -> Unit = {},
    val onUndoKeep: (ModRow) -> Unit = {},
    /** Returns a message when the link can't be used, null when it was saved. */
    val onLink: (ModRow, String) -> String? = { _, _ -> null },
    val onUnlink: (ModRow) -> Unit = {},
    /** Previews: mod id whose link box starts open, with this text and error. */
    val startEditing: Triple<String, String, String?>? = null,
)

/** The list body for one instance: loading, problem messages, or the rows. */
@Composable
fun ModList(
    state: ModListState,
    modifier: Modifier = Modifier,
    defaultChannel: Channel = Channel.STABLE,
    onModChannel: (modId: String, Channel?) -> Unit = { _, _ -> },
    actions: RowActions = RowActions(),
) {
    // Only one link box open at a time.
    var editing by remember { mutableStateOf(actions.startEditing?.first) }
    Box(modifier.fillMaxSize()) {
        when (state) {
            ModListState.Idle -> Unit
            ModListState.Loading -> Centered {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                    Text("Checking mods…", style = MaterialTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
                }
            }
            is ModListState.NotSupported -> Centered {
                Note("Only Fabric and Quilt instances can be updated.", AppTheme.colors.warn)
            }
            is ModListState.Skipped -> Centered { Note("Can't check this instance: ${state.reason}", AppTheme.colors.warn) }
            is ModListState.Failed -> Centered { Note("Check failed: ${state.message}", AppTheme.colors.bad) }
            is ModListState.Loaded ->
                if (state.rows.isEmpty()) {
                    Centered { Note("No Fabric mods in this instance.", AppTheme.colors.textSecondary) }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (state.conflicts.isNotEmpty()) {
                            item(key = "conflicts") { ConflictsCard(state.conflicts) }
                        }
                        items(state.rows, key = { it.jar.toString() }) { row ->
                            val start = actions.startEditing?.takeIf { it.first == row.modId }
                            ModRowItem(
                                row, defaultChannel, { onModChannel(row.modId, it) },
                                actions = actions,
                                editing = editing == row.modId,
                                enabled = !state.refreshing,
                                onEdit = { editing = if (it) row.modId else null },
                                startText = start?.second ?: "",
                                startError = start?.third,
                            )
                        }
                        if (state.unreadable > 0) {
                            item(key = "unreadable") {
                                val n = state.unreadable
                                Text(
                                    if (n == 1) "1 jar couldn't be read" else "$n jars couldn't be read",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = AppTheme.colors.warn,
                                    modifier = Modifier.padding(top = 8.dp, start = 4.dp),
                                )
                            }
                        }
                    }
                    if (state.refreshing) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp).align(Alignment.TopCenter))
                    }
                }
        }
    }
}

/** "3 updates · 40 up to date · 2 unknown", only the statuses present, most urgent first. */
fun ModListState.Loaded.countsLine(): String =
    (counts.entries.sortedBy { it.key.sortOrder() }.map { (status, n) ->
        when (status) {
            CheckStatus.UPDATE_AVAILABLE -> if (n == 1) "1 update" else "$n updates"
            CheckStatus.UP_TO_DATE -> "$n up to date"
            CheckStatus.NO_COMPATIBLE_VERSION -> "$n no compatible version"
            CheckStatus.UNKNOWN -> "$n unknown"
            CheckStatus.FAILED -> "$n failed"
            CheckStatus.INCOMPATIBLE -> "$n incompatible"
        }
    } + listOfNotNull(kept.takeIf { it > 0 }?.let { "$it kept" })).joinToString(" · ")

@Composable
private fun ModRowItem(
    row: ModRow,
    defaultChannel: Channel,
    onChannel: (Channel?) -> Unit,
    actions: RowActions = RowActions(),
    editing: Boolean = false,
    enabled: Boolean = true,
    onEdit: (Boolean) -> Unit = {},
    startText: String = "",
    startError: String? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val color by animateColorAsState(
        if (hovered) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface,
        animationSpec = Design.motion(),
    )
    Surface(shape = Design.CardShape, color = color, modifier = Modifier.fillMaxWidth().hoverable(interaction)) {
      Column {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            ModIcon(row)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(row.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row {
                    Text(
                        versionsText(row),
                        style = MaterialTheme.typography.bodySmall,
                        color = AppTheme.colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = if (row.shownNote == null) Modifier.weight(1f, fill = false) else Modifier,
                    )
                    row.shownNote?.let { note ->
                        // The note shrinks first: the versions are the row's main fact.
                        Text(
                            "  ·  ${note.text}",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (note.warn) AppTheme.colors.warn else AppTheme.colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            for (action in rowActions(row)) {
                if (action == RowAction.LINK && editing) continue
                SmallAction(
                    when (action) {
                        RowAction.KEEP -> "Keep"
                        RowAction.UNDO_KEEP -> "Undo keep"
                        RowAction.LINK -> "Link a source"
                        RowAction.UNLINK -> "Unlink"
                    },
                    enabled = enabled,
                ) {
                    when (action) {
                        RowAction.KEEP -> actions.onKeep(row)
                        RowAction.UNDO_KEEP -> actions.onUndoKeep(row)
                        RowAction.LINK -> onEdit(true)
                        RowAction.UNLINK -> actions.onUnlink(row)
                    }
                }
            }
            ChannelChip(row, defaultChannel, hovered, onChannel)
            Spacer(Modifier.width(8.dp))
            SourceBadge(row.source)
            Spacer(Modifier.width(16.dp))
            StatusLabel(row, Modifier.width(150.dp))
        }
        if (editing) {
            LinkEditor(startText, startError, enabled, onSave = { actions.onLink(row, it) }, onClose = { onEdit(false) })
        }
      }
    }
}

@Composable
private fun SmallAction(label: String, enabled: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        modifier = Modifier.height(30.dp),
    ) { Text(label, style = MaterialTheme.typography.labelMedium) }
}

/** Inline "paste a link" box under a row. [onSave] returns an error message, or null when saved. */
@Composable
private fun LinkEditor(
    startText: String,
    startError: String?,
    enabled: Boolean,
    onSave: (String) -> String?,
    onClose: () -> Unit,
) {
    var text by remember { mutableStateOf(startText) }
    var error by remember { mutableStateOf(startError) }
    fun save() {
        error = onSave(text)
        if (error == null) onClose()
    }
    Column(Modifier.padding(start = 68.dp, end = 14.dp, bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it; error = null },
                placeholder = { Text(SourceLink.HINT, style = MaterialTheme.typography.bodySmall) },
                singleLine = true,
                isError = error != null,
                textStyle = MaterialTheme.typography.bodySmall,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = Modifier.weight(1f),
            )
            Button(onClick = ::save, enabled = enabled && text.isNotBlank()) { Text("Save") }
            TextButton(onClick = onClose) { Text("Cancel") }
        }
        Text(
            error ?: "Saved for this mod in every instance, then the mods are checked again.",
            style = MaterialTheme.typography.bodySmall,
            color = if (error != null) AppTheme.colors.bad else AppTheme.colors.textSecondary,
            modifier = Modifier.padding(top = 4.dp, start = 4.dp),
        )
    }
}

/** "1.2.0 → 1.3.0" when there's an update (or a fix for an incompatible jar), otherwise just the installed version. */
fun versionsText(row: ModRow): String {
    val offered = row.status == CheckStatus.UPDATE_AVAILABLE || row.status == CheckStatus.INCOMPATIBLE
    return if (offered && row.latest != null) "${row.installed} → ${row.latest}" else row.installed
}

@Composable
private fun SourceBadge(source: SourceKind?) {
    val label = when (source) {
        SourceKind.GITHUB -> "GitHub"
        SourceKind.MODRINTH -> "Modrinth"
        SourceKind.CURSEFORGE -> "CurseForge"
        null -> "No source"
    }
    Text(
        label,
        style = MaterialTheme.typography.labelSmall,
        color = AppTheme.colors.textSecondary,
        modifier = Modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
fun statusColor(status: CheckStatus): Color = when (status) {
    CheckStatus.UPDATE_AVAILABLE -> MaterialTheme.colorScheme.primary
    CheckStatus.UP_TO_DATE -> AppTheme.colors.good
    CheckStatus.NO_COMPATIBLE_VERSION -> AppTheme.colors.warn
    CheckStatus.UNKNOWN -> AppTheme.colors.textSecondary
    CheckStatus.FAILED -> AppTheme.colors.bad
    CheckStatus.INCOMPATIBLE -> AppTheme.colors.bad
}

/** [needsMinecraft] only matters for [CheckStatus.INCOMPATIBLE]: "Needs MC 26.3". */
fun statusLabel(status: CheckStatus, needsMinecraft: String? = null): String = when (status) {
    CheckStatus.UPDATE_AVAILABLE -> "Update available"
    CheckStatus.UP_TO_DATE -> "Up to date"
    CheckStatus.NO_COMPATIBLE_VERSION -> "No compatible version"
    CheckStatus.UNKNOWN -> "Unknown source"
    CheckStatus.FAILED -> "Check failed"
    CheckStatus.INCOMPATIBLE -> needsMinecraft?.let { "Needs MC $it" } ?: "Wrong MC version"
}

@Composable
private fun StatusLabel(row: ModRow, modifier: Modifier = Modifier) {
    val color = if (row.kept) AppTheme.colors.textSecondary else statusColor(row.status)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Spacer(Modifier.width(8.dp))
        Text(
            if (row.kept) "Kept" else statusLabel(row.status, row.needsMinecraft),
            style = MaterialTheme.typography.labelMedium,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private val IconSize = 40.dp

@Composable
private fun ModIcon(row: ModRow) {
    val bitmap by produceState(IconCache.peek(row.jar, row.iconPath), row.jar, row.iconPath) {
        if (value == null && row.iconPath != null) value = withContext(Dispatchers.IO) { IconCache.load(row.jar, row.iconPath) }
    }
    val shape = RoundedCornerShape(8.dp)
    val icon = bitmap
    if (icon != null) {
        Image(icon, contentDescription = null, modifier = Modifier.size(IconSize).clip(shape))
    } else {
        Box(
            Modifier.size(IconSize).background(MaterialTheme.colorScheme.surfaceContainerHigh, shape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                row.name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?",
                style = MaterialTheme.typography.titleMedium,
                color = AppTheme.colors.textSecondary,
            )
        }
    }
}

/** Decoded mod icons, keyed by jar + icon path. A jar with a bad or missing icon is remembered as none. */
internal object IconCache {
    private val none = ImageBitmap(1, 1)
    private val cache = ConcurrentHashMap<String, ImageBitmap>()

    private fun key(jar: Path, iconPath: String?) = "$jar!$iconPath"

    fun peek(jar: Path, iconPath: String?): ImageBitmap? = cache[key(jar, iconPath)]?.takeIf { it !== none }

    fun load(jar: Path, iconPath: String): ImageBitmap? =
        cache.getOrPut(key(jar, iconPath)) {
            ModReader.readIcon(jar, iconPath)
                ?.let { runCatching { org.jetbrains.skia.Image.makeFromEncoded(it).toComposeImageBitmap() }.getOrNull() }
                ?: none
        }.takeIf { it !== none }
}

/** Problems between mods in the folder now: blocking ones (game won't start) in red, warnings in amber. */
@Composable
internal fun ConflictsCard(conflicts: List<Conflict>) {
    val blocking = conflicts.count { it.severity == Severity.BLOCKING }
    Surface(shape = Design.CardShape, color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                when {
                    blocking == 0 -> "Mods warn about each other"
                    blocking == 1 -> "1 problem will stop the game from starting"
                    else -> "$blocking problems will stop the game from starting"
                },
                style = MaterialTheme.typography.titleSmall,
                color = if (blocking > 0) AppTheme.colors.bad else AppTheme.colors.warn,
            )
            conflicts.forEach { c ->
                Column {
                    Text(
                        c.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (c.severity == Severity.BLOCKING) MaterialTheme.colorScheme.onSurface else AppTheme.colors.warn,
                    )
                    Text(
                        c.files.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = AppTheme.colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun Note(text: String, color: Color) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = color)
}
