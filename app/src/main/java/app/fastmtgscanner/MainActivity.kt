package app.fastmtgscanner

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.Size
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date
import java.util.concurrent.Executors

private val Accent = Color(0xFF5FE0B7)

// Import pages that take a decklist in the link. Neither is documented by the sites.
private const val MOXFIELD = "https://moxfield.com/import"
private const val ARCHIDEKT = "https://archidekt.com/cardImport"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val store = CardStore(applicationContext)
        setContent {
            MaterialTheme(darkColorScheme(primary = Accent, background = Color(0xFF101214), surface = Color(0xFF101214))) {
                Surface(Modifier.fillMaxSize()) { ScannerScreen(store) }
            }
        }
    }
}

private class Feedback(context: android.content.Context) {
    private val tone = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 80) }.getOrNull()
    private val vibrator = context.getSystemService(Vibrator::class.java)

    /** One beep for a new card, two when the same card was counted again. */
    fun added(repeat: Boolean) {
        tone?.startTone(if (repeat) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_BEEP, if (repeat) 250 else 80)
        vibrator?.vibrate(
            if (repeat) VibrationEffect.createWaveform(longArrayOf(0, 40, 80, 40), -1)
            else VibrationEffect.createOneShot(40, VibrationEffect.DEFAULT_AMPLITUDE)
        )
    }

    fun release() { tone?.release() }
}

@Composable
private fun ScannerScreen(store: CardStore) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val prefs = remember { context.getSharedPreferences("ui", 0) }
    var lists by remember { mutableStateOf(store.lists()) }
    var graveyard by remember { mutableStateOf(store.graveyard()) }
    var showGraveyard by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf(lists.find { it.id == prefs.getLong("list", 0) } ?: lists.last()) }
    var entries by remember { mutableStateOf(store.entries(active.id)) }
    var last by remember { mutableStateOf<Entry?>(null) }
    var index by remember { mutableStateOf<CardIndex?>(null) }
    val feedback = remember { Feedback(context) }
    DisposableEffect(Unit) { onDispose { feedback.release() } }

    /** Reloads from the database and shows [id], or the newest list if it is gone. */
    fun show(id: Long) {
        lists = store.lists()
        graveyard = store.graveyard()
        if (id != active.id) last = null
        active = lists.find { it.id == id } ?: lists.last()
        entries = store.entries(active.id)
        prefs.edit().putLong("list", active.id).apply()
    }

    fun change(name: String, lang: String, delta: Int, touch: Boolean = false) {
        store.change(active.id, name, lang, delta, touch)
        show(active.id)
    }

    fun delete() {
        val list = active
        store.delete(list.id)
        show(0)
        if (list.total == 0) return
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val r = snackbar.showSnackbar("${list.name} is in the graveyard", "Undo", duration = SnackbarDuration.Long)
            if (r == SnackbarResult.ActionPerformed) { store.restore(list.id); show(list.id) }
        }
    }

    LaunchedEffect(Unit) {
        index = withContext(Dispatchers.Default) { CardIndex.load(context.assets.open("cards.bin")) }
    }

    if (showGraveyard) Graveyard(
        graveyard,
        onRestore = { store.restore(it); show(it); showGraveyard = false },
        onExile = { store.exile(it); show(active.id); if (graveyard.isEmpty()) showGraveyard = false },
        onClose = { showGraveyard = false },
    )

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().weight(1.2f).background(Color.Black)) {
            CameraGate {
                CameraView(index) { added ->
                    val idx = index ?: return@CameraView
                    for (a in added) {
                        val name = idx.cardName(a.cardId)
                        change(name, a.lang, a.count, touch = true)
                        last = Entry(name, a.lang, a.count)
                    }
                    feedback.added(added.any { it.repeat })
                }
            }
            LastCard(
                when {
                    index == null -> "Loading card names…"
                    last == null -> "Hold a card under the camera"
                    else -> null
                },
                last, Modifier.align(Alignment.BottomCenter),
            )
        }

        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ListPicker(
                lists, active, Modifier.weight(1f),
                onPick = { show(it) },
                onCreate = { show(store.create(it)) },
                onRename = { store.rename(active.id, it); show(active.id) },
                onDelete = { delete() },
                buried = graveyard.size,
                onGraveyard = { showGraveyard = true },
            )
            if (lists.any { it.total > 0 }) ExportButton(active, lists, store)
        }
        HorizontalDivider()

        Box(Modifier.fillMaxWidth().weight(1f)) {
            val listState = rememberLazyListState()
            // Keep the newest card in view while scanning.
            LaunchedEffect(active.id, entries.firstOrNull()) { listState.scrollToItem(0) }
            LazyColumn(
                state = listState,
                contentPadding = WindowInsets.navigationBars.asPaddingValues(),
            ) {
                items(entries, key = { it.name + "|" + it.lang }) { e ->
                    EntryRow(e, onLess = { change(e.name, e.lang, -1) }, onMore = { change(e.name, e.lang, 1) })
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
        }
    }
}

@Composable
private fun LastCard(hint: String?, card: Entry?, modifier: Modifier) {
    Surface(
        modifier.padding(12.dp), shape = RoundedCornerShape(12.dp),
        color = Color(0xD9101214), contentColor = Color.White,
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (hint != null || card == null) Text(hint.orEmpty())
            else {
                Text("+${card.count}", color = Accent, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                Spacer(Modifier.width(12.dp))
                Text(card.name, fontSize = 20.sp, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(12.dp))
                Text(card.lang.uppercase(), color = Color.LightGray)
            }
        }
    }
}

@Composable
private fun EntryRow(e: Entry, onLess: () -> Unit, onMore: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(e.name, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(e.lang.uppercase(), Modifier.padding(horizontal = 8.dp), color = Color.Gray, fontSize = 13.sp)
        TextButton(onLess, Modifier.semantics { contentDescription = "Remove one ${e.name}" }) { Text("−", fontSize = 20.sp) }
        Text("${e.count}", Modifier.widthIn(min = 24.dp), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        TextButton(onMore, Modifier.semantics { contentDescription = "Add one ${e.name}" }) { Text("+", fontSize = 20.sp) }
    }
}

@Composable
private fun ExportButton(active: CardList, lists: List<CardList>, store: CardStore) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }

    fun share(title: String, suffix: String, mime: String, text: String) {
        open = false
        val file = File(context.cacheDir, "export").apply { mkdirs() }
            .resolve("${title.replace(Regex("[^\\p{L}\\p{N}]+"), "-").trim('-').take(60).ifEmpty { "mtg" }}-${LocalDate.now()}$suffix")
        file.writeText(text)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).setType(mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // Very long lists don't fit into an intent; the attached file always holds everything.
        if (text.length < 100_000) send.putExtra(Intent.EXTRA_TEXT, text)
        send.clipData = ClipData.newRawUri(file.name, uri)
        context.startActivity(Intent.createChooser(send, "Export cards"))
    }

    fun one() = store.entries(active.id)

    /** False if the text is too large for Android's clipboard (about 1 MB). */
    fun toClipboard(label: String, text: String): Boolean {
        open = false
        val fits = text.length < 400_000
        if (fits) context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text))
        else Toast.makeText(context, "Too long to copy, please use Share", Toast.LENGTH_LONG).show()
        return fits
    }

    fun copyAll(what: String, text: String) {
        if (toClipboard("All lists", text)) Toast.makeText(context, "$what copied", Toast.LENGTH_SHORT).show()
    }

    /** Copies the decklist and hands it to a deck site in the default browser, if given. */
    fun copy(site: String? = null) {
        val text = Export.decklist(one())
        if (!toClipboard(active.name, text)) return
        val link = site?.let { Export.importLink(it, text) }
        Toast.makeText(
            context, if (site != null && link == null) "List too long for a link: paste it on the page" else "Decklist copied",
            Toast.LENGTH_LONG,
        ).show()
        val url = link ?: site?.let { if (it == ARCHIDEKT) "https://archidekt.com/sandbox" else it } ?: return
        // The selector asks for "the browser", so installed apps that claim the link are skipped.
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        view.selector = Intent(Intent.ACTION_VIEW, Uri.fromParts("https", "", null)).addCategory(Intent.CATEGORY_BROWSABLE)
        try {
            context.startActivity(view)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, "Copied, but no browser found", Toast.LENGTH_LONG).show()
        }
    }
    fun all() = lists.filter { it.total > 0 }.map { it.name to store.entries(it.id) }

    Box {
        Button(onClick = { open = true }) { Text("Export") }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            if (active.total > 0) {
                MenuTitle(active.name)
                DropdownMenuItem({ Text("Copy decklist") }, { copy() })
                DropdownMenuItem({ Text("Send to Moxfield") }, { copy(MOXFIELD) })
                DropdownMenuItem({ Text("Send to Archidekt") }, { copy(ARCHIDEKT) })
                DropdownMenuItem({ Text("Share decklist") }, { share(active.name, ".txt", "text/plain", Export.decklist(one())) })
                DropdownMenuItem({ Text("Share with languages") }, { share(active.name, "-lang.txt", "text/plain", Export.withLanguage(one())) })
                DropdownMenuItem({ Text("Share CSV for collections") }, { share(active.name, ".csv", "text/csv", Export.csv(one())) })
            }
            if (lists.size > 1) {
                if (active.total > 0) HorizontalDivider()
                MenuTitle("All lists")
                DropdownMenuItem({ Text("Copy decklists") }, { copyAll("Decklists", Export.sections(all(), Export::decklist)) })
                DropdownMenuItem({ Text("Copy CSV with list names") }, { copyAll("CSV", Export.csvAll(all())) })
                DropdownMenuItem({ Text("Share decklists") }, { share("All lists", ".txt", "text/plain", Export.sections(all(), Export::decklist)) })
                DropdownMenuItem({ Text("Share decklists with languages") }, { share("All lists", "-lang.txt", "text/plain", Export.sections(all(), Export::withLanguage)) })
                DropdownMenuItem({ Text("Share CSV with list names") }, { share("All lists", ".csv", "text/csv", Export.csvAll(all())) })
            }
        }
    }
}

@Composable
private fun MenuTitle(text: String) = Text(
    text, Modifier.padding(horizontal = 12.dp, vertical = 6.dp).widthIn(max = 260.dp), color = Accent,
    fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
)

private fun cards(n: Int) = if (n == 1) "1 card" else "$n cards"

/** Deleted lists. They stay here until the user exiles them. */
@Composable
private fun Graveyard(lists: List<CardList>, onRestore: (Long) -> Unit, onExile: (Long) -> Unit, onClose: () -> Unit) {
    var exiling by remember { mutableStateOf<CardList?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Graveyard") },
        text = {
            LazyColumn {
                items(lists, key = { it.id }) { l ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Text(l.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(l.deleted ?: 0))
                        Text("${cards(l.total)}, deleted $date", fontSize = 13.sp)
                        Row {
                            TextButton({ onRestore(l.id) }) { Text("Restore") }
                            TextButton({ exiling = l }) { Text("Exile", color = MaterialTheme.colorScheme.error) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text("Close") } },
    )
    exiling?.let { l ->
        AlertDialog(
            onDismissRequest = { exiling = null },
            title = { Text("Exile ${l.name}?") },
            text = { Text("The list with ${cards(l.total)} is deleted for good. This can't be undone.") },
            confirmButton = {
                TextButton({ exiling = null; onExile(l.id) }) { Text("Exile", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton({ exiling = null }) { Text("Cancel") } },
        )
    }
}

/** Shows the current list; tapping it switches lists and offers new, rename and delete. */
@Composable
private fun ListPicker(
    lists: List<CardList>, active: CardList, modifier: Modifier,
    onPick: (Long) -> Unit, onCreate: (String) -> Unit, onRename: (String) -> Unit, onDelete: () -> Unit,
    buried: Int, onGraveyard: () -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<Boolean?>(null) } // true: new list, false: rename

    Box(modifier) {
        Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Change list") { open = true }.padding(vertical = 4.dp)) {
            Text(active.name + " ▾", fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(cards(active.total), color = Color.LightGray)
        }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            for (l in lists) DropdownMenuItem(
                { Text(l.name, Modifier.widthIn(max = 220.dp), color = if (l.id == active.id) Accent else Color.Unspecified, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                { open = false; onPick(l.id) },
                trailingIcon = { Text("${l.total}", color = Color.Gray) },
            )
            HorizontalDivider()
            DropdownMenuItem({ Text("New list") }, { open = false; naming = true })
            DropdownMenuItem({ Text("Rename this list") }, { open = false; naming = false })
            DropdownMenuItem({ Text("Delete this list") }, { open = false; onDelete() })
            if (buried > 0) DropdownMenuItem(
                { Text("Graveyard") }, { open = false; onGraveyard() }, trailingIcon = { Text("$buried", color = Color.Gray) },
            )
            HorizontalDivider()
            val context = LocalContext.current
            val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
            Text("Fast MTG Scanner $version", Modifier.padding(horizontal = 12.dp, vertical = 8.dp), color = Color.Gray, fontSize = 13.sp)
        }
    }
    naming?.let { new ->
        // Prefilled and selected: accept with one tap or just type over it.
        val start = if (new) generateSequence(lists.size + 1) { it + 1 }.map { "Deck $it" }.first { n -> lists.none { it.name == n } } else active.name
        var text by remember { mutableStateOf(TextFieldValue(start, TextRange(0, start.length))) }
        val focus = remember { FocusRequester() }
        fun done() {
            val name = text.text.trim()
            if (name.isEmpty()) return
            naming = null
            if (new) onCreate(name) else onRename(name)
        }
        AlertDialog(
            onDismissRequest = { naming = null },
            title = { Text(if (new) "New list" else "Rename list") },
            text = {
                OutlinedTextField(
                    text, { text = it }, Modifier.focusRequester(focus), singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions { done() },
                )
                LaunchedEffect(Unit) { focus.requestFocus() }
            },
            confirmButton = { TextButton({ done() }) { Text(if (new) "Create" else "Rename") } },
            dismissButton = { TextButton({ naming = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CameraGate(content: @Composable () -> Unit) {
    val context = LocalContext.current
    fun allowed() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(allowed()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }
    LifecycleResumeEffect(Unit) { granted = allowed(); onPauseOrDispose { } }
    if (granted) content() else Box(Modifier.fillMaxSize(), Alignment.Center) {
        Button(onClick = {
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        }) { Text("Allow camera in settings") }
    }
}

@Composable
private fun CameraView(index: CardIndex?, onAdded: (List<Added>) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val current by rememberUpdatedState(onAdded)
    var camera by remember { mutableStateOf<Camera?>(null) }
    var torch by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val view = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FIT_CENTER } }

    DisposableEffect(index, owner) {
        val executor = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(context)
        val analyzer = index?.let { i -> FrameAnalyzer(i) { a -> main.execute { current(a) } } }
        var disposed = false
        var provider: ProcessCameraProvider? = null
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (disposed) return@addListener
            try {
                val p = future.get().also { provider = it }
                val preview = Preview.Builder().build().apply { surfaceProvider = view.surfaceProvider }
                val analysis = ImageAnalysis.Builder()
                    .setResolutionSelector(
                        ResolutionSelector.Builder().setResolutionStrategy(
                            ResolutionStrategy(Size(1920, 1440), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                        ).build()
                    )
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                if (analyzer != null) analysis.setAnalyzer(executor, analyzer)
                p.unbindAll()
                val selector = if (p.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA
                else CameraSelector.DEFAULT_FRONT_CAMERA
                camera = p.bindToLifecycle(owner, selector, preview, analysis)
                camera?.cameraControl?.enableTorch(torch)
            } catch (e: Exception) {
                android.util.Log.e("Scanner", "camera failed", e)
                failed = true
            }
        }, main)
        onDispose {
            disposed = true
            provider?.unbindAll()
            executor.execute { analyzer?.close() }
            executor.shutdown()
        }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView({ view }, Modifier.fillMaxSize())
        if (failed) Text("Camera not available", Modifier.align(Alignment.Center))
        if (camera?.cameraInfo?.hasFlashUnit() == true) FilledTonalButton(
            onClick = { torch = !torch; camera?.cameraControl?.enableTorch(torch) },
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp),
        ) { Text(if (torch) "Light off" else "Light on") }
    }
}
