package ua.school.windowsdesktop

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Path
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.PointerIcon as ComposePointerIcon
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.LocalView
import android.view.PointerIcon
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import java.io.ByteArrayOutputStream
import kotlin.math.min
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ua.school.windowsdesktop.data.LearningFileRepository
import ua.school.windowsdesktop.domain.FileNode
import ua.school.windowsdesktop.domain.FileOperations

internal enum class PaintTool { PENCIL, BRUSH, ERASER, FILL, LINE, CURVE, RECTANGLE, OVAL, SHAPE, TEXT, MAGNIFIER }
internal enum class PaintShape { TRIANGLE, RIGHT_TRIANGLE, STAR4, STAR5, STAR6, DIAMOND, PENTAGON, ROUNDED_RECT, HEART, ARROW_UP, ARROW_DOWN, ARROW_LEFT, ARROW_RIGHT }
internal data class PaintAction(
    val tool: PaintTool,
    val points: List<Offset>,
    val color: Int,
    val width: Float,
    val text: String = "",
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val editBounds: androidx.compose.ui.geometry.Rect? = null,
    val shape: PaintShape? = null,
)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PaintScreen(
    repository: LearningFileRepository,
    file: FileNode?,
    nodes: Collection<FileNode>,
    onClose: () -> Unit,
    onError: (String) -> Unit,
    showFileExtensions: Boolean,
) {
    val scope = rememberCoroutineScope()
    var currentId by remember(file?.id) { mutableStateOf(file?.id) }
    var currentName by remember(file?.id) { mutableStateOf(file?.name ?: nextDrawingName(nodes)) }
    var baseBitmap by remember(file?.id) { mutableStateOf<Bitmap?>(null) }
    var actions by remember(file?.id) { mutableStateOf(emptyList<PaintAction>()) }
    var redoActions by remember(file?.id) { mutableStateOf(emptyList<PaintAction>()) }
    var tool by remember { mutableStateOf(PaintTool.PENCIL) }
    var selectedColor by remember { mutableIntStateOf(AndroidColor.BLACK) }
    var colorPickerOpen by remember { mutableStateOf(false) }
    var selectedWidth by remember { mutableFloatStateOf(5f) }
    var selectedActionIndex by remember { mutableStateOf<Int?>(null) }
    val localView = LocalView.current
    var hoverPoint by remember { mutableStateOf<Offset?>(null) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var documentSize by remember(file?.id) { mutableStateOf(IntSize.Zero) }
    var zoomFactor by remember(file?.id) { mutableFloatStateOf(1f) }
    var viewCenter by remember(file?.id) { mutableStateOf<Offset?>(null) }
    var loaded by remember(file?.id) { mutableStateOf(file == null) }
    var dirty by remember(file?.id) { mutableStateOf(false) }
    var closeRequested by remember { mutableStateOf(false) }
    var saveAsRequested by remember { mutableStateOf(false) }
    var saveAsName by remember { mutableStateOf("") }
    var textPosition by remember { mutableStateOf<Offset?>(null) }
    var enteredText by remember { mutableStateOf("") }
    var activeCurve by remember { mutableStateOf<PaintAction?>(null) }
    var activeAction by remember { mutableStateOf<PaintAction?>(null) }
    var curveStage by remember { mutableIntStateOf(0) }
    var shape by remember { mutableStateOf(PaintShape.TRIANGLE) }
    var shapeMenu by remember { mutableStateOf(false) }
    var fileMenu by remember { mutableStateOf(false) }
    var editMenu by remember { mutableStateOf(false) }
    var viewMenu by remember { mutableStateOf(false) }
    var shiftPressed by remember { mutableStateOf(false) }
    val paintFocusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) { paintFocusRequester.requestFocus() }

    LaunchedEffect(file?.id) {
        if (file != null) try {
            val bytes = repository.readPaint(file.id)
            val decoded = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
                ?: error("Не вдалося декодувати малюнок ${file.name}")
            baseBitmap = decoded
            documentSize = IntSize(decoded.width, decoded.height)
            loaded = true
        } catch (failure: Exception) {
            onError(failure.message ?: "Не вдалося відкрити малюнок")
            onClose()
        }
    }
    val bitmapToDispose = baseBitmap
    DisposableEffect(bitmapToDispose) { onDispose { bitmapToDispose?.recycle() } }

    fun save(after: () -> Unit = {}) {
        if (documentSize.width <= 0 || documentSize.height <= 0) return
        scope.launch { try {
            val size = documentSize
            val savedBase = baseBitmap
            val savedActions = actions
            val bytes = withContext(Dispatchers.Default) { renderPaintBytes(size, savedBase, savedActions, currentName) }
            val saved = currentId?.let { repository.writePaint(it, bytes) }
                ?: repository.createPaint(currentName, file?.parentId ?: FileOperations.ROOT_ID, bytes)
            currentId = saved.id; currentName = saved.name
            val decoded = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
            baseBitmap = decoded
            selectedActionIndex = null; actions = emptyList(); redoActions = emptyList(); dirty = false; after()
        } catch (failure: Exception) { onError(failure.message ?: "Не вдалося зберегти малюнок") } }
    }
    fun submitSaveAs() {
        if (saveAsName.isBlank() || documentSize == IntSize.Zero) return
        scope.launch { try {
            val size = documentSize
            val savedBase = baseBitmap
            val savedActions = actions
            val bytes = withContext(Dispatchers.Default) { renderPaintBytes(size, savedBase, savedActions, saveAsName) }
            val saved = repository.createPaint(saveAsName, file?.parentId ?: FileOperations.ROOT_ID, bytes)
            currentId = saved.id; currentName = saved.name
            val decoded = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
            baseBitmap = decoded
            selectedActionIndex = null; actions = emptyList(); redoActions = emptyList(); dirty = false; saveAsRequested = false
        } catch (failure: Exception) { onError(failure.message ?: "Не вдалося зберегти малюнок") } }
    }
    fun requestClose() { if (dirty) closeRequested = true else onClose() }
    fun undo() { selectedActionIndex = null; if (actions.isNotEmpty()) { redoActions = redoActions + actions.last(); actions = actions.dropLast(1); dirty = true } }
    fun redo() { selectedActionIndex = null; if (redoActions.isNotEmpty()) { actions = actions + redoActions.last(); redoActions = redoActions.dropLast(1); dirty = true } }
    fun clear() { selectedActionIndex = null; baseBitmap = null; actions = emptyList(); redoActions = emptyList(); dirty = true }
    fun commitCurve() { activeCurve?.let { if (it.points.size == 4) { actions = actions + it; selectedActionIndex = actions.lastIndex; redoActions = emptyList(); dirty = true } }; activeCurve = null; curveStage = 0 }

    BackHandler { requestClose() }
    Column(Modifier.fillMaxSize().background(Color(0xFFF2F2F2)).focusRequester(paintFocusRequester).focusTarget().onPreviewKeyEvent { event ->
        when {
            event.type == KeyEventType.KeyDown && event.isCtrlPressed && event.key == Key.S -> { save(); true }
            event.type == KeyEventType.KeyDown || event.type == KeyEventType.KeyUp -> { shiftPressed = event.isShiftPressed; false }
            else -> false
        }
    }) {
        WindowTitle(displayFileName(currentName, ua.school.windowsdesktop.domain.FileKind.PAINT, showFileExtensions) + if (dirty) " *" else "", ::requestClose)
        Row(Modifier.fillMaxWidth().background(Color(0xFFF5F5F5))) {
            Box { TextButton(onClick = { fileMenu = true }) { Text(stringResource(R.string.file_menu)) }
                DropdownMenu(fileMenu, { fileMenu = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.save)) }, { fileMenu = false; save() }, enabled = loaded && dirty)
                    DropdownMenuItem({ Text(stringResource(R.string.save_as)) }, { fileMenu = false; saveAsName = displayFileName(currentName, ua.school.windowsdesktop.domain.FileKind.PAINT, showFileExtensions); saveAsRequested = true })
                    DropdownMenuItem({ Text(stringResource(R.string.exit)) }, { fileMenu = false; requestClose() })
                }
            }
            Box { TextButton(onClick = { editMenu = true }) { Text(stringResource(R.string.edit_menu)) }
                DropdownMenu(editMenu, { editMenu = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.undo)) }, { editMenu = false; undo() }, enabled = actions.isNotEmpty())
                    DropdownMenuItem({ Text(stringResource(R.string.redo)) }, { editMenu = false; redo() }, enabled = redoActions.isNotEmpty())
                    DropdownMenuItem({ Text(stringResource(R.string.clear_canvas)) }, { editMenu = false; clear() })
                }
            }
            Box { TextButton(onClick = { viewMenu = true }) { Text(stringResource(R.string.view_menu)) }
                DropdownMenu(viewMenu, { viewMenu = false }) {
                    listOf(3f, 7f, 14f).forEach { width -> DropdownMenuItem({ Text("${stringResource(R.string.thickness)}: ${width.toInt()}") }, { selectedWidth = width; viewMenu = false }) }
                }
            }
        }
        Row(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxHeight().width(52.dp).background(Color(0xFFE7E7E7)).verticalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                listOf(Color.Black, Color.White, Color.Red, Color(0xFF1976D2), Color(0xFF2E7D32), Color(0xFFFFC107), Color(0xFF7B1FA2), Color(0xFFFF7A00), Color(0xFFFF69B4), Color(0xFF795548), Color(0xFF81D4FA)).forEach { color ->
                    Box(Modifier.padding(3.dp).size(32.dp).background(color).border(if (selectedColor == color.toArgb()) 3.dp else 1.dp, Color.DarkGray).clickable { selectedColor = color.toArgb() })
                }
                Box(Modifier.padding(3.dp).size(32.dp).background(Color.Gray).border(if (selectedColor == Color.Gray.toArgb()) 3.dp else 1.dp, Color.DarkGray).clickable { selectedColor = Color.Gray.toArgb() })
                Box(
                    Modifier.padding(3.dp).size(32.dp)
                        .background(Color(selectedColor))
                        .border(1.dp, Color.DarkGray)
                        .clickable { colorPickerOpen = true }
                        .semantics { contentDescription = "Вибрати інший колір" },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("+", Modifier.background(Color.White).padding(horizontal = 3.dp), color = Color.Black)
                    Box(Modifier.fillMaxWidth().height(5.dp).align(Alignment.BottomCenter).background(
                        Brush.horizontalGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta)),
                    ))
                }
            }
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().background(Color.White).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    ToolButton(R.drawable.paint_pencil, stringResource(R.string.pencil), tool == PaintTool.PENCIL) { selectedActionIndex = null; tool = PaintTool.PENCIL }
                    ToolButton(R.drawable.paint_brush, stringResource(R.string.brush), tool == PaintTool.BRUSH) { selectedActionIndex = null; tool = PaintTool.BRUSH }
                    ToolButton(R.drawable.paint_eraser, stringResource(R.string.eraser), tool == PaintTool.ERASER) { selectedActionIndex = null; tool = PaintTool.ERASER }
                    ToolButton(R.drawable.paint_fill, stringResource(R.string.fill), tool == PaintTool.FILL) { selectedActionIndex = null; tool = PaintTool.FILL }
                    ToolButton(R.drawable.paint_line, stringResource(R.string.line), tool == PaintTool.LINE) { selectedActionIndex = null; tool = PaintTool.LINE }
                    ToolButton(R.drawable.paint_curve, "Крива", tool == PaintTool.CURVE) { selectedActionIndex = null; commitCurve(); tool = PaintTool.CURVE }
                    ToolButton(R.drawable.paint_rectangle, stringResource(R.string.rectangle), tool == PaintTool.RECTANGLE) { selectedActionIndex = null; tool = PaintTool.RECTANGLE }
                    ToolButton(R.drawable.paint_oval, stringResource(R.string.oval), tool == PaintTool.OVAL) { selectedActionIndex = null; tool = PaintTool.OVAL }
                    Box {
                        TextButton(onClick = { shapeMenu = true }) { Text("Фігури ▾") }
                        DropdownMenu(shapeMenu, { shapeMenu = false }) {
                            PaintShape.values().forEach { option -> DropdownMenuItem(text = { Text(shapeLabel(option)) }, leadingIcon = { Icon(painterResource(shapeIcon(option)), null, tint = Color.Unspecified) }, onClick = { shape = option; tool = PaintTool.SHAPE; selectedActionIndex = null; shapeMenu = false }) }
                        }
                    }
                    ToolButton(R.drawable.paint_text, stringResource(R.string.text_tool), tool == PaintTool.TEXT) { selectedActionIndex = null; tool = PaintTool.TEXT }
                    ToolButton(R.drawable.paint_magnifier, "Лупа", tool == PaintTool.MAGNIFIER) { selectedActionIndex = null; tool = PaintTool.MAGNIFIER }
                }
                if (!loaded) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else {
                // The completed drawing is rasterized only when its history changes. The active
                // stroke is drawn directly below, which avoids allocating a full-screen bitmap
                // for every pointer event on low-memory tablets.
                val previewBitmap = remember(documentSize, baseBitmap, actions) {
                    if (documentSize.width > 0 && documentSize.height > 0) renderBitmap(documentSize, baseBitmap, actions) else null
                }
                DisposableEffect(previewBitmap) { onDispose { previewBitmap?.recycle() } }
                val selectedBounds = selectedActionIndex?.let { actions.getOrNull(it)?.let(::actionBounds) }
                val viewport = remember(canvasSize, documentSize, zoomFactor, viewCenter) {
                    paintViewport(canvasSize, documentSize, zoomFactor, viewCenter)
                }
                Canvas(Modifier.fillMaxSize().padding(10.dp).background(Color.White).border(1.dp, Color.Gray)
                .onSizeChanged {
                    canvasSize = it
                    if (documentSize == IntSize.Zero && it.width > 0 && it.height > 0) documentSize = it
                }
                .pointerHoverIcon(ComposePointerIcon(PointerIcon.getSystemIcon(localView.context,
                    if (tool == PaintTool.MAGNIFIER) PointerIcon.TYPE_ZOOM_IN
                    else (hoverPoint?.let { point -> viewport?.toDocument(point)?.let { docPoint -> selectedBounds?.let { pointerIconTypeForPoint(docPoint, it) } } }
                        ?: PointerIcon.TYPE_ARROW))))
                .pointerInput(viewport) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            hoverPoint = if (event.type == PointerEventType.Exit) null else event.changes.firstOrNull()?.position
                        }
                    }
                }
                // Keep this handler alive across recompositions, including selection and Shift changes.
                .pointerInput(viewport) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val secondaryButton = currentEvent.buttons.isSecondaryPressed
                        val transform = viewport ?: return@awaitEachGesture
                        val start = transform.toDocument(down.position) ?: return@awaitEachGesture
                        fun point(position: Offset): Offset = transform.toDocumentClamped(position)
                        paintFocusRequester.requestFocus()
                        down.consume()
                        if (tool == PaintTool.MAGNIFIER) {
                            var released = false
                            do {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                change.consume()
                                released = !change.pressed
                            } while (!released)
                            if (released) {
                                val nextZoom = stepPaintZoom(zoomFactor, zoomOut = secondaryButton)
                                if (nextZoom != zoomFactor) {
                                    viewCenter = zoomCenterForClick(canvasSize, transform, down.position, nextZoom / zoomFactor)
                                    zoomFactor = nextZoom
                                }
                            }
                            return@awaitEachGesture
                        }
                        val before = actions
                        val activeIndex = selectedActionIndex
                        val original = activeIndex?.let { actions.getOrNull(it) }
                        val bounds = original?.let(::actionBounds)
                        if (original != null && bounds != null) {
                            val mode = selectionModeForPoint(start, bounds)
                            if (mode < 0) {
                                // Commit on an outside click; never search older actions for selection.
                                selectedActionIndex = null
                                return@awaitEachGesture
                            }
                            var completed = false
                            try {
                                do {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    val delta = point(change.position) - start
                                    val target = transformedBounds(bounds, delta, mode)
                                    if (delta != Offset.Zero || actions != before) {
                                        actions = before.toMutableList().also { it[activeIndex] = transformAction(original, bounds, target) }
                                        redoActions = emptyList(); dirty = true
                                    }
                                    change.consume()
                                    completed = !change.pressed
                                } while (!completed)
                            } finally {
                                if (!completed) actions = before
                            }
                            return@awaitEachGesture
                        }
                        val gestureTool = tool
                        if (gestureTool == PaintTool.CURVE) {
                            var released = false
                            do {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                val point = point(change.position)
                                activeCurve = when (curveStage) {
                                    0 -> PaintAction(PaintTool.CURVE, listOf(start, start + (point - start) / 3f, start + (point - start) * 2f / 3f, point), selectedColor, selectedWidth)
                                    1 -> activeCurve?.copy(points = activeCurve!!.points.toMutableList().also { it[1] = point })
                                    else -> activeCurve?.copy(points = activeCurve!!.points.toMutableList().also { it[2] = point })
                                }
                                change.consume(); released = !change.pressed
                            } while (!released)
                            if (released) { curveStage = if (curveStage < 2) curveStage + 1 else 0; if (curveStage == 0) commitCurve() }
                            return@awaitEachGesture
                        }
                        if (gestureTool == PaintTool.TEXT || gestureTool == PaintTool.FILL) {
                            var released = false
                            do {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                change.consume()
                                released = !change.pressed
                            } while (!released)
                            if (released) {
                                if (gestureTool == PaintTool.TEXT) { textPosition = start; enteredText = "" }
                                else {
                                    actions = actions + PaintAction(PaintTool.FILL, listOf(start), selectedColor, selectedWidth)
                                    redoActions = emptyList(); dirty = true
                                }
                            }
                            return@awaitEachGesture
                        }
                        val color = if (gestureTool == PaintTool.ERASER) AndroidColor.WHITE else selectedColor
                        val width = when (gestureTool) { PaintTool.ERASER -> selectedWidth * 4; PaintTool.BRUSH -> selectedWidth * 2; else -> selectedWidth }
                        val isShape = gestureTool in listOf(PaintTool.LINE, PaintTool.RECTANGLE, PaintTool.OVAL, PaintTool.SHAPE)
                        var drawing = PaintAction(gestureTool, listOf(start, start), color, width, shape = if (gestureTool == PaintTool.SHAPE) shape else null)
                        activeAction = drawing
                        var completed = false
                        try {
                            do {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                val moved = point(change.position)
                                val end = when {
                                    shiftPressed && gestureTool in listOf(PaintTool.RECTANGLE, PaintTool.OVAL, PaintTool.SHAPE) -> constrainedSquareEnd(start, moved)
                                    shiftPressed && gestureTool == PaintTool.LINE -> constrainedLineEnd(start, moved)
                                    else -> moved
                                }
                                drawing = drawing.copy(points = if (isShape) listOf(start, end) else drawing.points + end)
                                activeAction = drawing
                                change.consume()
                                completed = !change.pressed
                            } while (!completed)
                            if (completed) {
                                actions = before + drawing
                                redoActions = emptyList(); dirty = true
                                selectedActionIndex = if (isShape) actions.lastIndex else null
                            }
                        } finally {
                            if (!completed) actions = before
                            activeAction = null
                        }
                    }
                }
        ) {
            viewport?.let { transform ->
                drawIntoCanvas {
                    val nativeCanvas = it.nativeCanvas
                    nativeCanvas.save()
                    nativeCanvas.translate(transform.left, transform.top)
                    nativeCanvas.scale(transform.scale, transform.scale)
                    nativeCanvas.clipRect(0, 0, documentSize.width, documentSize.height)
                    previewBitmap?.let { bitmap -> nativeCanvas.drawBitmap(bitmap, 0f, 0f, null) }
                    activeAction?.let { action -> drawPaintAction(nativeCanvas, null, action) }
                    activeCurve?.let { action -> drawPaintAction(nativeCanvas, null, action) }
                    nativeCanvas.restore()
                }
            }
            selectedActionIndex?.let { index ->
                actions.getOrNull(index)?.let { action ->
                    actionBounds(action)?.let { bounds ->
                        viewport?.let { transform ->
                            drawRect(Color(0xFF1976D2), transform.toScreen(bounds.topLeft), Size(bounds.width * transform.scale, bounds.height * transform.scale), style = Stroke(2f, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8f, 6f))))
                            selectionHandles(bounds).map(transform::toScreen).forEach { center ->
                                val origin = center - Offset(4f, 4f)
                                drawRect(Color.White, origin, Size(8f, 8f))
                                drawRect(Color(0xFF1976D2), origin, Size(8f, 8f), style = Stroke(1f))
                            }
                        }
                    }
                }
            }
        }
        }
            }
        }
    }

    if (closeRequested) AlertDialog(
        onDismissRequest = { closeRequested = false }, title = { Text(stringResource(R.string.save_changes_question)) },
        confirmButton = { TextButton(onClick = { save(onClose) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { Row { TextButton(onClick = onClose) { Text(stringResource(R.string.dont_save)) }; TextButton(onClick = { closeRequested = false }) { Text(stringResource(R.string.cancel)) } } },
    )
    if (colorPickerOpen) PaintColorPicker(
        initialColor = selectedColor,
        onChoose = { selectedColor = it; colorPickerOpen = false },
        onDismiss = { colorPickerOpen = false },
    )
    if (saveAsRequested) AlertDialog(
        modifier = Modifier.dialogKeys(saveAsName.isNotBlank(), ::submitSaveAs) { saveAsRequested = false },
        onDismissRequest = { saveAsRequested = false }, title = { Text(stringResource(R.string.save_as)) },
        text = { OutlinedTextField(saveAsName, { saveAsName = it }, singleLine = true, label = { Text(stringResource(R.string.name)) }) },
        confirmButton = { TextButton(onClick = ::submitSaveAs, enabled = saveAsName.isNotBlank()) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = { saveAsRequested = false }) { Text(stringResource(R.string.cancel)) } },
    )
    textPosition?.let { position -> AlertDialog(
        modifier = Modifier.dialogKeys(enteredText.isNotBlank(), {
            actions = actions + PaintAction(PaintTool.TEXT, listOf(position), selectedColor, selectedWidth, enteredText)
            selectedActionIndex = actions.lastIndex; redoActions = emptyList(); dirty = true; textPosition = null
        }, { textPosition = null }),
        onDismissRequest = { textPosition = null },
        title = { Text(stringResource(R.string.enter_text)) },
        text = { OutlinedTextField(enteredText, { enteredText = it }, singleLine = true) },
        confirmButton = { TextButton(enabled = enteredText.isNotBlank(), onClick = {
            actions = actions + PaintAction(PaintTool.TEXT, listOf(position), selectedColor, selectedWidth, enteredText)
            selectedActionIndex = actions.lastIndex; redoActions = emptyList(); dirty = true; textPosition = null
        }) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = { textPosition = null }) { Text(stringResource(R.string.cancel)) } },
    ) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolButton(icon: Int, label: String, selected: Boolean, action: () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        IconButton(
            onClick = action,
            modifier = Modifier.size(48.dp).semantics { this.selected = selected },
            colors = IconButtonDefaults.iconButtonColors(
                containerColor = if (selected) Color(0xFFCDE8FF) else Color.Transparent,
            ),
        ) {
            Icon(painterResource(icon), contentDescription = label, modifier = Modifier.size(24.dp), tint = Color.Unspecified)
        }
    }
}

@Composable
private fun PaintColorPicker(initialColor: Int, onChoose: (Int) -> Unit, onDismiss: () -> Unit) {
    val initialHsv = remember(initialColor) { FloatArray(3).also { AndroidColor.colorToHSV(initialColor, it) } }
    var hue by remember(initialColor) { mutableFloatStateOf(initialHsv[0]) }
    var saturation by remember(initialColor) { mutableFloatStateOf(initialHsv[1]) }
    var brightness by remember(initialColor) { mutableFloatStateOf(initialHsv[2]) }
    val preview = AndroidColor.HSVToColor(floatArrayOf(hue, saturation, brightness))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Вибрати колір") },
        text = {
            Column {
                Text("Торкніться палітри або перетягніть указівник")
                Spacer(Modifier.height(10.dp))
                Canvas(
                    Modifier.fillMaxWidth().height(180.dp).border(1.dp, Color.Gray)
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                fun choose(point: Offset) {
                                    hue = (point.x / size.width.coerceAtLeast(1) * 360f).coerceIn(0f, 359.9f)
                                    saturation = (point.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                                    if (brightness < 0.05f) brightness = 1f
                                }
                                choose(down.position)
                                down.consume()
                                do {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    choose(change.position)
                                    val pressed = change.pressed
                                    change.consume()
                                } while (pressed)
                            }
                        }.semantics { contentDescription = "Палітра кольорів" },
                ) {
                    val columns = 72
                    val rows = 18
                    val cellWidth = size.width / columns
                    val cellHeight = size.height / rows
                    for (row in 0 until rows) for (column in 0 until columns) {
                        val color = AndroidColor.HSVToColor(floatArrayOf(column * 360f / columns, (row + 0.5f) / rows, 1f))
                        drawRect(Color(color), Offset(column * cellWidth, row * cellHeight), Size(cellWidth + 1f, cellHeight + 1f))
                    }
                    val marker = Offset(hue / 360f * size.width, saturation * size.height)
                    drawCircle(Color.Black, radius = 11.dp.toPx(), center = marker, style = Stroke(2.dp.toPx()))
                    drawCircle(Color.White, radius = 8.dp.toPx(), center = marker, style = Stroke(2.dp.toPx()))
                }
                Spacer(Modifier.height(12.dp))
                Text("Яскравість")
                Slider(value = brightness, onValueChange = { brightness = it }, valueRange = 0f..1f)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(32.dp).background(Color(preview)).border(1.dp, Color.Gray))
                    Spacer(Modifier.width(10.dp))
                    Text("#" + Integer.toHexString(preview and 0xFFFFFF).padStart(6, '0').uppercase())
                }
            }
        },
        confirmButton = { TextButton(onClick = { onChoose(preview) }) { Text("Вибрати") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Скасувати") } },
    )
}

private fun renderPaintBytes(size: IntSize, base: Bitmap?, actions: List<PaintAction>, name: String): ByteArray {
    val bitmap = renderBitmap(size, base, actions)
    return try {
        if (name.endsWith(".bmp", ignoreCase = true)) encodeBmp24(bitmap)
        else ByteArrayOutputStream().use { output ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "Не вдалося закодувати PNG" }
            output.toByteArray()
        }
    } finally {
        bitmap.recycle()
    }
}

internal fun encodeBmp24(bitmap: Bitmap): ByteArray {
    val width = bitmap.width
    val height = bitmap.height
    val rowSize = ((width.toLong() * 3 + 3) / 4 * 4).toInt()
    val fileSize = 54L + rowSize.toLong() * height
    require(fileSize <= Int.MAX_VALUE) { "Зображення завелике для BMP" }
    val output = ByteArrayOutputStream(fileSize.toInt())
    fun short(value: Int) { output.write(value and 0xFF); output.write(value ushr 8 and 0xFF) }
    fun int(value: Int) { short(value); short(value ushr 16) }
    output.write('B'.code); output.write('M'.code)
    int(fileSize.toInt()); int(0); int(54)
    int(40); int(width); int(height); short(1); short(24)
    int(0); int(rowSize * height); int(2835); int(2835); int(0); int(0)
    val pixels = IntArray(width)
    for (y in height - 1 downTo 0) {
        bitmap.getPixels(pixels, 0, width, 0, y, width, 1)
        pixels.forEach { pixel ->
            output.write(AndroidColor.blue(pixel))
            output.write(AndroidColor.green(pixel))
            output.write(AndroidColor.red(pixel))
        }
        repeat(rowSize - width * 3) { output.write(0) }
    }
    return output.toByteArray()
}

internal data class PaintViewport(val left: Float, val top: Float, val scale: Float, val document: IntSize) {
    fun toDocument(screen: Offset): Offset? {
        val x = (screen.x - left) / scale
        val y = (screen.y - top) / scale
        return if (x >= 0f && y >= 0f && x < document.width && y < document.height) Offset(x, y) else null
    }

    fun toDocumentClamped(screen: Offset): Offset = Offset(
        ((screen.x - left) / scale).coerceIn(0f, document.width - 1f),
        ((screen.y - top) / scale).coerceIn(0f, document.height - 1f),
    )

    fun toScreen(point: Offset): Offset = Offset(left + point.x * scale, top + point.y * scale)
}

internal fun paintViewport(canvas: IntSize, document: IntSize, zoom: Float = 1f, center: Offset? = null): PaintViewport? {
    if (canvas.width <= 0 || canvas.height <= 0 || document.width <= 0 || document.height <= 0) return null
    require(zoom > 0f) { "Zoom must be positive" }
    val scale = min(canvas.width.toFloat() / document.width, canvas.height.toFloat() / document.height) * zoom
    val focus = center ?: Offset(document.width / 2f, document.height / 2f)
    val imageWidth = document.width * scale
    val imageHeight = document.height * scale
    return PaintViewport(
        left = if (imageWidth <= canvas.width) (canvas.width - imageWidth) / 2f
            else (canvas.width / 2f - focus.x * scale).coerceIn(canvas.width - imageWidth, 0f),
        top = if (imageHeight <= canvas.height) (canvas.height - imageHeight) / 2f
            else (canvas.height / 2f - focus.y * scale).coerceIn(canvas.height - imageHeight, 0f),
        scale = scale,
        document = document,
    )
}

internal fun zoomCenterForClick(canvas: IntSize, viewport: PaintViewport, click: Offset, scaleRatio: Float): Offset {
    val documentPoint = viewport.toDocument(click) ?: viewport.toDocumentClamped(click)
    val nextScale = viewport.scale * scaleRatio
    return Offset(
        documentPoint.x + (canvas.width / 2f - click.x) / nextScale,
        documentPoint.y + (canvas.height / 2f - click.y) / nextScale,
    )
}

internal fun stepPaintZoom(current: Float, zoomOut: Boolean): Float =
    (current + if (zoomOut) -0.05f else 0.05f).coerceIn(0.25f, 5f)

internal fun renderBitmap(size: IntSize, base: Bitmap?, actions: List<PaintAction>): Bitmap {
    val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
    val canvas = AndroidCanvas(bitmap); canvas.drawColor(AndroidColor.WHITE)
    base?.let { canvas.drawBitmap(it, 0f, 0f, null) }
    actions.forEach { action -> drawPaintAction(canvas, bitmap, action) }
    return bitmap
}

private fun drawPaintAction(canvas: AndroidCanvas, bitmap: Bitmap?, action: PaintAction) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = action.color; strokeWidth = action.width; strokeCap = Paint.Cap.ROUND; style = Paint.Style.STROKE
    }
    val start = action.points.firstOrNull() ?: return
    val end = action.points.lastOrNull() ?: return
    when (action.tool) {
        PaintTool.PENCIL, PaintTool.BRUSH, PaintTool.ERASER -> action.points.zipWithNext().forEach { (a, b) -> canvas.drawLine(a.x, a.y, b.x, b.y, paint) }
        PaintTool.FILL -> bitmap?.let { floodFill(it, start.x.toInt(), start.y.toInt(), action.color) }
        PaintTool.MAGNIFIER -> Unit
        PaintTool.LINE -> canvas.drawLine(start.x, start.y, end.x, end.y, paint)
        PaintTool.CURVE -> if (action.points.size >= 4) {
            val path = Path().apply { moveTo(start.x, start.y); cubicTo(action.points[1].x, action.points[1].y, action.points[2].x, action.points[2].y, action.points[3].x, action.points[3].y) }
            canvas.drawPath(path, paint)
        }
        PaintTool.RECTANGLE -> canvas.drawRect(RectF(minOf(start.x, end.x), minOf(start.y, end.y), maxOf(start.x, end.x), maxOf(start.y, end.y)), paint)
        PaintTool.OVAL -> canvas.drawOval(RectF(minOf(start.x, end.x), minOf(start.y, end.y), maxOf(start.x, end.x), maxOf(start.y, end.y)), paint)
        PaintTool.SHAPE -> action.shape?.let { canvas.drawPath(shapePath(it, start, end), paint) }
        PaintTool.TEXT -> {
            paint.style = Paint.Style.FILL; paint.textSize = (action.width * 5).coerceAtLeast(18f)
            canvas.save(); canvas.translate(start.x, start.y); canvas.scale(action.scaleX, action.scaleY)
            canvas.drawText(action.text, 0f, 0f, paint); canvas.restore()
        }
    }
}

private fun shapeLabel(shape: PaintShape): String = shape.name.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
private fun shapeIcon(shape: PaintShape): Int = when (shape) {
    PaintShape.TRIANGLE -> R.drawable.paint_triangle; PaintShape.RIGHT_TRIANGLE -> R.drawable.paint_right_triangle
    PaintShape.STAR4 -> R.drawable.paint_star4; PaintShape.STAR5 -> R.drawable.paint_star5; PaintShape.STAR6 -> R.drawable.paint_star6
    PaintShape.DIAMOND -> R.drawable.paint_diamond; PaintShape.PENTAGON -> R.drawable.paint_pentagon
    PaintShape.ROUNDED_RECT -> R.drawable.paint_rounded_rect; PaintShape.HEART -> R.drawable.paint_heart
    PaintShape.ARROW_UP -> R.drawable.paint_arrow_up; PaintShape.ARROW_DOWN -> R.drawable.paint_arrow_down
    PaintShape.ARROW_LEFT -> R.drawable.paint_arrow_left; PaintShape.ARROW_RIGHT -> R.drawable.paint_arrow_right
}

private fun shapePath(shape: PaintShape, start: Offset, end: Offset): Path {
    val l = minOf(start.x, end.x); val r = maxOf(start.x, end.x); val t = minOf(start.y, end.y); val b = maxOf(start.y, end.y); val cx = (l + r) / 2f; val cy = (t + b) / 2f
    val path = Path()
    fun polygon(points: List<Pair<Float, Float>>) { path.moveTo(points[0].first, points[0].second); points.drop(1).forEach { path.lineTo(it.first, it.second) }; path.close() }
    when (shape) {
        PaintShape.TRIANGLE -> polygon(listOf(cx to t, r to b, l to b))
        PaintShape.RIGHT_TRIANGLE -> polygon(listOf(l to t, l to b, r to b))
        PaintShape.DIAMOND -> polygon(listOf(cx to t, r to cy, cx to b, l to cy))
        PaintShape.PENTAGON -> polygon((0 until 5).map { i -> val a = -Math.PI / 2 + i * 2 * Math.PI / 5; cx + (r-l)/2 * kotlin.math.cos(a).toFloat() to cy + (b-t)/2 * kotlin.math.sin(a).toFloat() })
        PaintShape.STAR4, PaintShape.STAR5, PaintShape.STAR6 -> { val n = when (shape) { PaintShape.STAR4 -> 4; PaintShape.STAR5 -> 5; else -> 6 }; polygon((0 until n * 2).map { i -> val a = -Math.PI / 2 + i * Math.PI / n; val rad = if (i % 2 == 0) 1f else .42f; cx + (r-l)/2 * rad * kotlin.math.cos(a).toFloat() to cy + (b-t)/2 * rad * kotlin.math.sin(a).toFloat() }) }
        PaintShape.ROUNDED_RECT -> path.addRoundRect(RectF(l, t, r, b), 18f, 18f, Path.Direction.CW)
        PaintShape.HEART -> { path.moveTo(cx, b); path.cubicTo(l, cy, l, t, cx, cy); path.cubicTo(r, t, r, cy, cx, b); path.close() }
        PaintShape.ARROW_UP -> polygon(listOf(cx to t, r to cy, cx + (r-l)*.18f to cy, cx + (r-l)*.18f to b, cx - (r-l)*.18f to b, cx - (r-l)*.18f to cy, l to cy))
        PaintShape.ARROW_DOWN -> polygon(listOf(l to cy, cx - (r-l)*.18f to cy, cx - (r-l)*.18f to t, cx + (r-l)*.18f to t, cx + (r-l)*.18f to cy, r to cy, cx to b))
        PaintShape.ARROW_RIGHT -> polygon(listOf(cx to t, r to cy, cx to b, cx to cy + (b-t)*.18f, l to cy + (b-t)*.18f, l to cy - (b-t)*.18f, cx to cy - (b-t)*.18f))
        PaintShape.ARROW_LEFT -> polygon(listOf(l to cy, cx to t, cx to cy - (b-t)*.18f, r to cy - (b-t)*.18f, r to cy + (b-t)*.18f, cx to cy + (b-t)*.18f, cx to b))
    }
    return path
}

internal fun floodFill(bitmap: Bitmap, startX: Int, startY: Int, replacement: Int) {
    if (startX !in 0 until bitmap.width || startY !in 0 until bitmap.height) return
    val target = bitmap.getPixel(startX, startY)
    if (target == replacement) return

    // A blank canvas is the common case when filling the whole drawing. Avoid
    // allocating one queue slot per pixel (which can freeze large displays).
    var uniform = true
    val rowPixels = IntArray(bitmap.width)
    for (y in 0 until bitmap.height) {
        bitmap.getPixels(rowPixels, 0, bitmap.width, 0, y, bitmap.width, 1)
        if (rowPixels.any { it != target }) {
            uniform = false
            break
        }
    }
    if (uniform) {
        bitmap.eraseColor(replacement)
        return
    }

    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    var queue = IntArray(minOf(4096, pixels.size.coerceAtLeast(1)))
    var head = 0; var tail = 0
    fun enqueue(x: Int, y: Int) {
        val index = y * bitmap.width + x
        if (x in 0 until bitmap.width && y in 0 until bitmap.height && pixels[index] == target) {
            pixels[index] = replacement
            if (tail == queue.size) queue = queue.copyOf(queue.size * 2)
            queue[tail++] = y * bitmap.width + x
        }
    }
    enqueue(startX, startY)
    while (head < tail) {
        val value = queue[head++]
        val x = value % bitmap.width; val y = value / bitmap.width
        enqueue(x + 1, y); enqueue(x - 1, y); enqueue(x, y + 1); enqueue(x, y - 1)
    }
    bitmap.setPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
}

private fun constrainedSquareEnd(start: Offset, end: Offset): Offset {
    val dx = end.x - start.x
    val dy = end.y - start.y
    val side = maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy))
    return Offset(start.x + if (dx < 0) -side else side, start.y + if (dy < 0) -side else side)
}

private fun constrainedLineEnd(start: Offset, end: Offset): Offset {
    val dx = end.x - start.x
    val dy = end.y - start.y
    val length = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
    if (length == 0f) return start
    val step = (Math.PI / 4.0)
    val angle = kotlin.math.atan2(dy.toDouble(), dx.toDouble())
    val snapped = kotlin.math.round(angle / step) * step
    return Offset(
        start.x + (kotlin.math.cos(snapped) * length).toFloat(),
        start.y + (kotlin.math.sin(snapped) * length).toFloat(),
    )
}

internal fun actionBounds(action: PaintAction): androidx.compose.ui.geometry.Rect? {
    action.editBounds?.let { return it }
    if (action.points.isEmpty()) return null
    if (action.tool == PaintTool.TEXT) {
        val start = action.points.first()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = (action.width * 5).coerceAtLeast(18f) }
        val ink = Rect()
        paint.getTextBounds(action.text, 0, action.text.length, ink)
        return androidx.compose.ui.geometry.Rect(
            start.x + minOf(0f, ink.left.toFloat()) * action.scaleX - 4f,
            start.y + paint.fontMetrics.ascent * action.scaleY - 4f,
            start.x + maxOf(paint.measureText(action.text), ink.right.toFloat()) * action.scaleX + 4f,
            start.y + paint.fontMetrics.descent * action.scaleY + 4f,
        )
    }
    val padding = maxOf(4f, action.width / 2f)
    return androidx.compose.ui.geometry.Rect(
        action.points.minOf { it.x } - padding, action.points.minOf { it.y } - padding,
        action.points.maxOf { it.x } + padding, action.points.maxOf { it.y } + padding,
    )
}

private fun selectionHandles(bounds: androidx.compose.ui.geometry.Rect): List<Offset> = listOf(
    bounds.topLeft, Offset(bounds.center.x, bounds.top), bounds.topRight,
    Offset(bounds.right, bounds.center.y), bounds.bottomRight, Offset(bounds.center.x, bounds.bottom),
    bounds.bottomLeft, Offset(bounds.left, bounds.center.y),
)

// -1 = outside, 0 = move. Use the same finite hit zones for hover and dragging.
internal fun selectionModeForPoint(point: Offset, bounds: androidx.compose.ui.geometry.Rect): Int {
    if (!bounds.inflate(5f).contains(point)) return -1
    val horizontalTolerance = minOf(8f, bounds.width / 4f)
    val verticalTolerance = minOf(8f, bounds.height / 4f)
    val horizontal = when {
        kotlin.math.abs(point.x - bounds.left) <= horizontalTolerance -> 1
        kotlin.math.abs(point.x - bounds.right) <= horizontalTolerance -> 2
        else -> 0
    }
    val vertical = when {
        kotlin.math.abs(point.y - bounds.top) <= verticalTolerance -> 4
        kotlin.math.abs(point.y - bounds.bottom) <= verticalTolerance -> 8
        else -> 0
    }
    return if (horizontal == 0 && vertical == 0 && !bounds.contains(point)) -1 else horizontal or vertical
}

private fun pointerIconTypeForPoint(point: Offset, bounds: androidx.compose.ui.geometry.Rect): Int = when (selectionModeForPoint(point, bounds)) {
    -1 -> PointerIcon.TYPE_ARROW
    1, 2 -> PointerIcon.TYPE_HORIZONTAL_DOUBLE_ARROW
    4, 8 -> PointerIcon.TYPE_VERTICAL_DOUBLE_ARROW
    5, 10 -> PointerIcon.TYPE_TOP_LEFT_DIAGONAL_DOUBLE_ARROW
    6, 9 -> PointerIcon.TYPE_TOP_RIGHT_DIAGONAL_DOUBLE_ARROW
    else -> PointerIcon.TYPE_ALL_SCROLL
}

internal fun transformedBounds(bounds: androidx.compose.ui.geometry.Rect, delta: Offset, mode: Int): androidx.compose.ui.geometry.Rect {
    if (mode == 0) return bounds.translate(delta)
    return androidx.compose.ui.geometry.Rect(
        if (mode and 1 != 0) minOf(bounds.left + delta.x, bounds.right - 4f) else bounds.left,
        if (mode and 4 != 0) minOf(bounds.top + delta.y, bounds.bottom - 4f) else bounds.top,
        if (mode and 2 != 0) maxOf(bounds.right + delta.x, bounds.left + 4f) else bounds.right,
        if (mode and 8 != 0) maxOf(bounds.bottom + delta.y, bounds.top + 4f) else bounds.bottom,
    )
}

internal fun transformAction(action: PaintAction, from: androidx.compose.ui.geometry.Rect, to: androidx.compose.ui.geometry.Rect): PaintAction = action.copy(
    points = resizePoints(action.points, from, to),
    scaleX = action.scaleX * to.width / from.width.coerceAtLeast(1f),
    scaleY = action.scaleY * to.height / from.height.coerceAtLeast(1f),
    editBounds = to,
)

private fun resizePoints(points: List<Offset>, from: androidx.compose.ui.geometry.Rect, to: androidx.compose.ui.geometry.Rect): List<Offset> {
    val sx = to.width / from.width.coerceAtLeast(1f)
    val sy = to.height / from.height.coerceAtLeast(1f)
    return points.map { Offset(to.left + (it.x - from.left) * sx, to.top + (it.y - from.top) * sy) }
}

internal fun blankPaintPng(): ByteArray {
    val bitmap = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply { eraseColor(AndroidColor.WHITE) }
    return ByteArrayOutputStream().use { output -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, output); output.toByteArray() }
}

private fun nextDrawingName(nodes: Collection<FileNode>): String {
    val names = nodes.filter { it.parentId == FileOperations.ROOT_ID && it.trashedAt == null }.map { it.name.lowercase() }.toSet()
    var number = 1
    while (true) {
        val candidate = if (number == 1) "Новий малюнок.png" else "Новий малюнок ($number).png"
        if (candidate.lowercase() !in names) return candidate
        number++
    }
}

