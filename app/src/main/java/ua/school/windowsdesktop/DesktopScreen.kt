package ua.school.windowsdesktop

import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import ua.school.windowsdesktop.data.LearningFileRepository
import ua.school.windowsdesktop.domain.*

private data class DesktopPosition(val x: Float, val y: Float)
private data class DesktopSortItem(val id: String, val name: String, val type: String, val size: Long, val modified: Long, val system: Boolean)
internal enum class NewItemKind { FOLDER, TEXT, PAINT, WORD }
internal enum class DesktopSort { NAME, SIZE, TYPE, MODIFIED }

@Composable internal fun EmptySpaceContextMenu(
    onDismiss: () -> Unit,
    onSort: ((DesktopSort) -> Unit)? = null,
    onCreate: (NewItemKind) -> Unit,
) {
    var submenu by remember { mutableStateOf<String?>(null) }
    val wideMenu = LocalConfiguration.current.screenWidthDp >= 500
    DropdownMenu(expanded = true, onDismissRequest = onDismiss) {
        Row(verticalAlignment = Alignment.Top) {
            if (wideMenu || submenu == null) {
                Column(Modifier.width(220.dp)) {
                    DropdownMenuItem(text = { Text("Вигляд") }, onClick = {})
                    if (onSort != null) DropdownMenuItem(text = { Text("Сортувати за  ▸") }, onClick = { submenu = if (submenu == "sort") null else "sort" })
                    DropdownMenuItem(text = { Text("Оновити") }, onClick = {})
                    DropdownMenuItem(text = { Text("Створити  ▸") }, onClick = { submenu = if (submenu == "create") null else "create" })
                    DropdownMenuItem(text = { Text("Параметри") }, onClick = {})
                }
            }
            if (submenu != null) {
                if (wideMenu) VerticalDivider(Modifier.height(if (onSort != null) 336.dp else 288.dp))
                Column(Modifier.width(220.dp).padding(top = if (!wideMenu) 0.dp else if (submenu == "sort") 48.dp else if (onSort != null) 144.dp else 96.dp)) {
                    if (!wideMenu) DropdownMenuItem(text = { Text(if (submenu == "sort") "‹  Сортувати за" else "‹  Створити") }, onClick = { submenu = null })
                    if (submenu == "sort") {
                        listOf(DesktopSort.NAME to "Ім’я", DesktopSort.SIZE to "Розмір", DesktopSort.TYPE to "Тип елемента", DesktopSort.MODIFIED to "Дата змінення").forEach { (sort, label) ->
                            DropdownMenuItem(text = { Text(label) }, onClick = { submenu = null; onSort?.invoke(sort) })
                        }
                    } else {
                        listOf(NewItemKind.FOLDER to "Папку", NewItemKind.TEXT to "Текстовий документ", NewItemKind.PAINT to "Точковий рисунок", NewItemKind.WORD to "Документ Word").forEach { (kind, label) ->
                            DropdownMenuItem(text = { Text(label) }, onClick = { submenu = null; onCreate(kind) })
                        }
                    }
                }
            }
        }
    }
}
private data class DesktopProperties(val name: String, val type: String)
private data class SystemShortcut(
    val id: String,
    val icon: Int,
    val defaultName: String,
    val open: () -> Unit,
    val isProtected: Boolean = false,
    val isTrash: Boolean = false,
)

@Composable
internal fun DesktopScreen(
    repository: LearningFileRepository,
    nodes: List<FileNode>,
    onFiles: () -> Unit,
    onComputer: () -> Unit,
    onComputerProperties: () -> Unit,
    onNotepad: () -> Unit,
    onTrash: () -> Unit,
    onPaint: () -> Unit,
    onBrowser: () -> Unit,
    onFolder: (String) -> Unit,
    onText: (String) -> Unit,
    onWord: (String) -> Unit,
    onPaintFile: (String) -> Unit,
    onShowLoading: () -> Unit,
    onError: (String) -> Unit,
    showFileExtensions: Boolean,
    trashNotEmpty: Boolean,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var positions by remember { mutableStateOf(loadDesktopPositions(context)) }
    var systemPositions by remember { mutableStateOf(loadSystemDesktopPositions(context)) }
    var backgroundMenu by remember { mutableStateOf<Offset?>(null) }
    var createKind by remember { mutableStateOf<NewItemKind?>(null) }
    var createPosition by remember { mutableStateOf(Offset.Zero) }
    var newName by remember { mutableStateOf("") }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var selectedSystemShortcutId by remember { mutableStateOf<String?>(null) }
    var renameTarget by remember { mutableStateOf<FileNode?>(null) }
    var deleteTarget by remember { mutableStateOf<FileNode?>(null) }
    var renameSystemShortcut by remember { mutableStateOf<SystemShortcut?>(null) }
    var propertiesTarget by remember { mutableStateOf<DesktopProperties?>(null) }
    var clearTrashRequested by remember { mutableStateOf(false) }
    var systemShortcutNames by remember { mutableStateOf(loadSystemShortcutNames(context)) }
    var hiddenSystemShortcuts by remember { mutableStateOf(loadHiddenSystemShortcuts(context)) }
    val desktopNodes = nodes.filter { it.parentId == FileOperations.ROOT_ID && it.trashedAt == null && it.id in positions }

    fun open(node: FileNode) = when (node.kind) {
        FileKind.FOLDER -> onFolder(node.id)
        FileKind.TEXT -> if (node.name.endsWith(".docx", true)) onWord(node.id) else onText(node.id)
        FileKind.PAINT -> onPaintFile(node.id)
    }
    fun submitCreate(kind: NewItemKind) {
        if (newName.isBlank()) return
        scope.launch { try {
            val node = when (kind) {
                NewItemKind.FOLDER -> repository.createFolder(newName, FileOperations.ROOT_ID)
                NewItemKind.TEXT -> repository.createText(newName, FileOperations.ROOT_ID)
                NewItemKind.PAINT -> repository.createPaint(newName, FileOperations.ROOT_ID, blankPaintPng())
                NewItemKind.WORD -> repository.createTextBytes("${newName.removeSuffix(".docx")}.docx", FileOperations.ROOT_ID, DocxFormat.write(""))
            }
            val updated = positions + (node.id to DesktopPosition(createPosition.x, createPosition.y))
            positions = updated; saveDesktopPositions(context, updated); selectedId = node.id; createKind = null
        } catch (failure: Exception) { onError(failure.message ?: "Не вдалося створити об’єкт") } }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF0078D7)).onLongPressContext { point ->
        onShowLoading()
        selectedId = null; selectedSystemShortcutId = null; backgroundMenu = point
    }.onSecondaryClick { point ->
        onShowLoading()
        selectedId = null; selectedSystemShortcutId = null; backgroundMenu = point
    }) {
        val density = LocalDensity.current
        val systemShortcutType = stringResource(R.string.system_shortcut)
        val rows = ((maxHeight.value - 12f) / 100f).toInt().coerceAtLeast(1)
        val maxIconX = with(density) { (maxWidth - 96.dp).toPx() }.coerceAtLeast(0f)
        val maxIconY = with(density) { (maxHeight - 108.dp).toPx() }.coerceAtLeast(0f)
        LaunchedEffect(nodes, positions, maxIconX, maxIconY) {
            val coloringFolder = nodes.firstOrNull {
                it.parentId == FileOperations.ROOT_ID && it.trashedAt == null &&
                    it.kind == FileKind.FOLDER && it.name == "Розмальовки"
            }
            if (coloringFolder != null && coloringFolder.id !in positions) {
                val position = DesktopPosition(
                    with(density) { 116.dp.toPx() }.coerceAtMost(maxIconX),
                    with(density) { 12.dp.toPx() }.coerceAtMost(maxIconY),
                )
                val updated = positions + (coloringFolder.id to position)
                positions = updated
                saveDesktopPositions(context, updated)
            }
        }
        fun move(position: DesktopPosition, delta: Offset) = DesktopPosition(
            (position.x + delta.x).coerceIn(0f, maxIconX),
            (position.y + delta.y).coerceIn(0f, maxIconY),
        )
        val systemIcons = listOf(
            SystemShortcut("this_pc", R.drawable.this_computer, stringResource(R.string.this_pc), onComputer, isProtected = true),
            SystemShortcut("my_files", R.drawable.my_files, stringResource(R.string.my_files), onFiles),
            SystemShortcut("notepad", R.drawable.notepad, stringResource(R.string.notepad), onNotepad),
            SystemShortcut("paint", R.drawable.paint, "Paint", onPaint),
            SystemShortcut("recycle_bin", if (trashNotEmpty) R.drawable.full_bin else R.drawable.empty_bin, stringResource(R.string.recycle_bin), onTrash, isProtected = true, isTrash = true),
        )
        val visibleSystemIcons = systemIcons.filterNot { it.id in hiddenSystemShortcuts }
        val sortItems = visibleSystemIcons.map { shortcut ->
            DesktopSortItem(shortcut.id, systemShortcutNames[shortcut.id] ?: shortcut.defaultName, systemShortcutType, 0L, 0L, true)
        } + desktopNodes.map { node ->
            DesktopSortItem(node.id, node.name, desktopSortType(node), node.sizeBytes, node.modifiedAt, false)
        }
        fun sortDesktop(sort: DesktopSort) {
            val byName = compareBy<DesktopSortItem> { it.name.lowercase() }
            val ordered = when (sort) {
                DesktopSort.NAME -> sortItems.sortedWith(byName)
                DesktopSort.SIZE -> sortItems.sortedWith(compareBy<DesktopSortItem> { it.size }.then(byName))
                DesktopSort.TYPE -> sortItems.sortedWith(compareBy<DesktopSortItem> { it.type.lowercase() }.then(byName))
                DesktopSort.MODIFIED -> sortItems.sortedWith(compareByDescending<DesktopSortItem> { it.modified }.then(byName))
            }
            val newSystemPositions = systemPositions.toMutableMap()
            val newPositions = positions.toMutableMap()
            ordered.forEachIndexed { index, item ->
                val position = DesktopPosition(
                    with(density) { (12 + (index / rows) * 104).dp.toPx() }.coerceAtMost(maxIconX),
                    with(density) { (12 + (index % rows) * 100).dp.toPx() }.coerceAtMost(maxIconY),
                )
                if (item.system) newSystemPositions[item.id] = position else newPositions[item.id] = position
            }
            systemPositions = newSystemPositions; saveSystemDesktopPositions(context, newSystemPositions)
            positions = newPositions; saveDesktopPositions(context, newPositions)
            backgroundMenu = null
        }
        visibleSystemIcons.forEachIndexed { index, shortcut ->
            val label = systemShortcutNames[shortcut.id] ?: shortcut.defaultName
            val defaultPosition = DesktopPosition(
                with(density) { (12 + (index / rows) * 104).dp.toPx() },
                with(density) { (12 + (index % rows) * 100).dp.toPx() },
            )
            SystemDesktopIcon(shortcut.icon, label, systemPositions[shortcut.id] ?: defaultPosition,
                onOpen = shortcut.open,
                onShowLoading = onShowLoading,
                selected = shortcut.id == selectedSystemShortcutId,
                onSelect = { selectedId = null; selectedSystemShortcutId = shortcut.id },
                onDrag = { delta ->
                    val current = systemPositions[shortcut.id] ?: defaultPosition
                    systemPositions = systemPositions + (shortcut.id to move(current, delta))
                },
                onDragEnd = { saveSystemDesktopPositions(context, systemPositions) },
                onRename = if (shortcut.isProtected) null else {
                    { renameSystemShortcut = shortcut; newName = label }
                },
                onDelete = if (shortcut.isProtected) null else {
                    {
                        val updated = hiddenSystemShortcuts + shortcut.id
                        hiddenSystemShortcuts = updated
                        saveHiddenSystemShortcuts(context, updated)
                    }
                },
                onProperties = if (shortcut.id == "this_pc") onComputerProperties else {
                    { propertiesTarget = DesktopProperties(label, systemShortcutType) }
                },
                onEmptyTrash = if (shortcut.isTrash) { { clearTrashRequested = true } } else null,
            )
        }

        desktopNodes.forEach { node ->
            val position = positions.getValue(node.id)
            UserDesktopIcon(node, position, node.id == selectedId, showFileExtensions,
                onSelect = { selectedSystemShortcutId = null; selectedId = node.id }, onOpen = { open(node) },
                onDrag = { delta ->
                    positions = positions + (node.id to move(positions.getValue(node.id), delta))
                },
                onDragEnd = { saveDesktopPositions(context, positions) },
                onRename = { renameTarget = node; newName = displayName(node, showFileExtensions) },
                onDelete = { deleteTarget = node },
                onProperties = { propertiesTarget = DesktopProperties(displayName(node, showFileExtensions), fileTypeName(node)) },
                onShowLoading = onShowLoading)
        }

        backgroundMenu?.let { point -> Box(Modifier.offset { IntOffset(point.x.roundToInt(), point.y.roundToInt()) }.size(1.dp)) {
            EmptySpaceContextMenu(onDismiss = { backgroundMenu = null }, onSort = ::sortDesktop) { kind ->
                createPosition = point; createKind = kind; newName = ""; backgroundMenu = null
            }
        } }
    }

    createKind?.let { kind -> AlertDialog(
        modifier = Modifier.dialogKeys(newName.isNotBlank(), { submitCreate(kind) }, { createKind = null }),
        onDismissRequest = { createKind = null },
        title = { Text(when (kind) { NewItemKind.FOLDER -> stringResource(R.string.new_folder); NewItemKind.TEXT -> stringResource(R.string.new_text_document); NewItemKind.PAINT -> stringResource(R.string.new_bitmap_image); NewItemKind.WORD -> "Документ Word" }) },
        text = { OutlinedTextField(newName, { newName = it }, singleLine = true, label = { Text(stringResource(R.string.name)) }) },
        confirmButton = { TextButton({ submitCreate(kind) }, enabled = newName.isNotBlank()) { Text(stringResource(R.string.create)) } },
        dismissButton = { TextButton({ createKind = null }) { Text(stringResource(R.string.cancel)) } },
    ) }
    renameTarget?.let { target -> AlertDialog(
        modifier = Modifier.dialogKeys(newName.isNotBlank(), { scope.launch { try { repository.rename(target.id, newName); renameTarget = null } catch (failure: Exception) { onError(failure.message ?: "Помилка") } } }, { renameTarget = null }),
        onDismissRequest = { renameTarget = null }, title = { Text(stringResource(R.string.rename)) },
        text = { OutlinedTextField(newName, { newName = it }, singleLine = true) },
        confirmButton = { TextButton({ scope.launch { try { repository.rename(target.id, newName); renameTarget = null } catch (failure: Exception) { onError(failure.message ?: "Помилка") } } }, enabled = newName.isNotBlank()) { Text(stringResource(R.string.rename)) } },
        dismissButton = { TextButton({ renameTarget = null }) { Text(stringResource(R.string.cancel)) } },
    ) }
    renameSystemShortcut?.let { shortcut -> AlertDialog(
        modifier = Modifier.dialogKeys(newName.isNotBlank(), {
            val updated = systemShortcutNames + (shortcut.id to newName.trim())
            systemShortcutNames = updated; saveSystemShortcutNames(context, updated); renameSystemShortcut = null
        }, { renameSystemShortcut = null }),
        onDismissRequest = { renameSystemShortcut = null }, title = { Text(stringResource(R.string.rename)) },
        text = { OutlinedTextField(newName, { newName = it }, singleLine = true) },
        confirmButton = { TextButton({
            val updated = systemShortcutNames + (shortcut.id to newName.trim())
            systemShortcutNames = updated; saveSystemShortcutNames(context, updated); renameSystemShortcut = null
        }, enabled = newName.isNotBlank()) { Text(stringResource(R.string.rename)) } },
        dismissButton = { TextButton({ renameSystemShortcut = null }) { Text(stringResource(R.string.cancel)) } },
    ) }
    deleteTarget?.let { target -> AlertDialog(
        onDismissRequest = { deleteTarget = null }, title = { Text(stringResource(R.string.delete)) },
        text = { Text(stringResource(R.string.delete_question, displayName(target, showFileExtensions))) },
        confirmButton = { TextButton({ scope.launch { try { repository.moveToTrash(target.id); deleteTarget = null; selectedId = null } catch (failure: Exception) { onError(failure.message ?: "Помилка") } } }) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton({ deleteTarget = null }) { Text(stringResource(R.string.cancel)) } },
    ) }
    propertiesTarget?.let { target -> AlertDialog(
        onDismissRequest = { propertiesTarget = null }, title = { Text(stringResource(R.string.properties)) },
        text = { Column { Text("${stringResource(R.string.name)}: ${target.name}"); Text("${stringResource(R.string.type)}: ${target.type}") } },
        confirmButton = { TextButton({ propertiesTarget = null }) { Text(stringResource(R.string.ok)) } },
    ) }
    if (clearTrashRequested) AlertDialog(
        onDismissRequest = { clearTrashRequested = false }, title = { Text(stringResource(R.string.empty_recycle_bin)) },
        text = { Text(stringResource(R.string.empty_recycle_bin_question)) },
        confirmButton = { TextButton({ scope.launch { try { repository.emptyTrash(); clearTrashRequested = false } catch (failure: Exception) { onError(failure.message ?: "Помилка") } } }) { Text(stringResource(R.string.empty_recycle_bin)) } },
        dismissButton = { TextButton({ clearTrashRequested = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun SystemDesktopIcon(
    icon: Int, label: String, position: DesktopPosition, onOpen: () -> Unit, onRename: (() -> Unit)?, onDelete: (() -> Unit)?,
    onProperties: () -> Unit, onEmptyTrash: (() -> Unit)?, selected: Boolean, onSelect: () -> Unit,
    onDrag: (Offset) -> Unit, onDragEnd: () -> Unit, onShowLoading: () -> Unit,
) {
    var menuPosition by remember { mutableStateOf<Offset?>(null) }
    Box(Modifier.offset { IntOffset(position.x.roundToInt(), position.y.roundToInt()) }.width(92.dp)
        .pointerInput(label) {
            detectDragGestures(
                onDragStart = { onSelect(); menuPosition = null },
                onDragEnd = onDragEnd,
                onDragCancel = onDragEnd,
                onDrag = { change, amount -> change.consume(); onDrag(amount) },
            )
        }
        .onSecondaryClick(PointerEventPass.Initial) { point -> onShowLoading(); onSelect(); menuPosition = point }) {
        Column(Modifier.fillMaxWidth().background(if (selected) Color(0x6633A7FF) else Color.Transparent)
            .combinedClickable(onClick = onSelect, onDoubleClick = onOpen, onLongClick = { onShowLoading(); onSelect(); menuPosition = Offset(8f, 8f) })
            .padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(icon), label, Modifier.size(58.dp))
            Text(label, color = Color.White, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        menuPosition?.let { point -> Box(Modifier.offset { IntOffset(point.x.roundToInt(), point.y.roundToInt()) }.size(1.dp)) {
            DropdownMenu(true, { menuPosition = null }) {
                DropdownMenuItem({ Text(stringResource(R.string.open)) }, { menuPosition = null; onOpen() })
                onRename?.let { rename -> DropdownMenuItem({ Text(stringResource(R.string.rename)) }, { menuPosition = null; rename() }) }
                onDelete?.let { delete -> DropdownMenuItem({ Text(stringResource(R.string.delete)) }, { menuPosition = null; delete() }) }
                onEmptyTrash?.let { emptyTrash -> DropdownMenuItem({ Text(stringResource(R.string.empty_recycle_bin)) }, { menuPosition = null; emptyTrash() }) }
                DropdownMenuItem({ Text(stringResource(R.string.properties)) }, { menuPosition = null; onProperties() })
            }
        } }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun UserDesktopIcon(
    node: FileNode, position: DesktopPosition, selected: Boolean, showExtensions: Boolean,
    onSelect: () -> Unit, onOpen: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit,
    onProperties: () -> Unit, onDrag: (Offset) -> Unit, onDragEnd: () -> Unit, onShowLoading: () -> Unit,
) {
    var menuPosition by remember { mutableStateOf<Offset?>(null) }
    Box(Modifier.offset { IntOffset(position.x.roundToInt(), position.y.roundToInt()) }.width(96.dp)
        .background(if (selected) Color(0x6633A7FF) else Color.Transparent)
        .pointerInput(node.id) {
            detectDragGestures(
                onDragStart = { onSelect(); menuPosition = null },
                onDragEnd = onDragEnd,
                onDragCancel = onDragEnd,
                onDrag = { change, amount -> change.consume(); onDrag(amount) },
            )
        }
        .onSecondaryClick(PointerEventPass.Initial) { point -> onShowLoading(); onSelect(); menuPosition = point }) {
        Column(Modifier.fillMaxWidth().combinedClickable(onClick = onSelect, onDoubleClick = onOpen,
            onLongClick = { onShowLoading(); onSelect(); menuPosition = Offset(8f, 8f) }).padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(fileIcon(node)), null, Modifier.size(58.dp))
            Text(displayName(node, showExtensions), color = Color.White, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        menuPosition?.let { point -> Box(Modifier.offset { IntOffset(point.x.roundToInt(), point.y.roundToInt()) }.size(1.dp)) {
            DropdownMenu(true, { menuPosition = null }) {
                DropdownMenuItem({ Text(stringResource(R.string.open)) }, { menuPosition = null; onOpen() })
                DropdownMenuItem({ Text(stringResource(R.string.rename)) }, { menuPosition = null; onRename() })
                DropdownMenuItem({ Text(stringResource(R.string.delete)) }, { menuPosition = null; onDelete() })
                DropdownMenuItem({ Text(stringResource(R.string.properties)) }, { menuPosition = null; onProperties() })
            }
        } }
    }
}

private fun fileTypeName(node: FileNode): String = when (node.kind) {
    FileKind.FOLDER -> "Папка"
    FileKind.TEXT -> "Документ"
    FileKind.PAINT -> "Зображення"
}

private fun desktopSortType(node: FileNode): String = when {
    node.kind == FileKind.FOLDER -> "Папка"
    node.name.endsWith(".docx", true) -> "Документ Word"
    node.name.endsWith(".mp3", true) -> "Музичний файл"
    node.kind == FileKind.TEXT -> "Текстовий документ"
    else -> "Точковий рисунок"
}

private fun loadSystemShortcutNames(context: Context): Map<String, String> =
    context.getSharedPreferences("desktop_system_shortcuts", Context.MODE_PRIVATE).all
        .mapNotNull { (id, value) -> (value as? String)?.let { id to it } }.toMap()

private fun saveSystemShortcutNames(context: Context, names: Map<String, String>) {
    context.getSharedPreferences("desktop_system_shortcuts", Context.MODE_PRIVATE).edit().clear().apply {
        names.forEach { (id, name) -> putString(id, name) }
    }.apply()
}

private fun loadHiddenSystemShortcuts(context: Context): Set<String> =
    context.getSharedPreferences("desktop_system_shortcuts", Context.MODE_PRIVATE).getStringSet("hidden", emptySet()).orEmpty()

private fun saveHiddenSystemShortcuts(context: Context, ids: Set<String>) {
    context.getSharedPreferences("desktop_system_shortcuts", Context.MODE_PRIVATE).edit().putStringSet("hidden", ids).apply()
}

private fun loadDesktopPositions(context: Context): Map<String, DesktopPosition> = loadPositions(context, "desktop_positions")
private fun loadSystemDesktopPositions(context: Context): Map<String, DesktopPosition> = loadPositions(context, "desktop_system_positions")

private fun loadPositions(context: Context, preferenceName: String): Map<String, DesktopPosition> {
    val preferences = context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE)
    return preferences.getStringSet("ids", emptySet()).orEmpty().associateWith { id ->
        DesktopPosition(preferences.getFloat("${id}_x", 120f), preferences.getFloat("${id}_y", 20f))
    }
}

private fun saveDesktopPositions(context: Context, positions: Map<String, DesktopPosition>) = savePositions(context, "desktop_positions", positions)
private fun saveSystemDesktopPositions(context: Context, positions: Map<String, DesktopPosition>) = savePositions(context, "desktop_system_positions", positions)

private fun savePositions(context: Context, preferenceName: String, positions: Map<String, DesktopPosition>) {
    val editor = context.getSharedPreferences(preferenceName, Context.MODE_PRIVATE).edit().putStringSet("ids", positions.keys)
    positions.forEach { (id, position) -> editor.putFloat("${id}_x", position.x).putFloat("${id}_y", position.y) }
    editor.apply()
}
