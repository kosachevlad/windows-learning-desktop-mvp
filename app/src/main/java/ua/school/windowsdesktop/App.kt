package ua.school.windowsdesktop

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.graphics.BitmapFactory
import android.media.MediaPlayer
import android.widget.EditText
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.graphics.Typeface
import android.view.Gravity
import java.io.File
import java.io.ByteArrayOutputStream
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ua.school.windowsdesktop.data.LearningFileRepository
import ua.school.windowsdesktop.data.SharedFolderRepository
import ua.school.windowsdesktop.domain.*

private sealed interface AppScreen {
    data object Desktop : AppScreen
    data class Explorer(val folderId: String = FileOperations.ROOT_ID) : AppScreen
    data object SharedFolder : AppScreen
    data class Notepad(val fileId: String? = null, val returnFolderId: String? = null) : AppScreen
    data object WordHome : AppScreen
    data class Word2(val fileId: String? = null) : AppScreen
    data object Settings : AppScreen
    data object PowerPoint : AppScreen
    data object Calculator : AppScreen
    data object Calendar : AppScreen
    data class Word(val fileId: String? = null, val returnFolderId: String? = null) : AppScreen
    data class Paint(val fileId: String? = null, val returnFolderId: String? = null) : AppScreen
    data object ThisPc : AppScreen
    data object SystemInfo : AppScreen
    data object Trash : AppScreen
    data object Browser : AppScreen
    data class Photo(val fileId: String) : AppScreen
    data class Music(val fileId: String) : AppScreen
}

private enum class WordMode { BOTH, WORD_1, WORD_2 }

@Composable
fun WindowsLearningDesktopApp(
    repository: LearningFileRepository,
    keyboardLanguage: String = "uk",
    onKeyboardLanguage: (String) -> Unit = {},
) {
    val snapshot by repository.snapshots.collectAsState()
    var screen by remember { mutableStateOf<AppScreen>(AppScreen.Desktop) }
    var screenRequestedAtMs by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    var error by remember { mutableStateOf<String?>(null) }
    var clipboardReady by remember { mutableStateOf(false) }
    var showFileExtensions by remember { mutableStateOf(false) }
    var showLoader by remember { mutableStateOf(false) }
    var loaderRequest by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val wordPreferences = remember(context) { context.getSharedPreferences("word_settings", android.content.Context.MODE_PRIVATE) }
    var wordMode by remember { mutableStateOf(runCatching { WordMode.valueOf(wordPreferences.getString("mode", WordMode.BOTH.name) ?: WordMode.BOTH.name) }.getOrDefault(WordMode.BOTH)) }
    fun setWordMode(mode: WordMode) { wordMode = mode; wordPreferences.edit().putString("mode", mode.name).apply() }
    fun wordFileScreen(id: String): AppScreen = if (wordMode == WordMode.WORD_2) AppScreen.Word2(id) else AppScreen.Word(id)
    val sharedFolder = remember { SharedFolderRepository(context) }
    var sharedRefresh by remember { mutableIntStateOf(0) }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runCatching { sharedFolder.remember(uri); sharedRefresh++ }.onFailure { error = errorMessage(it) }
    }
    val appScope = rememberCoroutineScope()
    val nodes = remember(snapshot) { snapshot.nodes.values.toList() }
    fun showLoading() { showLoader = true; loaderRequest++ }
    LaunchedEffect(loaderRequest) {
        if (loaderRequest > 0) {
            delay(220)
            showLoader = false
        }
    }
    fun open(next: AppScreen) {
        showLoading()
        appScope.launch {
            withFrameNanos { }
            screenRequestedAtMs = android.os.SystemClock.elapsedRealtime()
            PerformanceMonitor.markScreenRequested(next.javaClass.simpleName)
            screen = next
        }
    }
    LaunchedEffect(screen) {
        withFrameNanos { PerformanceMonitor.markScreenDisplayed(screen.javaClass.simpleName, screenRequestedAtMs) }
    }
    LaunchedEffect(repository) {
        withFrameNanos { PerformanceMonitor.markContentReady("Desktop") }
    }
    LaunchedEffect(repository) {
        val standardFolders = listOf("Відеозаписи", "Документи", "Завантаження", "Зображення", "Музика")
        var rootChildren = repository.children(FileOperations.ROOT_ID)
        standardFolders.forEach { name ->
            if (rootChildren.none { it.kind == FileKind.FOLDER && it.name == name }) {
                repository.createFolder(name, FileOperations.ROOT_ID)
            }
        }
        rootChildren = repository.children(FileOperations.ROOT_ID)
        val pictures = rootChildren.firstOrNull { it.kind == FileKind.FOLDER && it.name == "Зображення" }
        if (pictures != null && repository.children(pictures.id).none { it.name.endsWith(".jpg", true) }) {
            val photos = listOf("Україна.jpg" to "image1.png", "Україна єдина.jpg" to "image2.png", "Квіти.jpg" to "image5.png", "Друзі.jpg" to "image7.png")
            val encodedPhotos = withContext(Dispatchers.Default) { photos.map { (name, asset) ->
                val source = context.assets.open("browser/images/$asset").use { it.readBytes() }
                val bitmap = BitmapFactory.decodeByteArray(source, 0, source.size)
                val bytes = ByteArrayOutputStream().also { bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
                bitmap.recycle()
                name to bytes
            } }
            encodedPhotos.forEach { (name, bytes) ->
                repository.createPaint(name, pictures.id, bytes)
            }
        }
        val bundledContent = context.getSharedPreferences("bundled_content", android.content.Context.MODE_PRIVATE)
        if (!bundledContent.getBoolean("coloring_pages_v1_seeded", false)) {
            val coloringFolder = rootChildren.firstOrNull { it.kind == FileKind.FOLDER && it.name == "Розмальовки" }
                ?: repository.createFolder("Розмальовки", FileOperations.ROOT_ID)
            val existingNames = repository.children(coloringFolder.id).map { it.name }.toSet()
            (1..5).forEach { number ->
                val name = "$number-paint.bmp"
                if (name !in existingNames) {
                    val bytes = withContext(Dispatchers.IO) { context.assets.open("coloring/$name").use { it.readBytes() } }
                    repository.createPaint(name, coloringFolder.id, bytes)
                }
            }
            bundledContent.edit().putBoolean("coloring_pages_v1_seeded", true).apply()
        }
        val musicFolder = rootChildren.firstOrNull { it.kind == FileKind.FOLDER && it.name == "Музика" }
        if (musicFolder != null) {
            val existingNames = repository.children(musicFolder.id).map { it.name }.toSet()
            val bundledSongs = listOf(
                "Антоніо Вівальді — Зима.mp3" to "vivaldi-winter.mp3",
                "Океан Ельзи - Той день - 320.mp3" to "okean-elzy-toy-den-320.mp3",
            )
            bundledSongs.filter { (name, _) -> name !in existingNames }.forEach { (name, asset) ->
                val bytes = withContext(Dispatchers.IO) { context.assets.open("music/$asset").use { it.readBytes() } }
                repository.createPaint(name, musicFolder.id, bytes)
            }
        }
    }
    MaterialTheme {
        Box(Modifier.fillMaxSize()) {
        if (screen is AppScreen.Word2 || screen == AppScreen.PowerPoint || screen == AppScreen.Calculator || screen == AppScreen.Calendar) {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars)) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    if (screen is AppScreen.Word2) Word2Screen(repository, nodes, (screen as AppScreen.Word2).fileId, onClose = { open(AppScreen.Desktop) }, onError = { error = it })
                    else when (screen) {
                        AppScreen.PowerPoint -> PowerPointScreen(onClose = { open(AppScreen.Desktop) })
                        AppScreen.Calculator -> WebToolScreen("calculator", "Калькулятор", onClose = { open(AppScreen.Desktop) })
                        else -> WebToolScreen("calendar", "Календар", onClose = { open(AppScreen.Desktop) })
                    }
                }
                Taskbar(
                    keyboardLanguage = keyboardLanguage,
                    onKeyboardLanguage = onKeyboardLanguage,
                    onDesktop = { open(AppScreen.Desktop) },
                    onFiles = { open(AppScreen.Explorer()) },
                    onNotepad = { open(AppScreen.Notepad()) },
                    onPaint = { open(AppScreen.Paint()) },
                    onBrowser = { open(AppScreen.Browser) },
                    onMusic = { open(AppScreen.Music(nodes.firstOrNull { it.name.endsWith(".mp3", true) }?.id ?: "")) },
                    onWord = { open(if (wordMode == WordMode.WORD_2) AppScreen.Word2() else AppScreen.WordHome) },
                    onWord2 = { open(AppScreen.Word2()) },
                    onPowerPoint = { open(AppScreen.PowerPoint) },
                    onCalculator = { open(AppScreen.Calculator) }, onCalendar = { open(AppScreen.Calendar) },
                    onSettings = { open(AppScreen.Settings) }, wordMode = wordMode,
                    onShowLoading = ::showLoading,
                )
            }
        } else {
        DesktopViewport {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (val current = screen) {
                    AppScreen.Desktop -> DesktopScreen(
                        repository = repository,
                        nodes = nodes,
                        onFiles = { open(AppScreen.Explorer()) },
                        onComputer = { open(AppScreen.ThisPc) },
                        onComputerProperties = { open(AppScreen.SystemInfo) },
                        onNotepad = { open(AppScreen.Notepad()) },
                        onTrash = { open(AppScreen.Trash) },
                        onPaint = { open(AppScreen.Paint()) },
                        onBrowser = { open(AppScreen.Browser) },
                        onFolder = { open(AppScreen.Explorer(it)) },
                        onText = { open(AppScreen.Notepad(it)) },
                        onWord = { open(wordFileScreen(it)) },
                        onPaintFile = { open(AppScreen.Paint(it)) },
                        onShowLoading = ::showLoading,
                        onError = { error = it },
                        showFileExtensions = showFileExtensions,
                        trashNotEmpty = snapshot.nodes.values.any { it.trashedAt != null },
                    )
                    is AppScreen.Explorer -> ExplorerScreen(repository, sharedFolder, current.folderId, nodes,
                        onFolder = { open(AppScreen.Explorer(it)) }, onText = { open(AppScreen.Notepad(it, returnFolderId = current.folderId)) },
                        onWord = { open(if (wordMode == WordMode.WORD_2) AppScreen.Word2(it) else AppScreen.Word(it, returnFolderId = current.folderId)) },
                        onPaint = { open(AppScreen.Paint(it, returnFolderId = current.folderId)) },
                        onPhoto = { open(AppScreen.Photo(it)) },
                        onMusic = { open(AppScreen.Music(it)) },
                        onDesktop = { open(AppScreen.Desktop) }, onError = { error = it },
                        clipboardReady = clipboardReady, onClipboardReady = { clipboardReady = it },
                        onShowLoading = ::showLoading,
                        showFileExtensions = showFileExtensions, onSharedFolder = { open(AppScreen.SharedFolder) })
                    AppScreen.SharedFolder -> SharedFolderScreen(repository, sharedFolder, sharedRefresh, onPickFolder = { folderPicker.launch(sharedFolder.treeUri) }, onBack = { open(AppScreen.Explorer()) }, onError = { error = it })
                    is AppScreen.Notepad -> NotepadScreen(repository, current.fileId?.let(snapshot.nodes::get), snapshot.nodes.values,
                        onClose = { open(current.returnFolderId?.let { AppScreen.Explorer(it) } ?: AppScreen.Desktop) },
                        onError = { error = it }, keyboardLanguage = keyboardLanguage,
                        onKeyboardLanguage = onKeyboardLanguage, showFileExtensions = showFileExtensions)
                    AppScreen.WordHome -> WordHomeScreen(
                        nodes = nodes,
                        onNew = { open(AppScreen.Word()) },
                        onOpen = { open(AppScreen.Word(it)) },
                    )
                    is AppScreen.Word2 -> Word2Screen(repository, nodes, current.fileId, onClose = { open(AppScreen.Desktop) }, onError = { error = it })
                    AppScreen.PowerPoint -> PowerPointScreen(onClose = { open(AppScreen.Desktop) })
                    AppScreen.Calculator -> WebToolScreen("calculator", "Калькулятор", onClose = { open(AppScreen.Desktop) })
                    AppScreen.Calendar -> WebToolScreen("calendar", "Календар", onClose = { open(AppScreen.Desktop) })
                    AppScreen.Settings -> WordSettingsScreen(wordMode, ::setWordMode, onClose = { open(AppScreen.Desktop) })
                    is AppScreen.Word -> WordEditorScreen(repository, current.fileId?.let(snapshot.nodes::get), snapshot.nodes.values,
                        onHome = { open(AppScreen.WordHome) },
                        onClose = { open(current.returnFolderId?.let { AppScreen.Explorer(it) } ?: AppScreen.Desktop) },
                        onError = { error = it }, showFileExtensions = showFileExtensions)
                    is AppScreen.Paint -> PaintScreen(repository, current.fileId?.let(snapshot.nodes::get), snapshot.nodes.values,
                        onClose = { open(current.returnFolderId?.let { AppScreen.Explorer(it) } ?: AppScreen.Desktop) },
                        onError = { error = it }, showFileExtensions = showFileExtensions)
                    AppScreen.ThisPc -> ThisPcScreen(onClose = { open(AppScreen.Desktop) })
                    AppScreen.SystemInfo -> SystemInfoScreen(onClose = { open(AppScreen.Desktop) })
                    AppScreen.Trash -> TrashScreen(repository, nodes,
                        onDesktop = { open(AppScreen.Desktop) }, onError = { error = it },
                        showFileExtensions = showFileExtensions)
                    AppScreen.Browser -> {
                        val downloadsFolder = snapshot.nodes.values.firstOrNull {
                            it.parentId == FileOperations.ROOT_ID && it.kind == FileKind.FOLDER && it.name == "Завантаження"
                        }
                        BrowserScreen(
                            repository = repository,
                            downloadsFolderId = downloadsFolder?.id,
                            downloads = downloadsFolder?.let { folder ->
                                snapshot.nodes.values.filter { it.parentId == folder.id && it.trashedAt == null }
                                    .sortedByDescending { it.modifiedAt }
                            }.orEmpty(),
                            onOpenDownloads = { downloadsFolder?.let { open(AppScreen.Explorer(it.id)) } },
                            onClose = { open(AppScreen.Desktop) },
                        )
                    }
                    is AppScreen.Photo -> PhotoScreen(repository, current.fileId?.let(snapshot.nodes::get), onClose = { open(AppScreen.Explorer(FileOperations.ROOT_ID)) })
                    is AppScreen.Music -> MusicScreen(repository, current.fileId?.let(snapshot.nodes::get), onClose = { open(AppScreen.Desktop) })
                }
            }
            Taskbar(
                keyboardLanguage = keyboardLanguage,
                onKeyboardLanguage = onKeyboardLanguage,
                onDesktop = { open(AppScreen.Desktop) },
                onFiles = { open(AppScreen.Explorer()) },
                onNotepad = { open(AppScreen.Notepad()) },
                onPaint = { open(AppScreen.Paint()) },
                onBrowser = { open(AppScreen.Browser) },
                onMusic = { open(AppScreen.Music(nodes.firstOrNull { it.name.endsWith(".mp3", true) }?.id ?: "")) },
                onWord = { open(if (wordMode == WordMode.WORD_2) AppScreen.Word2() else AppScreen.WordHome) },
                onWord2 = { open(AppScreen.Word2()) },
                onPowerPoint = { open(AppScreen.PowerPoint) },
                onCalculator = { open(AppScreen.Calculator) }, onCalendar = { open(AppScreen.Calendar) },
                onSettings = { open(AppScreen.Settings) }, wordMode = wordMode,
                onShowLoading = ::showLoading,
            )
        }
        }
        }
        if (showLoader) AppLoadingOverlay()
        error?.let { message -> AlertDialog(onDismissRequest = { error = null },
            title = { Text(stringResource(R.string.error_title)) }, text = { Text(message) },
            confirmButton = { TextButton(onClick = { error = null }) { Text(stringResource(R.string.ok)) } }) }
        }
    }
}

@Composable private fun WordSettingsScreen(mode: WordMode, onModeChange: (WordMode) -> Unit, onClose: () -> Unit) {
    var showWordOptions by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(Color(0xFFF4F6FA))) {
        WindowTitle("Налаштування", onClose)
        Text("Налаштування", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(24.dp))
        Card(onClick = { showWordOptions = !showWordOptions }, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
            Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(R.drawable.start_word), null, Modifier.size(32.dp))
                Text("Word", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 14.dp).weight(1f))
                Text(if (showWordOptions) "⌃" else "⌄")
            }
        }
        if (showWordOptions) {
            listOf(
                WordMode.BOTH to "Використовувати обидві версії",
                WordMode.WORD_1 to "Використовувати Word 1.0",
                WordMode.WORD_2 to "Використовувати Word 2.0",
            ).forEach { (option, label) ->
                Row(Modifier.fillMaxWidth().clickable { onModeChange(option) }.padding(horizontal = 30.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = mode == option, onClick = { onModeChange(option) })
                    Text(label, modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

@Composable private fun Taskbar(
    keyboardLanguage: String,
    onKeyboardLanguage: (String) -> Unit,
    onDesktop: () -> Unit,
    onFiles: () -> Unit,
    onNotepad: () -> Unit,
    onPaint: () -> Unit,
    onBrowser: () -> Unit,
    onMusic: () -> Unit,
    onWord: () -> Unit,
    onWord2: () -> Unit,
    onPowerPoint: () -> Unit,
    onCalculator: () -> Unit,
    onCalendar: () -> Unit,
    onSettings: () -> Unit,
    wordMode: WordMode,
    onShowLoading: () -> Unit,
) {
    var languageMenu by remember { mutableStateOf(false) }
    var startMenu by remember { mutableStateOf(false) }
    val clockText by produceState(initialValue = SimpleDateFormat("H:mm", Locale.ROOT).format(Date())) {
        while (true) {
            val now = System.currentTimeMillis()
            value = SimpleDateFormat("H:mm", Locale.ROOT).format(Date(now))
            // Align to the next minute rather than to the time the taskbar was opened.
            delay(60_000L - now % 60_000L)
        }
    }
    Row(
        Modifier.fillMaxWidth().background(Color(0xE61B1B1B)).padding(horizontal = 8.dp, vertical = 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            IconButton(onClick = { onShowLoading(); startMenu = !startMenu }) {
                Image(painterResource(R.drawable.start_btn), "Пуск", Modifier.size(48.dp))
            }
            DropdownMenu(
                expanded = startMenu,
                onDismissRequest = { startMenu = false },
                modifier = Modifier.width(270.dp),
                offset = DpOffset(0.dp, 0.dp),
            ) {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    data class StartApp(val name: String, val icon: Int, val action: () -> Unit = {})
                    listOf(
                    StartApp("Блокнот", R.drawable.notepad) { startMenu = false; onNotepad() },
                    StartApp("Excel", R.drawable.start_excel),
                    StartApp("Google Chrome", R.drawable.start_chrome) { startMenu = false; onBrowser() },
                    StartApp("Календар", R.drawable.start_calendar) { startMenu = false; onCalendar() },
                    StartApp("Калькулятор", R.drawable.start_calculator) { startMenu = false; onCalculator() },
                    StartApp("Мої файли", R.drawable.my_files) { startMenu = false; onFiles() },
                    StartApp("Музика", R.drawable.music_icon) { startMenu = false; onMusic() },
                    StartApp("Paint", R.drawable.paint) { startMenu = false; onPaint() },
                    StartApp("PowerPoint", R.drawable.start_powerpoint) { startMenu = false; onPowerPoint() },
                    StartApp("Робочий стіл", R.drawable.start_btn) { startMenu = false; onDesktop() },
                    StartApp("Налаштування", R.drawable.start_settings) { startMenu = false; onSettings() },
                    ).plus(when (wordMode) {
                        WordMode.BOTH -> listOf(StartApp("Word 1.0", R.drawable.start_word) { startMenu = false; onWord() }, StartApp("Word 2.0", R.drawable.start_word) { startMenu = false; onWord2() })
                        WordMode.WORD_1 -> listOf(StartApp("Word", R.drawable.start_word) { startMenu = false; onWord() })
                        WordMode.WORD_2 -> listOf(StartApp("Word", R.drawable.start_word) { startMenu = false; onWord2() })
                    }).sortedBy { it.name.lowercase() }.forEach { app ->
                    DropdownMenuItem(
                        text = { Text(app.name) },
                        leadingIcon = { Icon(painterResource(app.icon), null, Modifier.size(28.dp), tint = Color.Unspecified) },
                        onClick = app.action,
                    )
                    }
                }
            }
        }
        IconButton(onClick = {}, modifier = Modifier.size(36.dp)) { Image(painterResource(R.drawable.start_search), "Пошук", Modifier.size(30.dp)) }
        IconButton(onClick = onFiles, modifier = Modifier.size(36.dp)) { Image(painterResource(R.drawable.my_files), stringResource(R.string.my_files), Modifier.size(30.dp)) }
        IconButton(onClick = onNotepad, modifier = Modifier.size(36.dp)) { Image(painterResource(R.drawable.notepad), stringResource(R.string.notepad), Modifier.size(30.dp)) }
        IconButton(onClick = onPaint, modifier = Modifier.size(36.dp)) { Image(painterResource(R.drawable.paint), "Paint", Modifier.size(30.dp)) }
        Spacer(Modifier.weight(1f))
        Box {
        TextButton(onClick = { languageMenu = true }, modifier = Modifier.height(36.dp)) {
            Text(
                when (keyboardLanguage) {
                    "uk" -> "УКР"
                    "en" -> "ENG"
                    else -> "--"
                },
                color = Color.White,
            )
        }
            DropdownMenu(
                expanded = languageMenu,
                onDismissRequest = { languageMenu = false },
                offset = DpOffset(0.dp, 0.dp),
            ) {
                DropdownMenuItem(text = { Text("Українська") }, onClick = { onKeyboardLanguage("uk"); languageMenu = false })
                DropdownMenuItem(text = { Text("English") }, onClick = { onKeyboardLanguage("en"); languageMenu = false })
            }
        }
        IconButton(onClick = {}, modifier = Modifier.size(36.dp)) { Image(painterResource(R.drawable.taskbar_sound), "Звук", Modifier.size(24.dp)) }
        Text(clockText, color = Color.White, modifier = Modifier.padding(horizontal = 8.dp))
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable private fun BrowserScreen(
    repository: LearningFileRepository,
    downloadsFolderId: String?,
    downloads: List<FileNode>,
    onOpenDownloads: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf("home.local") }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var downloadError by remember { mutableStateOf<String?>(null) }
    var activeDownload by remember { mutableStateOf<BrowserDownloadProgress?>(null) }
    fun loadAddress(value: String) {
        val host = value.trim().lowercase().removePrefix("https://").removePrefix("http://").trimEnd('/')
        address = host
        val site = host.substringBefore('/')
        val page = when (site) {
            "home.local", "" -> "home.html"
            "school.local" -> "school.html"
            "wiki.local" -> "wiki.html"
            "weather.local" -> "weather.html"
            "search.local" -> "search.html"
            "gallery.local" -> "gallery.html"
            "nature.local" -> "nature.html"
            "tales.local" -> "tales.html"
            else -> null
        }
        if (page == null) webView?.loadDataWithBaseURL(null, "<html><body style='font-family:sans-serif;padding:32px'><h1>Сторінку не знайдено</h1><p>Адреса <b>$host</b> не існує в офлайн-браузері.</p></body></html>", "text/html", "UTF-8", null)
        else webView?.loadUrl("file:///android_asset/browser/$page")
    }
    fun beginBrowserDownload(fileName: String, saveFile: suspend () -> Unit) {
        if (activeDownload != null) {
            downloadError = "Дочекайтеся завершення поточного завантаження"
            return
        }
        downloadError = null
        val durationMs = 1200L + (fileName.hashCode().and(0x7fffffff) % 801)
        activeDownload = BrowserDownloadProgress(fileName, 0f)
        scope.launch {
            runCatching {
                repeat(20) { step ->
                    delay(durationMs / 20)
                    activeDownload = BrowserDownloadProgress(fileName, (step + 1) / 20f)
                }
                saveFile()
            }.onFailure { downloadError = "Не вдалося завантажити файл" }
            activeDownload = null
        }
    }
    fun downloadImage(assetName: String) {
        val folderId = downloadsFolderId ?: run {
            downloadError = "Папка «Завантаження» ще готується"
            return
        }
        val fileName = browserDownloadName(assetName) ?: return
        beginBrowserDownload(fileName) {
                val bytes = withContext(Dispatchers.IO) {
                    context.assets.open("browser/images/$assetName").use { it.readBytes() }
                }
                val name = nextBrowserDownloadName(fileName, repository.children(folderId))
                repository.createPaint(name, folderId, bytes)
        }
    }
    fun downloadTale(assetName: String) {
        val folderId = downloadsFolderId ?: run { downloadError = "Папка «Завантаження» ще готується"; return }
        beginBrowserDownload(assetName) {
                val bytes = withContext(Dispatchers.IO) {
                    context.assets.open("browser/$assetName").use { it.readBytes() }
                }
                val name = nextBrowserDownloadName(assetName, repository.children(folderId))
                repository.createText(name, folderId, bytes.toString(Charsets.UTF_8))
        }
    }
    BackHandler(enabled = webView?.canGoBack() == true) { webView?.goBack() }
    Column(Modifier.fillMaxSize().background(Color.White)) {
        WindowTitle("Браузер", onClose)
        Row(Modifier.fillMaxWidth().background(Color(0xFFE8E8E8)).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { webView?.goBack() }, enabled = webView?.canGoBack() == true) { Text("‹") }
            TextButton(onClick = { webView?.goForward() }, enabled = webView?.canGoForward() == true) { Text("›") }
            TextButton(onClick = { loadAddress(address) }) { Text("↻") }
            TextButton(onClick = { loadAddress("home.local") }) { Text("⌂") }
            OutlinedTextField(address, { address = it }, Modifier.weight(1f), singleLine = true,
                label = { Text("Адрес") }, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Go),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onGo = { loadAddress(address) }))
            var downloadsMenu by remember { mutableStateOf(false) }
            if (downloads.isNotEmpty() || activeDownload != null) {
                Box {
                    IconButton(
                        onClick = { downloadsMenu = !downloadsMenu },
                        modifier = Modifier.semantics { contentDescription = "Завантаження" },
                    ) { Text("⇩", style = MaterialTheme.typography.titleLarge) }
                    DropdownMenu(expanded = downloadsMenu, onDismissRequest = { downloadsMenu = false }) {
                        activeDownload?.let { pending ->
                            Column(Modifier.width(250.dp).padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Text("Завантажується: ${pending.name}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(6.dp))
                                DownloadProgressBar(pending.progress)
                                Text("${(pending.progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall, color = Color.DarkGray, modifier = Modifier.padding(top = 4.dp))
                            }
                            HorizontalDivider()
                        }
                        downloads.forEach { download ->
                            DropdownMenuItem(text = { Text(download.name) }, onClick = {
                                downloadsMenu = false
                                onOpenDownloads()
                            })
                        }
                    }
                }
            }
            var browserMenu by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { browserMenu = !browserMenu }) { Text("⋮", style = MaterialTheme.typography.titleLarge) }
                DropdownMenu(expanded = browserMenu, onDismissRequest = { browserMenu = false }) {
                    DropdownMenuItem(text = { Text("Нова вкладка") }, onClick = { browserMenu = false })
                    DropdownMenuItem(text = { Text("Історія") }, onClick = { browserMenu = false })
                    DropdownMenuItem(text = { Text("Завантаження") }, onClick = { browserMenu = false; onOpenDownloads() })
                    DropdownMenuItem(text = { Text("Налаштування") }, onClick = { browserMenu = false })
                }
            }
        }
        activeDownload?.let { pending ->
            Column(Modifier.fillMaxWidth().background(Color(0xFFF3F8FC)).padding(horizontal = 12.dp, vertical = 7.dp)) {
                Text("Завантаження: ${pending.name} — ${(pending.progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(5.dp))
                DownloadProgressBar(pending.progress)
            }
        }
        downloadError?.let { Text(it, color = Color(0xFFB00020), modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) }
        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = { context -> WebView(context).apply {
                settings.javaScriptEnabled = false
                settings.domStorageEnabled = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val target = request.url.toString()
                        return when {
                            target.startsWith("download://") -> {
                                val asset = target.removePrefix("download://")
                                if (asset.endsWith(".txt")) downloadTale(asset) else downloadImage(asset)
                                true
                            }
                            target.startsWith("browser://") -> {
                                loadAddress(target.removePrefix("browser://"))
                                true
                            }
                            else -> true
                        }
                    }
                }
                // Do not mutate Compose state while AndroidView is being measured. On some
                // older WebView implementations that could leave the address bar unlaid out
                // until the first navigation.
                loadUrl("file:///android_asset/browser/home.html")
            } },
            update = { view -> if (webView !== view) webView = view },
            onRelease = { view ->
                view.stopLoading()
                view.loadUrl("about:blank")
                view.clearHistory()
                view.destroy()
            },
        )
    }
}

private data class BrowserDownloadProgress(val name: String, val progress: Float)

@Composable
private fun DownloadProgressBar(progress: Float) {
    Box(Modifier.fillMaxWidth().height(5.dp).background(Color(0xFFCCD6DF))) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).fillMaxHeight().background(Color(0xFF1688D4)))
    }
}

private fun browserDownloadName(assetName: String): String? = when (assetName) {
    "nature-carpathians.jpg" -> "Українські Карпати.jpg"
    "nature-dnipro.jpg" -> "Дніпро.jpg"
    "nature-sunflowers.jpg" -> "Соняшникові поля.jpg"
    "image1.png" -> "Україна.png"
    "image2.png" -> "Україна єдина.png"
    "image3.png" -> "Все буде Україна.png"
    "image4.png" -> "Слава Україні.png"
    "image5.png" -> "Квіти.png"
    "image6.png" -> "Мультфільм.png"
    "image7.png" -> "Друзі.png"
    "image8.png" -> "Ведмедики.png"
    "image9.png" -> "Собака.png"
    "image10.png" -> "Коргі.png"
    else -> null
}

private fun nextBrowserDownloadName(original: String, existing: List<FileNode>): String {
    val extensionStart = original.lastIndexOf('.').coerceAtLeast(0)
    val stem = original.substring(0, extensionStart)
    val extension = original.substring(extensionStart)
    var number = 1
    var candidate = original
    while (existing.any { it.name.equals(candidate, ignoreCase = true) }) {
        candidate = "$stem ($number)$extension"
        number++
    }
    return candidate
}

@Composable private fun ExplorerScreen(
    repository: LearningFileRepository, sharedFolder: SharedFolderRepository, folderId: String, nodes: List<FileNode>,
    onFolder: (String) -> Unit, onText: (String) -> Unit, onWord: (String) -> Unit, onPaint: (String) -> Unit, onPhoto: (String) -> Unit, onMusic: (String) -> Unit,
    onDesktop: () -> Unit, onError: (String) -> Unit,
    clipboardReady: Boolean, onClipboardReady: (Boolean) -> Unit,
    onShowLoading: () -> Unit,
    showFileExtensions: Boolean,
    onSharedFolder: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var createKind by remember { mutableStateOf<NewItemKind?>(null) }
    var newName by remember { mutableStateOf("") }
    var selectedId by remember(folderId) { mutableStateOf<String?>(null) }
    var renameTarget by remember { mutableStateOf<FileNode?>(null) }
    var deleteTarget by remember { mutableStateOf<FileNode?>(null) }
    var backgroundMenuPosition by remember { mutableStateOf<Offset?>(null) }
    var pendingRevealId by remember { mutableStateOf<String?>(null) }
    val explorerScroll = rememberScrollState()
    val density = LocalDensity.current
    val focusRequester = remember { FocusRequester() }
    val current = nodes.firstOrNull { it.id == folderId }
    val children = nodes.filter { it.parentId == folderId && it.trashedAt == null }.sortedBy { it.name.lowercase() }
    val selected = children.firstOrNull { it.id == selectedId }
    fun openNode(node: FileNode) { when (node.kind) {
        FileKind.FOLDER -> onFolder(node.id)
        FileKind.TEXT -> if (node.name.endsWith(".docx", true)) onWord(node.id) else onText(node.id)
        FileKind.PAINT -> when {
            node.name.endsWith(".jpg", true) || node.name.endsWith(".jpeg", true) -> onPhoto(node.id)
            node.name.endsWith(".mp3", true) -> onMusic(node.id)
            else -> onPaint(node.id)
        }
    } }
    fun openSelected() { selected?.let(::openNode) }
    fun exportSelected() { selected?.let { node -> scope.launch {
        try {
            val bytes = if (node.kind == FileKind.TEXT) repository.readTextBytes(node.id) else repository.readPaint(node.id)
            val mime = when {
                node.name.endsWith(".docx", true) -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                node.name.endsWith(".txt", true) -> "text/plain"
                node.name.endsWith(".png", true) -> "image/png"
                node.name.endsWith(".bmp", true) -> "image/bmp"
                node.name.endsWith(".jpg", true) || node.name.endsWith(".jpeg", true) -> "image/jpeg"
                node.name.endsWith(".mp3", true) -> "audio/mpeg"
                else -> "application/octet-stream"
            }
            sharedFolder.exportFile(node.name, mime, bytes)
        } catch (failure: Exception) { onError(errorMessage(failure)) }
    } } }
    fun copySelected() { selected?.let { node -> scope.launch { try { repository.copy(node.id); onClipboardReady(true) } catch (failure: Exception) { onError(errorMessage(failure)) } } } }
    fun paste() { scope.launch { try { repository.paste(folderId); selectedId = null } catch (failure: Exception) { onError(errorMessage(failure)) } } }
    fun submitCreate(kind: NewItemKind) { if (newName.isBlank()) return else scope.launch { try {
        val created = when (kind) {
            NewItemKind.FOLDER -> repository.createFolder(newName, folderId)
            NewItemKind.TEXT -> repository.createText(newName, folderId)
            NewItemKind.PAINT -> repository.createPaint(newName, folderId, blankPaintPng())
            NewItemKind.WORD -> repository.createTextBytes("${newName.removeSuffix(".docx")}.docx", folderId, DocxFormat.write(""))
        }
        selectedId = created.id
        pendingRevealId = created.id
        createKind = null
    } catch (failure: Exception) { onError(errorMessage(failure)) } } }
    fun submitRename(target: FileNode) { if (newName.isBlank()) return else scope.launch { try {
        repository.rename(target.id, newName); renameTarget = null
    } catch (failure: Exception) { onError(errorMessage(failure)) } } }
    fun goBack() { current?.parentId?.let(onFolder) ?: onDesktop() }
    BackHandler { goBack() }
    LaunchedEffect(folderId) { focusRequester.requestFocus() }
    LaunchedEffect(children.map { it.id }, pendingRevealId) {
        val target = pendingRevealId ?: return@LaunchedEffect
        val index = children.indexOfFirst { it.id == target }
        if (index >= 0) {
            val rowHeight = with(density) { 45.dp.toPx() }
            explorerScroll.animateScrollTo((index * rowHeight).roundToInt())
            pendingRevealId = null
        }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFFF4F4F4)).focusRequester(focusRequester).focusable()
        .onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) false else when {
                event.isCtrlPressed && event.key == Key.C -> { copySelected(); true }
                event.isCtrlPressed && event.key == Key.V -> { if (clipboardReady) paste(); true }
                event.key == Key.F2 && selected != null -> { renameTarget = selected; newName = displayName(selected, showFileExtensions); true }
                event.key == Key.Delete && selected != null -> { deleteTarget = selected; true }
                event.key == Key.Enter && selected != null -> { openSelected(); true }
                else -> false
            }
        }) {
        WindowTitle(if (folderId == FileOperations.ROOT_ID) stringResource(R.string.my_files) else current?.name.orEmpty(), onDesktop)
        Row(Modifier.fillMaxWidth().background(Color.White).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = ::goBack) { Text("← ${stringResource(R.string.back)}") }
            TextButton(onClick = ::openSelected, enabled = selected != null) { Text(stringResource(R.string.open)) }
            TextButton(onClick = ::exportSelected, enabled = selected != null && sharedFolder.hasAccess()) { Text("Експортувати") }
            TextButton(onClick = ::copySelected, enabled = selected != null) { Text(stringResource(R.string.copy)) }
            TextButton(onClick = ::paste, enabled = clipboardReady) { Text(stringResource(R.string.paste)) }
            TextButton(onClick = { selected?.let { renameTarget = it; newName = displayName(it, showFileExtensions) } }, enabled = selected != null) { Text(stringResource(R.string.rename)) }
            TextButton(onClick = { selected?.let { deleteTarget = it } }, enabled = selected != null) { Text(stringResource(R.string.delete)) }
            TextButton(onClick = onSharedFolder) { Text("Спільні файли Android") }
            Spacer(Modifier.weight(1f))
            IconButton(
                onClick = { createKind = NewItemKind.FOLDER; newName = "" },
                modifier = Modifier.size(52.dp),
            ) {
                Box(Modifier.fillMaxSize()) {
                    Image(painterResource(R.drawable.folder_icon), stringResource(R.string.new_folder), Modifier.fillMaxSize().padding(4.dp))
                    Text("+", color = Color.Gray, style = MaterialTheme.typography.titleLarge, modifier = Modifier.align(Alignment.Center))
                }
            }
            IconButton(
                onClick = { createKind = NewItemKind.TEXT; newName = "" },
                modifier = Modifier.size(52.dp),
            ) {
                Box(Modifier.fillMaxSize()) {
                    Image(painterResource(R.drawable.text_icon), stringResource(R.string.new_text_document), Modifier.fillMaxSize().padding(4.dp))
                    Text("+", color = Color.Gray, style = MaterialTheme.typography.titleLarge, modifier = Modifier.align(Alignment.Center))
                }
            }
        }
        Box(
            Modifier
                .fillMaxWidth()
                .weight(1f)
                .onLongPressContext { position ->
                    onShowLoading()
                    selectedId = null
                    backgroundMenuPosition = position
                }
                .onSecondaryClick { position ->
                    onShowLoading()
                    selectedId = null
                    backgroundMenuPosition = position
                }
        ) {
            Column(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).verticalScroll(explorerScroll)) {
                FileHeader()

                if (children.isEmpty()) {
                    Text(
                        stringResource(R.string.folder_empty),
                        Modifier.padding(24.dp),
                        color = Color.DarkGray,
                    )
                }

                children.forEach { node ->
                    FileRow(
                        node = node,
                        showFileExtensions = showFileExtensions,
                        selected = node.id == selectedId,
                        select = { selectedId = node.id },
                        open = {
                            selectedId = node.id
                            openNode(node)
                        },
                        openWithPaint = if (node.name.endsWith(".jpg", true) || node.name.endsWith(".jpeg", true)) {
                            { selectedId = node.id; onPaint(node.id) }
                        } else null,
                        copy = {
                            selectedId = node.id
                            scope.launch {
                                try {
                                    repository.copy(node.id)
                                    onClipboardReady(true)
                                } catch (failure: Exception) {
                                    onError(errorMessage(failure))
                                }
                            }
                        },
                        rename = {
                            selectedId = node.id
                            renameTarget = node
                            newName = displayName(node, showFileExtensions)
                        },
                        delete = {
                            selectedId = node.id
                            deleteTarget = node
                        },
                        onShowLoading = onShowLoading,
                    )
                }
            }
            
            backgroundMenuPosition?.let { position ->
                Box(
                    Modifier
                        .offset {
                            IntOffset(
                                position.x.roundToInt(),
                                position.y.roundToInt(),
                            )
                        }
                        .size(1.dp)
                ) {
                    EmptySpaceContextMenu(onDismiss = { backgroundMenuPosition = null }) { kind ->
                        backgroundMenuPosition = null
                        createKind = kind
                        newName = ""
                    }
                }
            }
            VerticalScrollIndicator(explorerScroll, Modifier.align(Alignment.CenterEnd))
        }
    }
    createKind?.let { kind -> AlertDialog(
        modifier = Modifier.dialogKeys(newName.isNotBlank(), { submitCreate(kind) }, { createKind = null }),
        onDismissRequest = { createKind = null },
        title = { Text(when (kind) {
            NewItemKind.FOLDER -> stringResource(R.string.new_folder)
            NewItemKind.TEXT -> stringResource(R.string.new_text_document)
            NewItemKind.PAINT -> stringResource(R.string.new_bitmap_image)
            NewItemKind.WORD -> "Документ Word"
        }) },
        text = { OutlinedTextField(newName, { newName = it }, singleLine = true, label = { Text(stringResource(R.string.name)) }) },
        confirmButton = { TextButton(enabled = newName.isNotBlank(), onClick = { submitCreate(kind) }) { Text(stringResource(R.string.create)) } },
        dismissButton = { TextButton(onClick = { createKind = null }) { Text(stringResource(R.string.cancel)) } }) }
    renameTarget?.let { target -> AlertDialog(
        modifier = Modifier.dialogKeys(newName.isNotBlank(), { submitRename(target) }, { renameTarget = null }),
        onDismissRequest = { renameTarget = null },
        title = { Text(stringResource(R.string.rename)) },
        text = { OutlinedTextField(newName, { newName = it }, singleLine = true, label = { Text(stringResource(R.string.name)) }) },
        confirmButton = { TextButton(enabled = newName.isNotBlank(), onClick = { submitRename(target) }) { Text(stringResource(R.string.rename)) } },
        dismissButton = { TextButton(onClick = { renameTarget = null }) { Text(stringResource(R.string.cancel)) } }) }
    deleteTarget?.let { target -> AlertDialog(onDismissRequest = { deleteTarget = null },
        title = { Text(stringResource(R.string.delete)) }, text = { Text(stringResource(R.string.delete_question, displayName(target, showFileExtensions))) },
        confirmButton = { TextButton(onClick = { scope.launch { try {
            repository.moveToTrash(target.id); selectedId = null; deleteTarget = null
        } catch (failure: Exception) { onError(errorMessage(failure)) } } }) { Text(stringResource(R.string.delete)) } },
        dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text(stringResource(R.string.cancel)) } }) }
}

@Composable private fun SharedFolderScreen(
    learningRepository: LearningFileRepository,
    repository: SharedFolderRepository,
    refreshToken: Int,
    onPickFolder: () -> Unit,
    onBack: () -> Unit,
    onError: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val entries = remember(refreshToken, repository.treeUri) { runCatching { repository.list() }.getOrDefault(emptyList()) }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().background(Color(0xFFF4F4F4))) {
        WindowTitle("Спільні файли Android", onBack)
        Row(Modifier.fillMaxWidth().background(Color.White).padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Назад") }
            TextButton(onClick = onPickFolder) { Text(if (repository.treeUri == null) "Вибрати папку" else "Змінити папку") }
        }
        if (repository.treeUri == null) {
            Text("Виберіть папку Android для перегляду файлів.", modifier = Modifier.padding(16.dp))
        } else if (!repository.hasAccess()) {
            Text("Доступ до папки втрачено. Виберіть її знову.", modifier = Modifier.padding(16.dp))
        } else if (entries.isEmpty()) {
            Text("Папка порожня", modifier = Modifier.padding(16.dp))
        } else {
            Column(Modifier.padding(12.dp)) {
                entries.forEach { entry ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${if (entry.isDirectory) "📁" else "📄"} ${entry.name}", modifier = Modifier.weight(1f))
                        if (!entry.isDirectory && entry.name.substringAfterLast('.', "").lowercase() in setOf("txt", "png", "jpg", "jpeg", "docx")) {
                            TextButton(onClick = { scope.launch {
                                try {
                                    val bytes = repository.readFile(entry.uri)
                                    when (entry.name.substringAfterLast('.', "").lowercase()) {
                                        "txt", "docx" -> learningRepository.createTextBytes(entry.name, FileOperations.ROOT_ID, bytes)
                                        else -> learningRepository.createPaint(entry.name, FileOperations.ROOT_ID, bytes)
                                    }
                                } catch (failure: Exception) { onError(errorMessage(failure)) }
                            } }) { Text("Імпортувати") }
                        }
                    }
                }
            }
        }
    }
}

@Composable private fun FileHeader() = Row(Modifier.width(760.dp).background(Color(0xFFE5E5E5)).padding(vertical = 9.dp)) {
    Header(stringResource(R.string.name), 300); Header(stringResource(R.string.modified), 180)
    Header(stringResource(R.string.type), 160); Header(stringResource(R.string.size), 100)
}
@Composable private fun RowScope.Header(text: String, width: Int) = Text(text, Modifier.width(width.dp).padding(horizontal = 12.dp), fontWeight = FontWeight.SemiBold)

@OptIn(ExperimentalFoundationApi::class)
@Composable private fun FileRow(
    node: FileNode, showFileExtensions: Boolean, selected: Boolean, select: () -> Unit, open: () -> Unit,
    openWithPaint: (() -> Unit)? = null, copy: () -> Unit, rename: () -> Unit, delete: () -> Unit, onShowLoading: () -> Unit,
) {
    val type = when {
        node.name.endsWith(".mp3", true) -> "Музичний файл"
        node.kind == FileKind.FOLDER -> stringResource(R.string.file_folder)
        node.kind == FileKind.TEXT -> stringResource(R.string.text_document)
        else -> stringResource(R.string.paint_image)
    }
    var menuPosition by remember { mutableStateOf<Offset?>(null) }
    Box(
        Modifier
            .width(760.dp)
            .onSecondaryClick(PointerEventPass.Initial) { position ->
                onShowLoading()
                select()
                menuPosition = position
            }
    ) {
        Row(
            Modifier
                .width(760.dp)
                .background(if (selected) Color(0xFFCDE8FF) else Color.Transparent)
                .combinedClickable(
                    onClick = select,
                    onDoubleClick = open,
                    onLongClick = { onShowLoading(); select(); menuPosition = Offset(8f, 8f) },
                )
                .padding(vertical = 10.dp)
                .semantics { contentDescription = displayName(node, showFileExtensions) }
        ) {
            Row(Modifier.width(300.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(fileIcon(node)), null, Modifier.size(26.dp))
                Spacer(Modifier.width(8.dp))
                Text(displayName(node, showFileExtensions), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(node.modifiedAt)),
                Modifier.width(180.dp).padding(horizontal = 12.dp),
                maxLines = 1,
            )
            Text(type, Modifier.width(160.dp).padding(horizontal = 12.dp), maxLines = 1)
            Text(
                if (node.kind == FileKind.FOLDER) "" else "${node.sizeBytes} B",
                Modifier.width(100.dp).padding(horizontal = 12.dp),
                maxLines = 1,
            )
        }
        menuPosition?.let { position -> Box(
            Modifier.offset { IntOffset(position.x.roundToInt(), position.y.roundToInt()) }.size(1.dp)
        ) {
            DropdownMenu(expanded = true, onDismissRequest = { menuPosition = null }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.open)) }, onClick = { menuPosition = null; open() })
                openWithPaint?.let { paint -> DropdownMenuItem(text = { Text("Відкрити за допомогою Paint") }, onClick = { menuPosition = null; paint() }) }
                DropdownMenuItem(text = { Text(stringResource(R.string.copy)) }, onClick = { menuPosition = null; copy() })
                DropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, onClick = { menuPosition = null; rename() })
                DropdownMenuItem(text = { Text(stringResource(R.string.delete)) }, onClick = { menuPosition = null; delete() })
            }
        }
    }
    }
    HorizontalDivider(color = Color(0xFFE8E8E8))
}

@Composable private fun TrashScreen(
    repository: LearningFileRepository, nodes: List<FileNode>, onDesktop: () -> Unit, onError: (String) -> Unit,
    showFileExtensions: Boolean,
) {
    val scope = rememberCoroutineScope()
    val deleted = nodes.filter { it.trashedAt != null }.sortedByDescending { it.trashedAt }
    var permanentTarget by remember { mutableStateOf<FileNode?>(null) }
    var confirmEmpty by remember { mutableStateOf(false) }
    val trashScroll = rememberScrollState()
    BackHandler(onBack = onDesktop)
    Column(Modifier.fillMaxSize().background(Color(0xFFF4F4F4))) {
        WindowTitle(stringResource(R.string.recycle_bin), onDesktop)
        Row(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 8.dp)) {
            TextButton(onClick = { confirmEmpty = true }, enabled = deleted.isNotEmpty()) {
                Text(stringResource(R.string.empty_recycle_bin))
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f)) {
            if (deleted.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(stringResource(R.string.recycle_bin_empty)) }
            } else Column(Modifier.fillMaxWidth().verticalScroll(trashScroll)) {
                deleted.forEach { node ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Image(painterResource(fileIcon(node)), null, Modifier.size(28.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(displayName(node, showFileExtensions), Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        TextButton(onClick = { scope.launch { try { repository.restore(node.id) } catch (failure: Exception) { onError(errorMessage(failure)) } } }) {
                            Text(stringResource(R.string.restore))
                        }
                        TextButton(onClick = { permanentTarget = node }) { Text(stringResource(R.string.delete_permanently)) }
                    }
                    HorizontalDivider(color = Color(0xFFE0E0E0))
                }
            }
            VerticalScrollIndicator(trashScroll, Modifier.align(Alignment.CenterEnd))
        }
    }
    permanentTarget?.let { target -> AlertDialog(
        onDismissRequest = { permanentTarget = null },
        title = { Text(stringResource(R.string.delete_permanently)) },
        text = { Text(stringResource(R.string.delete_permanently_question, displayName(target, showFileExtensions))) },
        confirmButton = { TextButton(onClick = { scope.launch { try {
            repository.deletePermanently(target.id); permanentTarget = null
        } catch (failure: Exception) { onError(errorMessage(failure)) } } }) { Text(stringResource(R.string.delete_permanently)) } },
        dismissButton = { TextButton(onClick = { permanentTarget = null }) { Text(stringResource(R.string.cancel)) } },
    ) }
    if (confirmEmpty) AlertDialog(
        onDismissRequest = { confirmEmpty = false },
        title = { Text(stringResource(R.string.empty_recycle_bin)) },
        text = { Text(stringResource(R.string.empty_recycle_bin_question)) },
        confirmButton = { TextButton(onClick = { scope.launch { try {
            repository.emptyTrash(); confirmEmpty = false
        } catch (failure: Exception) { onError(errorMessage(failure)) } } }) { Text(stringResource(R.string.empty_recycle_bin)) } },
        dismissButton = { TextButton(onClick = { confirmEmpty = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable private fun WordEditorScreen(repository: LearningFileRepository, file: FileNode?, nodes: Collection<FileNode>, onHome: () -> Unit, onClose: () -> Unit, onError: (String) -> Unit, showFileExtensions: Boolean) {
    val scope = rememberCoroutineScope()
    var currentFileId by remember(file?.id) { mutableStateOf(file?.id) }
    var currentName by remember(file?.id) { mutableStateOf(file?.name ?: "Новий документ.docx") }
    var text by remember(file?.id) { mutableStateOf("") }
    var styledText by remember(file?.id) { mutableStateOf<CharSequence>("") }
    var originalDocxBytes by remember(file?.id) { mutableStateOf<ByteArray?>(null) }
    var originalDocxText by remember(file?.id) { mutableStateOf<String?>(null) }
    var loaded by remember(file?.id) { mutableStateOf(file == null) }
    var saved by remember(file?.id) { mutableStateOf("") }
    var textHistory by remember(file?.id) { mutableStateOf(listOf("")) }
    var historyIndex by remember(file?.id) { mutableIntStateOf(0) }
    var font by remember { mutableStateOf("Calibri") }
    var size by remember { mutableStateOf("11") }
    var bold by remember { mutableStateOf(false) }
    var italic by remember { mutableStateOf(false) }
    var underline by remember { mutableStateOf(false) }
    var alignment by remember { mutableStateOf(TextAlign.Left) }
    var activeEditor by remember { mutableStateOf<EditText?>(null) }
    var textColorMenu by remember { mutableStateOf(false) }
    var justifyText by remember { mutableStateOf(false) }
    var wordTab by remember(file?.id) { mutableStateOf("Основне") }
    LaunchedEffect(file?.id) { if (file != null) runCatching {
        val bytes = repository.readTextBytes(file.id)
        bytes to DocxFormat.read(bytes)
    }.onSuccess { (bytes, content) ->
        val contentText = content.toString()
        originalDocxBytes = bytes; styledText = content; text = contentText; originalDocxText = contentText; saved = contentText
        textHistory = listOf(contentText); historyIndex = 0; loaded = true
    }.onFailure { onError(errorMessage(it)); onClose() } }
    var closeRequested by remember { mutableStateOf(false) }
    var saveRequested by remember { mutableStateOf(false) }
    var closeAfterSave by remember { mutableStateOf(false) }
    var saveName by remember(file?.id) { mutableStateOf(wordDocumentBaseName(currentName)) }
    var saveFolderId by remember(file?.id) { mutableStateOf(FileOperations.ROOT_ID) }
    val liveFolders = nodes.filter { it.kind == FileKind.FOLDER && it.trashedAt == null }
    fun requestSave(closeAfter: Boolean = false) {
        val currentFolder = currentFileId?.let { id -> nodes.firstOrNull { it.id == id }?.parentId }
        val documentsFolder = liveFolders.firstOrNull { it.parentId == FileOperations.ROOT_ID && it.name == "Документи" }?.id
        saveFolderId = currentFolder ?: documentsFolder ?: FileOperations.ROOT_ID
        saveName = wordDocumentBaseName(currentName)
        closeAfterSave = closeAfter
        saveRequested = true
    }
    fun saveToSelectedFolder() {
        if (saveName.isBlank()) return
        scope.launch { runCatching {
            val targetName = "${wordDocumentBaseName(saveName)}.docx"
            val existingId = currentFileId
            val savedNode = if (existingId == null) {
                repository.createTextBytes(targetName, saveFolderId, DocxFormat.write(activeEditor?.text ?: text))
            } else {
                repository.move(existingId, saveFolderId, targetName)
                val bytes = if (originalDocxBytes != null && text == originalDocxText) originalDocxBytes!! else DocxFormat.write(activeEditor?.text ?: text)
                repository.writeTextBytes(existingId, bytes)
            }
            currentFileId = savedNode.id
            currentName = savedNode.name
            saved = text
            saveRequested = false
            if (closeAfterSave) onClose()
        }.onFailure { onError(errorMessage(it)) } }
    }
    fun requestClose() { if (text != saved) closeRequested = true else onClose() }
    fun recordTextChange(updatedText: String) {
        text = updatedText
        if (textHistory.getOrNull(historyIndex) == updatedText) return
        textHistory = textHistory.take(historyIndex + 1) + updatedText
        historyIndex = textHistory.lastIndex
    }
    fun undo() {
        if (historyIndex == 0) return
        historyIndex--
        text = textHistory[historyIndex]
    }
    fun redo() {
        if (historyIndex >= textHistory.lastIndex) return
        historyIndex++
        text = textHistory[historyIndex]
    }
    BackHandler(onBack = ::requestClose)
    Column(Modifier.fillMaxSize().background(Color(0xFFE7E6E6))) {
        Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).background(Color(0xFF2F5597)).height(38.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("W", color = Color(0xFF2F5597), fontWeight = FontWeight.Bold, modifier = Modifier.background(Color.White).padding(horizontal = 7.dp, vertical = 3.dp).padding(start = 1.dp))
            IconButton(onClick = ::undo, enabled = historyIndex > 0, modifier = Modifier.size(38.dp)) {
                Text("↶", color = if (historyIndex > 0) Color.White else Color(0xFF9EB7D8), style = MaterialTheme.typography.titleLarge)
            }
            IconButton(onClick = ::redo, enabled = historyIndex < textHistory.lastIndex, modifier = Modifier.size(38.dp)) {
                Text("↷", color = if (historyIndex < textHistory.lastIndex) Color.White else Color(0xFF9EB7D8), style = MaterialTheme.typography.titleLarge)
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = ::requestClose) { Text("✕", color = Color.White, style = MaterialTheme.typography.titleLarge) }
        }
        Row(Modifier.fillMaxWidth().background(Color(0xFF2F5597)).height(42.dp), verticalAlignment = Alignment.CenterVertically) {
            if (wordTab == "Файл") {
                IconButton(onClick = { wordTab = "Основне" }) {
                    Text("←", color = Color.White, style = MaterialTheme.typography.headlineSmall)
                }
            }
            listOf("Файл", "Основне", "Вставлення", "Конструктор", "Макет").forEach { tab ->
                Text(tab, modifier = Modifier.clickable { wordTab = tab }.background(if (wordTab == tab) Color.White else Color.Transparent).padding(horizontal = 16.dp, vertical = 11.dp), style = MaterialTheme.typography.labelLarge.copy(color = if (wordTab == tab) Color(0xFF234A87) else Color.White))
            }
        }
        Row(Modifier.fillMaxWidth().background(Color.White).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { requestSave() }, enabled = loaded) { Text("Зберегти") }
            TextButton(onClick = { activeEditor?.let { applySpanToSelection(it, StyleSpan(Typeface.BOLD)) } }) { Text("Ж", fontWeight = FontWeight.Bold) }
            TextButton(onClick = { activeEditor?.let { applySpanToSelection(it, StyleSpan(Typeface.ITALIC)) } }) { Text("К", fontStyle = androidx.compose.ui.text.font.FontStyle.Italic) }
            TextButton(onClick = { activeEditor?.let { toggleUnderlineSelection(it) } }) { Text("П", textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline) }
            DropdownMenuBox(font, listOf("Times New Roman", "Courier New", "Calibri")) { font = it; activeEditor?.let { editor -> applyFontToSelection(editor, it) } }
            DropdownMenuBox(size, listOf("10", "11", "12", "14", "16", "18", "24")) { size = it; activeEditor?.let { editor -> applySizeToSelection(editor, it.toInt()) } }
            Box {
                TextButton(onClick = { textColorMenu = true }) { Text("A", color = Color.Red) }
                DropdownMenu(textColorMenu, { textColorMenu = false }) {
                    listOf(Color.Black, Color.Red, Color(0xFF1976D2), Color(0xFF2E7D32), Color(0xFF7B1FA2)).forEach { color ->
                        DropdownMenuItem(text = { Text("Колір", color = color) }, onClick = { activeEditor?.let { editor -> applyColorToSelection(editor, color.toArgb()) }; textColorMenu = false })
                    }
                }
            }
            IconButton(onClick = { activeEditor?.let { applyAlignmentToParagraph(it, android.text.Layout.Alignment.ALIGN_NORMAL) } }, modifier = Modifier.background(Color.Transparent)) { Icon(painterResource(R.drawable.word_align_left), "За лівим краєм", tint = Color.Unspecified) }
            IconButton(onClick = { activeEditor?.let { applyAlignmentToParagraph(it, android.text.Layout.Alignment.ALIGN_CENTER) } }, modifier = Modifier.background(Color.Transparent)) { Icon(painterResource(R.drawable.word_align_center), "По центру", tint = Color.Unspecified) }
            IconButton(onClick = { activeEditor?.let { applyAlignmentToParagraph(it, android.text.Layout.Alignment.ALIGN_OPPOSITE) } }, modifier = Modifier.background(Color.Transparent)) { Icon(painterResource(R.drawable.word_align_right), "За правим краєм", tint = Color.Unspecified) }
            IconButton(onClick = { justifyText = true; activeEditor?.let { applyJustifyToParagraph(it) } }, modifier = Modifier.background(if (justifyText) Color(0xFFD9EAF7) else Color.Transparent)) { Icon(painterResource(R.drawable.word_align_justify), "За шириною", tint = Color.Unspecified) }
        }
        val pageChunks = text.split('\n').chunked(35).ifEmpty { listOf(listOf("")) }
        val pageCount = pageChunks.size
        Box(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()), contentAlignment = Alignment.TopCenter) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("1–$pageCount", color = Color.Gray, modifier = Modifier.padding(4.dp))
                pageChunks.forEachIndexed { pageIndex, pageLines ->
                    val pageText = pageLines.joinToString("\n")
                    Surface(Modifier.width(794.dp).height(1123.dp), color = Color.White, shadowElevation = 2.dp, border = BorderStroke(1.dp, Color(0xFFD8D8D8))) {
                        if (loaded) RichTextEditor(
                            value = pageText,
                            styledValue = if (pageIndex == 0 && styledText.length == pageText.length) styledText else null,
                            onValueChange = { updated ->
                                val allLines = pageChunks.flatMap { it }.toMutableList()
                                val start = pageIndex * 35
                                repeat(pageLines.size) { if (start < allLines.size) allLines.removeAt(start) }
                                allLines.addAll(start, updated.split('\n'))
                                recordTextChange(allLines.joinToString("\n"))
                            },
                            modifier = Modifier.fillMaxSize().padding(66.dp, 70.dp),
                            onEditorReady = { activeEditor = it },
                            onSelectionStyleChanged = { style ->
                                size = style.size.toString()
                                bold = style.bold
                                italic = style.italic
                                underline = style.underline
                            },
                            fontFamily = font,
                            fontSize = size.toInt(),
                            bold = bold,
                            italic = italic,
                            underline = underline,
                            textGravity = Gravity.TOP or Gravity.START,
                            justify = justifyText,
                        )
                    }
                    if (pageIndex < pageChunks.lastIndex) Spacer(Modifier.height(12.dp))
                }
            }
        }
        Row(Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Сторінка 1 з $pageCount", Modifier.weight(1f)); Text("Слів: ${text.trim().split(Regex("\\s+")).count { it.isNotBlank() }}"); Text("− 100% +", Modifier.padding(start = 24.dp))
        }
    }
    if (closeRequested) AlertDialog(
        onDismissRequest = { closeRequested = false },
        title = { Text("Зберегти зміни?") },
        text = { Text("Документ було змінено. Зберегти його перед виходом?") },
        confirmButton = { TextButton(onClick = { closeRequested = false; requestSave(closeAfter = true) }) { Text("Зберегти") } },
        dismissButton = { Row { TextButton(onClick = { closeRequested = false; onClose() }) { Text("Не зберігати") }; TextButton(onClick = { closeRequested = false }) { Text("Скасувати") } } },
    )
    if (saveRequested) {
        val selectedFolder = liveFolders.firstOrNull { it.id == saveFolderId }
        val parentFolder = selectedFolder?.parentId
        val folderChildren = nodes.filter { it.parentId == saveFolderId && it.trashedAt == null }
            .sortedWith(compareBy<FileNode> { it.kind != FileKind.FOLDER }.thenBy { it.name.lowercase() })
        AlertDialog(
            onDismissRequest = { saveRequested = false },
            title = { Text("Зберегти документ") },
            text = {
                Column(Modifier.fillMaxWidth()) {
                    Text("Папка: ${if (saveFolderId == FileOperations.ROOT_ID) "Мої файли" else selectedFolder?.name.orEmpty()}", fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { saveFolderId = FileOperations.ROOT_ID }) { Text("⌂ Мої файли") }
                        TextButton(onClick = { parentFolder?.let { saveFolderId = it } }, enabled = parentFolder != null) { Text("↑ Вгору") }
                    }
                    Surface(Modifier.fillMaxWidth().heightIn(max = 180.dp), border = BorderStroke(1.dp, Color(0xFFB0B0B0))) {
                        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
                            if (folderChildren.isEmpty()) Text("Папка порожня", color = Color.Gray, modifier = Modifier.padding(12.dp))
                            folderChildren.forEach { child ->
                                if (child.kind == FileKind.FOLDER) {
                                    TextButton(onClick = { saveFolderId = child.id }, modifier = Modifier.fillMaxWidth()) {
                                        Text("📁 ${child.name}", modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Start)
                                    }
                                } else {
                                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Image(painterResource(fileIcon(child)), null, Modifier.size(20.dp))
                                        Text(child.name, Modifier.padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                    OutlinedTextField(saveName, { saveName = wordDocumentBaseName(it) }, Modifier.fillMaxWidth().padding(top = 12.dp), singleLine = true, label = { Text("Ім'я файлу") })
                }
            },
            confirmButton = { TextButton(onClick = ::saveToSelectedFolder, enabled = saveName.isNotBlank()) { Text("Зберегти") } },
            dismissButton = { TextButton(onClick = { saveRequested = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private fun wordDocumentBaseName(name: String): String =
    if (name.endsWith(".docx", ignoreCase = true)) name.dropLast(5) else name

@Composable private fun DropdownMenuBox(value: String, options: List<String>, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box { TextButton(onClick = { expanded = true }) { Text(value) }; DropdownMenu(expanded, { expanded = false }) { options.forEach { option -> DropdownMenuItem({ Text(option) }, { onSelect(option); expanded = false }) } } }
}

@Composable private fun WordHomeScreen(nodes: List<FileNode>, onNew: () -> Unit, onOpen: (String) -> Unit) {
    val documents = nodes.filter { it.kind == FileKind.TEXT && it.name.endsWith(".docx", true) && it.trashedAt == null }.sortedByDescending { it.modifiedAt }
    Row(Modifier.fillMaxSize().background(Color.White)) {
        Column(Modifier.width(175.dp).fillMaxHeight().background(Color(0xFF2F5597))) {
            Text("Word", color = Color.White, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(28.dp, 30.dp))
            Text("□\nСтворити", color = Color.White, modifier = Modifier.fillMaxWidth().padding(24.dp, 12.dp).padding(16.dp))
            Text("▱\nВідкрити", color = Color.White, modifier = Modifier.fillMaxWidth().padding(24.dp, 12.dp).padding(16.dp))
            Text("↓\nЗберегти", color = Color.White, modifier = Modifier.fillMaxWidth().padding(24.dp, 12.dp).padding(16.dp))
            Text("⇩\nЗберегти як", color = Color.White, modifier = Modifier.fillMaxWidth().padding(24.dp, 12.dp).padding(16.dp))
            Spacer(Modifier.weight(1f))
            Text("Параметри", color = Color.White, modifier = Modifier.padding(24.dp))
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(34.dp)) {
            Text("Доброго дня!", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
            Text("Створити", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 30.dp, bottom = 16.dp))
            Card(onClick = onNew, modifier = Modifier.size(225.dp, 180.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFE0E0E0))) {
                Column(Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Box(Modifier.size(72.dp, 92.dp).background(Color.White))
                    Text("Новий документ", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 12.dp))
                }
            }
            Text("Останні", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 36.dp, bottom = 10.dp))
            documents.take(8).forEach { document ->
                Row(Modifier.fillMaxWidth().clickable { onOpen(document.id) }.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.start_word), "Word", Modifier.size(34.dp))
                    Column(Modifier.padding(start = 14.dp)) {
                        Text(displayFileName(document.name, FileKind.TEXT, false), style = MaterialTheme.typography.bodyLarge)
                        Text("Документи", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable private fun MusicScreen(repository: LearningFileRepository, file: FileNode?, onClose: () -> Unit) {
    val context = LocalContext.current
    var player by remember(file?.id) { mutableStateOf<MediaPlayer?>(null) }
    var duration by remember(file?.id) { mutableIntStateOf(1) }
    var position by remember(file?.id) { mutableIntStateOf(0) }
    var playing by remember(file?.id) { mutableStateOf(false) }
    var volume by remember(file?.id) { mutableFloatStateOf(1f) }
    var volumeMenuExpanded by remember(file?.id) { mutableStateOf(false) }
    var prepared by remember(file?.id) { mutableStateOf(false) }
    var playbackError by remember(file?.id) { mutableStateOf(false) }
    LaunchedEffect(file?.id) {
        if (file != null) {
            val audioFile = File(context.cacheDir, "learning-${file.id}.mp3")
            withContext(Dispatchers.IO) { audioFile.writeBytes(repository.readPaint(file.id)) }
            player = MediaPlayer().apply {
                setAudioAttributes(android.media.AudioAttributes.Builder().setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).setUsage(android.media.AudioAttributes.USAGE_MEDIA).build())
                setVolume(volume, volume)
                setOnPreparedListener { media -> duration = media.duration.coerceAtLeast(1); prepared = true }
                setOnCompletionListener { playing = false; position = 0 }
                setOnErrorListener { _, _, _ -> playbackError = true; prepared = false; true }
                runCatching { setDataSource(audioFile.absolutePath); prepareAsync() }.onFailure { playbackError = true }
            }
        }
    }
    LaunchedEffect(player, playing) {
        while (playing) { position = player?.currentPosition ?: 0; delay(250) }
    }
    val currentPlayer = player
    DisposableEffect(currentPlayer) { onDispose { currentPlayer?.release() } }
    BackHandler(onBack = onClose)
    Column(Modifier.fillMaxSize().background(Color(0xFFF4F4F4))) {
        WindowTitle("Музика", onClose)
        Column(Modifier.fillMaxWidth().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Image(painterResource(R.drawable.music_icon), "Музика", Modifier.size(96.dp))
            Text(file?.name ?: "Музичний файл", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(16.dp))
            if (playbackError) Text("Не вдалося підготувати аудіо", color = Color(0xFFB00020))
            Slider(value = position.toFloat(), onValueChange = { value -> position = value.toInt(); player?.let { runCatching { it.seekTo(position) } } }, valueRange = 0f..duration.coerceAtLeast(1).toFloat())
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box {
                    IconButton(onClick = { volumeMenuExpanded = true }) {
                        Icon(painterResource(R.drawable.ic_volume), contentDescription = "Гучність")
                    }
                    DropdownMenu(expanded = volumeMenuExpanded, onDismissRequest = { volumeMenuExpanded = false }) {
                        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Slider(
                                value = volume * 100f,
                                onValueChange = { value ->
                                    volume = value.roundToInt().coerceIn(0, 100) / 100f
                                    player?.setVolume(volume, volume)
                                },
                                valueRange = 0f..100f,
                                modifier = Modifier.width(160.dp),
                            )
                            Text("${(volume * 100).roundToInt()}", modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
                Button(onClick = {
                    player?.let { media ->
                        runCatching {
                            if (media.isPlaying) media.pause() else media.start()
                        }.onSuccess { playing = media.isPlaying }
                    }
                }, enabled = prepared) {
                    Text(if (playing) "Ⅱ Pause" else "▶ Play")
                }
            }
        }
    }
}

@Composable private fun PhotoScreen(repository: LearningFileRepository, file: FileNode?, onClose: () -> Unit) {
    var bitmap by remember(file?.id) { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(file?.id) {
        if (file != null) {
            val bytes = repository.readPaint(file.id)
            bitmap = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
        }
    }
    val bitmapToDispose = bitmap
    DisposableEffect(bitmapToDispose) { onDispose { bitmapToDispose?.recycle() } }
    BackHandler(onBack = onClose)
    Column(Modifier.fillMaxSize().background(Color(0xFF202020))) {
        WindowTitle(file?.name ?: "Фото", onClose)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            bitmap?.let { image ->
                Image(image.asImageBitmap(), file?.name ?: "Фото", Modifier.fillMaxSize().padding(16.dp), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
            } ?: CircularProgressIndicator(color = Color.White)
        }
    }
}

@Composable private fun NotepadScreen(
    repository: LearningFileRepository, file: FileNode?, nodes: Collection<FileNode>,
    onClose: () -> Unit, onError: (String) -> Unit,
    keyboardLanguage: String, onKeyboardLanguage: (String) -> Unit,
    showFileExtensions: Boolean, applicationName: String = "Блокнот",
) {
    val scope = rememberCoroutineScope()
    var currentFileId by remember(file?.id) { mutableStateOf(file?.id) }
    var currentName by remember(file?.id) { mutableStateOf(file?.name ?: "Новий текстовий документ.txt") }
    var text by remember(file?.id) { mutableStateOf("") }; var saved by remember(file?.id) { mutableStateOf("") }
    var loaded by remember(file?.id) { mutableStateOf(file == null) }; var closeRequested by remember { mutableStateOf(false) }
    var saveAsRequested by remember { mutableStateOf(false) }
    var saveAsName by remember { mutableStateOf("") }
    var noteFontSize by remember { mutableStateOf(16.sp) }
    val parentId = file?.parentId ?: FileOperations.ROOT_ID
    val dirty = loaded && text != saved
    LaunchedEffect(file?.id) { if (file != null) try { repository.readText(file.id).let { text = it; saved = it; loaded = true } } catch (failure: Exception) { onError(errorMessage(failure)); onClose() } }
    fun save(after: () -> Unit = {}) { scope.launch { try {
        val id = currentFileId
        if (id == null) {
            val created = repository.createText(nextUntitledName(nodes), FileOperations.ROOT_ID, text)
            currentFileId = created.id; currentName = created.name
        } else repository.writeText(id, text)
        saved = text; after()
    } catch (failure: Exception) { onError(errorMessage(failure)) } } }
    fun requestClose() { if (dirty) closeRequested = true else onClose() }
    fun requestSaveAs() { saveAsName = displayFileName(currentName, FileKind.TEXT, showFileExtensions); saveAsRequested = true }
    fun submitSaveAs() { if (saveAsName.isBlank()) return else scope.launch { try {
        val created = repository.createText(saveAsName, parentId, text)
        currentFileId = created.id; currentName = created.name; saved = text; saveAsRequested = false
    } catch (failure: Exception) { onError(errorMessage(failure)) } } }
    BackHandler { requestClose() }
    Column(Modifier.fillMaxSize().background(Color.White).onPreviewKeyEvent { event ->
        when {
            event.type == KeyEventType.KeyDown && event.isCtrlPressed && event.nativeKeyEvent.keyCode == android.view.KeyEvent.KEYCODE_SPACE -> {
                if (keyboardLanguage != "unknown") onKeyboardLanguage(if (keyboardLanguage == "uk") "en" else "uk")
                false
            }
            event.type == KeyEventType.KeyDown && event.isCtrlPressed && event.key == Key.S -> { save(); true }
            else -> false
        }
    }) {
        WindowTitle("$applicationName — ${displayFileName(currentName, FileKind.TEXT, showFileExtensions)}${if (dirty) " *" else ""}", ::requestClose)
        Row(Modifier.fillMaxWidth().background(Color(0xFFF3F3F3)).padding(horizontal = 8.dp)) {
            TextButton(onClick = { save() }, enabled = loaded && dirty) { Text(stringResource(R.string.save)) }
            TextButton(onClick = ::requestSaveAs, enabled = loaded) { Text(stringResource(R.string.save_as)) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { noteFontSize = (noteFontSize.value - 1f).coerceAtLeast(8f).sp }) { Text("A−") }
            Text("${noteFontSize.value.toInt()}", modifier = Modifier.padding(horizontal = 4.dp).align(Alignment.CenterVertically))
            TextButton(onClick = { noteFontSize = (noteFontSize.value + 1f).coerceAtMost(72f).sp }) { Text("A+") }
        }
        if (!loaded) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else OutlinedTextField(
            text,
            { updated ->
                if (updated.length > text.length) {
                    updated.lastOrNull { it.isLetter() }?.let { character ->
                        when {
                            character in 'А'..'я' || character == 'І' || character == 'і' || character == 'Ї' || character == 'ї' || character == 'Є' || character == 'є' || character == 'Ґ' || character == 'ґ' -> onKeyboardLanguage("uk")
                            character in 'A'..'Z' || character in 'a'..'z' -> onKeyboardLanguage("en")
                        }
                    }
                }
                text = updated
            },
            Modifier.fillMaxSize().padding(8.dp).semantics { contentDescription = "Редактор тексту" },
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                fontSize = noteFontSize,
                lineHeight = (noteFontSize.value * 1.2f).sp,
            ),
        )
    }
    if (closeRequested) AlertDialog(onDismissRequest = { closeRequested = false }, title = { Text(stringResource(R.string.save_changes_question)) },
        confirmButton = { TextButton(onClick = { save(onClose) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { Row { TextButton(onClick = onClose) { Text(stringResource(R.string.dont_save)) }; TextButton(onClick = { closeRequested = false }) { Text(stringResource(R.string.cancel)) } } })
    if (saveAsRequested) AlertDialog(
        modifier = Modifier.dialogKeys(saveAsName.isNotBlank(), ::submitSaveAs) { saveAsRequested = false },
        onDismissRequest = { saveAsRequested = false },
        title = { Text(stringResource(R.string.save_as)) },
        text = { OutlinedTextField(saveAsName, { saveAsName = it }, singleLine = true, label = { Text(stringResource(R.string.name)) }) },
        confirmButton = { TextButton(enabled = saveAsName.isNotBlank(), onClick = ::submitSaveAs) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = { saveAsRequested = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable internal fun WindowTitle(title: String, onClose: () -> Unit) = Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).background(Color(0xFF1F4E79)).padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
    TextButton(onClick = onClose, modifier = Modifier.semantics { contentDescription = "Закрити" }) { Text("×", color = Color.White, style = MaterialTheme.typography.headlineSmall) }
}

private fun nextUntitledName(nodes: Collection<FileNode>): String {
    val names = nodes.filter { it.parentId == FileOperations.ROOT_ID && it.trashedAt == null }.map { it.name.lowercase() }.toSet()
    var number = 1
    while (true) { val candidate = if (number == 1) "Новий текстовий документ.txt" else "Новий текстовий документ ($number).txt"; if (candidate.lowercase() !in names) return candidate; number++ }
}

internal fun displayName(node: FileNode, showFileExtensions: Boolean): String =
    displayFileName(node.name, node.kind, showFileExtensions)

internal fun displayFileName(name: String, kind: FileKind, showFileExtensions: Boolean): String {
    if (showFileExtensions || kind == FileKind.FOLDER) return name
    val extension = when (kind) { FileKind.TEXT -> ".txt"; FileKind.PAINT -> when { name.endsWith(".jpg", true) -> ".jpg"; name.endsWith(".jpeg", true) -> ".jpeg"; name.endsWith(".bmp", true) -> ".bmp"; name.endsWith(".mp3", true) -> ".mp3"; else -> ".png" }; FileKind.FOLDER -> "" }
    return if (name.endsWith(extension, ignoreCase = true)) name.dropLast(extension.length) else name
}

internal fun fileIcon(node: FileNode): Int = when (node.kind) {
    FileKind.FOLDER -> R.drawable.folder_icon
    FileKind.TEXT -> if (node.name.endsWith(".docx", true)) R.drawable.start_word else R.drawable.text_icon
    FileKind.PAINT -> if (node.name.endsWith(".mp3", true)) R.drawable.music_icon else R.drawable.image_icon
}

internal fun Modifier.onSecondaryClick(
    pass: PointerEventPass = PointerEventPass.Main,
    action: (Offset) -> Unit,
): Modifier =
    pointerInput(pass, action) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(pass)

                if (
                    event.type == PointerEventType.Press &&
                    event.buttons.isSecondaryPressed &&
                    event.changes.none { it.isConsumed }
                ) {
                    val position = event.changes.first().position
                    event.changes.forEach { it.consume() }
                    action(position)
                }
            }
        }
    }

internal fun Modifier.onLongPressContext(action: (Offset) -> Unit): Modifier =
    pointerInput(action) {
        detectTapGestures(onLongPress = action)
    }

internal fun Modifier.dialogKeys(
    confirmEnabled: Boolean = true,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
): Modifier = onPreviewKeyEvent { event ->
    if (event.type != KeyEventType.KeyDown) false else when (event.key) {
        Key.Enter -> { if (confirmEnabled) onConfirm(); true }
        Key.Escape -> { onCancel(); true }
        else -> false
    }
}

@Composable private fun VerticalScrollIndicator(state: ScrollState, modifier: Modifier = Modifier) {
    val maxScroll = state.maxValue
    if (maxScroll <= 0) return
    BoxWithConstraints(modifier.fillMaxHeight().width(8.dp).background(Color(0x22000000))) {
        val viewportPx = constraints.maxHeight.toFloat()
        val totalPx = viewportPx + maxScroll
        val minimumPx = with(LocalDensity.current) { 32.dp.toPx() }
        val thumbPx = (viewportPx * viewportPx / totalPx).coerceAtLeast(minimumPx).coerceAtMost(viewportPx)
        val offsetPx = (viewportPx - thumbPx) * state.value.coerceIn(0, maxScroll).toFloat() / maxScroll.toFloat()
        Box(
            Modifier.offset { IntOffset(0, if (offsetPx.isFinite()) offsetPx.roundToInt() else 0) }
                .fillMaxWidth()
                .height(with(LocalDensity.current) { thumbPx.toDp() })
                .background(Color(0x99000000))
        )
    }
}

private fun errorMessage(failure: Throwable): String = when ((failure as? FileOperationException)?.code) {
    FileError.NAME_CONFLICT -> "Об’єкт із таким ім’ям уже існує."
    FileError.INVALID_NAME, FileError.INVALID_EXTENSION -> "Це ім’я не можна використати."
    else -> failure.message ?: "Невідома помилка"
}

