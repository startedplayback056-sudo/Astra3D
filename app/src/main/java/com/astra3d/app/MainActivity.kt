package com.astra3d.app

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private val AstraBackground = Color(0xFF0D131B)
private val AstraPanel = Color(0xFF17212D)
private val AstraAccent = Color(0xFF55D6A5)
private val AstraText = Color(0xFFE7EEF5)
private val AstraMuted = Color(0xFF8D9BAC)

class MainActivity : ComponentActivity() {
    private var currentGlView: AstraGLView? = null

    override fun onResume() {
        super.onResume()
        currentGlView?.onResume()
    }

    override fun onPause() {
        currentGlView?.onPause()
        super.onPause()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val native = NativeBridge()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = AstraAccent,
                    secondary = Color(0xFF76A9FF),
                    background = AstraBackground,
                    surface = AstraPanel,
                    onPrimary = Color(0xFF062018),
                    onSurface = AstraText
                )
            ) {
                AstraStudioScreen(native = native, lifecycle = this@MainActivity.lifecycle, onViewportReady = { currentGlView = it })
            }
        }
    }
}

private enum class Workspace(val title: String, val short: String) {
    MODEL("Modeling", "MODEL"),
    SCULPT("Sculpt", "SCULPT"),
    UV("UV Edit", "UV"),
    MATERIAL("Materials", "MATERIAL"),
    ANIMATION("Animation", "ANIMATE"),
    RENDER("Render", "RENDER")
}

private enum class PanelSection(val title: String) {
    SCENE("Scene"), TOOLS("Tools"), MATERIAL("Material"), ANIMATION("Timeline"), EXPORT("Export")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AstraStudioScreen(
    native: NativeBridge,
    lifecycle: Lifecycle,
    onViewportReady: (AstraGLView?) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    val sceneObjects = remember { androidx.compose.runtime.mutableStateListOf(StudioObject(1, "Cube", 0, 0f)) }
    var nextObjectId by remember { mutableIntStateOf(2) }
    var selectedObjectId by remember { mutableIntStateOf(1) }
    var workspace by remember { mutableStateOf(Workspace.MODEL) }
    var panel by remember { mutableStateOf(PanelSection.SCENE) }
    var transformMode by remember { mutableStateOf("SELECT") }
    var materialColor by remember { mutableStateOf(Color(0xFF8ED7B5)) }
    var metallic by remember { mutableFloatStateOf(0.08f) }
    var roughness by remember { mutableFloatStateOf(0.58f) }
    var autoRotate by remember { mutableStateOf(false) }
    var videoResolution by remember { mutableStateOf("720p") }
    var videoFps by remember { mutableIntStateOf(30) }
    var videoDuration by remember { mutableFloatStateOf(5f) }
    var pendingGlb by remember { mutableStateOf<ByteArray?>(null) }
    var pendingVideoVertices by remember { mutableStateOf<FloatArray?>(null) }
    var isExporting by remember { mutableStateOf(false) }
    var exportProgress by remember { mutableFloatStateOf(0f) }
    var showMenu by remember { mutableStateOf(false) }
    var textureBase64 by remember { mutableStateOf<String?>(null) }
    var textureMimeType by remember { mutableStateOf<String?>(null) }
    var textureName by remember { mutableStateOf("No image texture") }
    var projectName by remember { mutableStateOf("Untitled Project") }
    var pendingProjectText by remember { mutableStateOf<String?>(null) }
    var canUndo by remember { mutableStateOf(native.nativeHistoryCanUndo()) }
    var canRedo by remember { mutableStateOf(native.nativeHistoryCanRedo()) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameDraft by remember { mutableStateOf("") }
    var viewportView by remember { mutableStateOf<AstraGLView?>(null) }

    fun recordSceneEdit() {
        native.nativeHistoryPush(EditorHistoryCodec.encode(sceneObjects.toList(), selectedObjectId))
        canUndo = native.nativeHistoryCanUndo()
        canRedo = native.nativeHistoryCanRedo()
    }

    fun applyHistorySnapshot(encoded: String) {
        if (encoded.isBlank()) return
        val snapshot = EditorHistoryCodec.decode(encoded)
        sceneObjects.clear()
        sceneObjects.addAll(snapshot.objects)
        selectedObjectId = snapshot.selectedId.takeIf { id -> snapshot.objects.any { it.id == id } }
            ?: snapshot.objects.first().id
        nextObjectId = (snapshot.objects.maxOfOrNull { it.id } ?: 0) + 1
        canUndo = native.nativeHistoryCanUndo()
        canRedo = native.nativeHistoryCanRedo()
    }

    fun undoSceneEdit() {
        val current = EditorHistoryCodec.encode(sceneObjects.toList(), selectedObjectId)
        val restored = native.nativeHistoryUndo(current)
        if (restored.isBlank()) {
            scope.launch { snackbar.showSnackbar("Tidak ada aksi yang bisa di-undo.") }
        } else {
            runCatching { applyHistorySnapshot(restored) }
                .onFailure { error -> scope.launch { snackbar.showSnackbar("Undo gagal: ${error.message}") } }
        }
        canUndo = native.nativeHistoryCanUndo()
        canRedo = native.nativeHistoryCanRedo()
    }

    fun redoSceneEdit() {
        val current = EditorHistoryCodec.encode(sceneObjects.toList(), selectedObjectId)
        val restored = native.nativeHistoryRedo(current)
        if (restored.isBlank()) {
            scope.launch { snackbar.showSnackbar("Tidak ada aksi yang bisa di-redo.") }
        } else {
            runCatching { applyHistorySnapshot(restored) }
                .onFailure { error -> scope.launch { snackbar.showSnackbar("Redo gagal: ${error.message}") } }
        }
        canUndo = native.nativeHistoryCanUndo()
        canRedo = native.nativeHistoryCanRedo()
    }

    val saveProjectLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val text = pendingProjectText
        pendingProjectText = null
        if (uri != null && text != null) {
            scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        val bytes = text.toByteArray(Charsets.UTF_8)
                        require(bytes.size <= AstraProjectCodec.MAX_PROJECT_BYTES) { "Project file exceeds 48 MiB." }
                        context.contentResolver.openOutputStream(uri, "w")?.use { it.write(bytes) }
                            ?: error("Tidak dapat membuka file tujuan.")
                    }
                }
                snackbar.showSnackbar(
                    if (result.isSuccess) "Project $projectName berhasil disimpan."
                    else "Project gagal disimpan: ${result.exceptionOrNull()?.message ?: "kesalahan file"}"
                )
            }
        }
    }

    val openProjectLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            AstraProjectCodec.decode(input)
                        } ?: error("File project tidak dapat dibaca.")
                    }
                }
                result.onSuccess { project ->
                    recordSceneEdit()
                    sceneObjects.clear()
                    sceneObjects.addAll(project.objects)
                    selectedObjectId = project.objects.first().id
                    nextObjectId = (project.objects.maxOfOrNull { it.id } ?: 0) + 1
                    projectName = project.projectName
                    materialColor = Color(project.colorR, project.colorG, project.colorB, project.colorA)
                    metallic = project.metallic
                    roughness = project.roughness
                    textureBase64 = project.textureBase64
                    textureMimeType = project.textureMimeType
                    textureName = project.textureName
                    autoRotate = project.autoRotate
                    videoResolution = project.videoResolution
                    videoFps = project.videoFps
                    videoDuration = project.videoDuration
                    panel = PanelSection.SCENE
                    workspace = Workspace.MODEL
                    snackbar.showSnackbar("Project ${project.projectName} berhasil dibuka.")
                }.onFailure { error ->
                    snackbar.showSnackbar("Project tidak dapat dibuka: ${error.message ?: "format tidak dikenal"}")
                }
            }
        }
    }

    val sceneSnapshot = sceneObjects.toList()
    val activeObject = sceneSnapshot.firstOrNull { it.id == selectedObjectId } ?: sceneSnapshot.first()
    val objectName = activeObject.name
    val vertices = remember(sceneSnapshot) { buildPreviewVertices(native, sceneSnapshot) }

    fun duplicateSelectedObject() {
        if (sceneObjects.size >= 1000) {
            scope.launch { snackbar.showSnackbar("Batas 1000 objek per scene sudah tercapai.") }
            return
        }
        recordSceneEdit()
        val source = sceneObjects.firstOrNull { it.id == selectedObjectId } ?: return
        val id = nextObjectId++
        sceneObjects.add(source.copy(id = id, name = "${source.name} Copy", positionX = source.positionX + 1f))
        selectedObjectId = id
        panel = PanelSection.SCENE
    }

    fun deleteSelectedObject() {
        if (sceneObjects.size <= 1) {
            scope.launch { snackbar.showSnackbar("Scene harus memiliki minimal satu objek.") }
            return
        }
        recordSceneEdit()
        val index = sceneObjects.indexOfFirst { it.id == selectedObjectId }
        sceneObjects.removeAll { it.id == selectedObjectId }
        selectedObjectId = sceneObjects.getOrNull((index - 1).coerceAtLeast(0))?.id ?: sceneObjects.first().id
    }

    val glbLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("model/gltf-binary")
    ) { uri ->
        val bytes = pendingGlb
        if (uri != null && bytes != null) {
            scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri, "w")?.use { it.write(bytes) }
                            ?: error("Tidak dapat membuka file tujuan.")
                    }
                }
                snackbar.showSnackbar(
                    if (result.isSuccess) "GLB tersimpan • ${(bytes.size / 1024).coerceAtLeast(1)} KB"
                    else "Ekspor GLB gagal: ${result.exceptionOrNull()?.message ?: "kesalahan file"}"
                )
            }
        }
        pendingGlb = null
    }


    val textureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        val maxBytes = 32 * 1024 * 1024
                        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                            val out = java.io.ByteArrayOutputStream()
                            val buf = ByteArray(8192)
                            var total = 0
                            while (true) {
                                val read = input.read(buf)
                                if (read < 0) break
                                if (read == 0) continue
                                total += read
                                require(total <= maxBytes) { "Ukuran tekstur melebihi batas 32 MiB." }
                                out.write(buf, 0, read)
                            }
                            out.toByteArray()
                        } ?: error("File tekstur tidak dapat dibaca.")
                        val isPng = bytes.size >= 8 && bytes.copyOfRange(0, 8).contentEquals(
                            byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
                        )
                        val isJpeg = bytes.size >= 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
                        val reportedMime = context.contentResolver.getType(uri)
                        val mime = when {
                            isPng -> "image/png"
                            isJpeg -> "image/jpeg"
                            reportedMime == "image/png" || reportedMime == "image/jpeg" -> reportedMime
                            else -> error("Pilih file PNG atau JPEG yang valid.")
                        }
                        AstraProjectCodec.validateTexture(bytes, mime)
                        Triple(Base64.encodeToString(bytes, Base64.NO_WRAP), mime, uri.lastPathSegment ?: "Imported Texture")
                    }
                }
                result.onSuccess { (encoded, mime, name) ->
                    textureBase64 = encoded
                    textureMimeType = mime
                    textureName = name
                    snackbar.showSnackbar("Texture siap disematkan ke GLB: $name")
                }.onFailure { error ->
                    snackbar.showSnackbar("Texture gagal dimuat: ${error.message}")
                }
            }
        }
    }

    val mp4Launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("video/mp4")
    ) { uri ->
        if (uri != null) {
            val selectedVertices = pendingVideoVertices ?: vertices
            val config = if (videoResolution == "1080p") {
                AstraVideoExporter.Config(1920, 1080, videoFps, videoDuration.toInt())
            } else {
                AstraVideoExporter.Config(1280, 720, videoFps, videoDuration.toInt())
            }
            isExporting = true
            exportProgress = 0f
            scope.launch {
                val result = runCatching {
                    withContext(Dispatchers.IO) {
                        AstraVideoExporter.exportTurntable(
                            context, uri, selectedVertices, config,
                            tint = floatArrayOf(materialColor.red, materialColor.green, materialColor.blue)
                        ) { progress ->
                            mainHandler.post { exportProgress = progress }
                        }
                    }
                }
                isExporting = false
                pendingVideoVertices = null
                snackbar.showSnackbar(
                    if (result.isSuccess) "MP4 berhasil diekspor ke lokasi pilihan lu."
                    else "Ekspor MP4 gagal: ${result.exceptionOrNull()?.message ?: "encoder error"}"
                )
            }
        } else {
            pendingVideoVertices = null
        }
    }

    fun prepareProjectSave() {
        if (isExporting) return
        val snapshot = AstraProjectSnapshot(
            projectName = projectName,
            objects = sceneSnapshot,
            colorR = materialColor.red, colorG = materialColor.green,
            colorB = materialColor.blue, colorA = materialColor.alpha,
            metallic = metallic, roughness = roughness,
            textureBase64 = textureBase64, textureMimeType = textureMimeType,
            textureName = textureName, autoRotate = autoRotate,
            videoResolution = videoResolution, videoFps = videoFps,
            videoDuration = videoDuration
        )
        val encoded = runCatching { AstraProjectCodec.encode(snapshot) }
        if (encoded.isFailure) {
            scope.launch { snackbar.showSnackbar("Project gagal disiapkan: ${encoded.exceptionOrNull()?.message}") }
            return
        }
        pendingProjectText = encoded.getOrThrow()
        val safeName = projectName.trim().replace(Regex("[^A-Za-z0-9_-]+"), "-").trim('-').ifBlank { "Astra3D-Project" }
        saveProjectLauncher.launch("$safeName.astra")
    }

    fun prepareGlbExport() {
        if (isExporting) return
        val payload = createSceneSnapshot(
            assetName = projectName,
            objects = sceneSnapshot,
            color = materialColor,
            metallic = metallic,
            roughness = roughness,
            textureBase64 = textureBase64,
            textureMimeType = textureMimeType
        )
        isExporting = true
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { native.nativeExportGlb(payload) } }
            isExporting = false
            if (result.isSuccess) {
                pendingGlb = result.getOrThrow()
                glbLauncher.launch("Astra3D-${objectName.replace(' ', '-')}.glb")
            } else {
                snackbar.showSnackbar("GLB gagal dibuat: ${result.exceptionOrNull()?.message}")
            }
        }
    }

    fun prepareVideoExport() {
        if (isExporting) return
        pendingVideoVertices = vertices.copyOf()
        mp4Launcher.launch("Astra3D-turntable.mp4")
    }

    Scaffold(
        containerColor = AstraBackground,
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = WindowInsets.safeDrawing
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).background(AstraBackground)
        ) {
            AstraTopBar(
                objectName = objectName,
                objectCount = sceneSnapshot.size,
                projectName = projectName,
                showMenu = showMenu,
                onMenuChange = { showMenu = it },
                canUndo = canUndo,
                canRedo = canRedo,
                onUndo = { undoSceneEdit() },
                onRedo = { redoSceneEdit() },
                onDuplicateSelected = { duplicateSelectedObject() },
                onRenameSelected = { renameDraft = activeObject.name; showRenameDialog = true },
                onDeleteSelected = { deleteSelectedObject() },
                onExportGlb = { prepareGlbExport() },
                onExportMp4 = { prepareVideoExport() },
                onSaveProject = { prepareProjectSave() },
                onOpenProject = { openProjectLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*")) },
                onNewScene = {
                    recordSceneEdit()
                    sceneObjects.clear()
                    sceneObjects.add(StudioObject(nextObjectId, "Cube", 0, 0f))
                    selectedObjectId = nextObjectId
                    nextObjectId += 1
                    materialColor = Color(0xFF8ED7B5)
                    metallic = 0.08f
                    roughness = 0.58f
                    textureBase64 = null
                    textureMimeType = null
                    textureName = "No image texture"
                    projectName = "Untitled Project"
                    autoRotate = false
                    panel = PanelSection.SCENE
                    workspace = Workspace.MODEL
                    scope.launch { snackbar.showSnackbar("Scene baru dibuat.") }
                }
            )

            WorkspaceStrip(selected = workspace, onSelect = { selected ->
                workspace = selected
                panel = when (selected) {
                    Workspace.MODEL, Workspace.SCULPT -> PanelSection.TOOLS
                    Workspace.UV, Workspace.MATERIAL -> PanelSection.MATERIAL
                    Workspace.ANIMATION -> PanelSection.ANIMATION
                    Workspace.RENDER -> PanelSection.EXPORT
                }
            })

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF101923))
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { viewContext ->
                        AstraGLView(viewContext, vertices).also { view ->
                            viewportView = view
                            view.setTint(materialColor.red, materialColor.green, materialColor.blue)
                            view.setAutoRotate(autoRotate)
                            onViewportReady(view)
                            // Compose can create the view either before or after Activity.onResume.
                            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) view.onResume()
                        }
                    },
                    update = { view ->
                        viewportView = view
                        view.setVertices(vertices)
                        view.setTint(materialColor.red, materialColor.green, materialColor.blue)
                        view.setAutoRotate(autoRotate)
                        onViewportReady(view)
                    },
                    onRelease = { view ->
                        view.onPause()
                        viewportView = null
                        onViewportReady(null)
                    }
                )
                Column(
                    modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ViewportBadge("PERSPECTIVE", Color(0xCC1D2A38))
                    ViewportBadge("${workspace.short}  •  $transformMode", Color(0xCC1D2A38))
                }
                Column(
                    modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ViewportBadge("${vertices.size / 18} TRIS", Color(0xCC1D2A38))
                    ViewportBadge("RUST CORE", Color(0xCC1D2A38), AstraAccent)
                }
                Row(
                    modifier = Modifier.align(Alignment.BottomStart).padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("${native.nativeVersion()}  •  1 finger orbit / 2 fingers pan + zoom", color = Color(0xFFAAB8C8), fontSize = 9.sp)
                }
                IconButton(
                    onClick = { viewportView?.resetView() },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).size(38.dp)
                        .clip(CircleShape).background(Color(0xCC1D2A38))
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Reset viewport", tint = AstraAccent)
                }
            }

            TransformToolbar(
                mode = transformMode,
                onModeChange = { transformMode = it; panel = PanelSection.TOOLS },
                onToggleScene = { panel = PanelSection.SCENE },
                onAddPrimitive = { kind ->
                    recordSceneEdit()
                    val name = when (kind) { 1 -> "UV Sphere"; 2 -> "Cylinder"; else -> "Cube" }
                    val id = nextObjectId++
                    val position = (sceneObjects.size - (sceneObjects.size - 1) / 2f) * 1.15f
                    sceneObjects.add(StudioObject(id, name, kind, position))
                    selectedObjectId = id
                }
            )

            WorkspacePanel(
                workspace = workspace,
                panel = panel,
                sceneSnapshot = sceneSnapshot,
                selectedId = selectedObjectId,
                selectedObject = activeObject,
                transformMode = transformMode,
                vertices = vertices,
                onTransformStart = { recordSceneEdit() },
                onTransformChange = { updated ->
                    val objectIndex = sceneObjects.indexOfFirst { it.id == updated.id }
                    if (objectIndex >= 0) sceneObjects[objectIndex] = updated
                },
                onSelectObject = { selectedObjectId = it },
                onRemoveObject = { deleteSelectedObject() },
                materialColor = materialColor,
                metallic = metallic,
                roughness = roughness,
                textureName = textureName,
                autoRotate = autoRotate,
                videoResolution = videoResolution,
                videoFps = videoFps,
                videoDuration = videoDuration,
                isExporting = isExporting,
                exportProgress = exportProgress,
                onColorChange = { materialColor = it },
                onAddTexture = { textureLauncher.launch("image/*") },
                onMetallicChange = { metallic = it },
                onRoughnessChange = { roughness = it },
                onAutoRotateChange = { autoRotate = it },
                onResolutionChange = { videoResolution = it },
                onFpsChange = { videoFps = it },
                onDurationChange = { videoDuration = it },
                onExportGlb = { prepareGlbExport() },
                onExportMp4 = { prepareVideoExport() }
            )

            BottomPanelNavigation(selected = panel, onSelect = { panel = it })
        }
    }

    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("Rename Object") },
            text = {
                OutlinedTextField(
                    value = renameDraft,
                    onValueChange = { renameDraft = it.take(64) },
                    singleLine = true,
                    label = { Text("Object name") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val newName = renameDraft.trim()
                    if (newName.isNotEmpty() && newName != activeObject.name) {
                        recordSceneEdit()
                        val index = sceneObjects.indexOfFirst { it.id == selectedObjectId }
                        if (index >= 0) sceneObjects[index] = sceneObjects[index].copy(name = newName)
                    }
                    showRenameDialog = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showRenameDialog = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun AstraTopBar(
    objectName: String,
    objectCount: Int,
    projectName: String,
    showMenu: Boolean,
    onMenuChange: (Boolean) -> Unit,
    canUndo: Boolean,
    canRedo: Boolean,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onDuplicateSelected: () -> Unit,
    onRenameSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
    onExportGlb: () -> Unit,
    onExportMp4: () -> Unit,
    onSaveProject: () -> Unit,
    onOpenProject: () -> Unit,
    onNewScene: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().background(Color(0xFF121B25)).padding(horizontal = 14.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(Color(0xFF1F4B3F)),
            contentAlignment = Alignment.Center
        ) { Icon(Icons.Filled.ViewInAr, contentDescription = null, tint = AstraAccent) }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("ASTRA3D", color = AstraText, fontSize = 15.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
            Text("$objectName  •  $objectCount objects  •  $projectName", color = AstraMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onUndo, enabled = canUndo, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Filled.Undo, contentDescription = "Undo", tint = if (canUndo) AstraAccent else AstraMuted)
        }
        IconButton(onClick = onRedo, enabled = canRedo, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Filled.Redo, contentDescription = "Redo", tint = if (canRedo) AstraAccent else AstraMuted)
        }
        Box {
            IconButton(onClick = { onMenuChange(true) }) {
                Icon(Icons.Filled.MoreVert, contentDescription = "Project menu", tint = AstraText)
            }
            DropdownMenu(expanded = showMenu, onDismissRequest = { onMenuChange(false) }) {
                DropdownMenuItem(text = { Text("New Scene") }, onClick = { onMenuChange(false); onNewScene() })
                DropdownMenuItem(text = { Text("Open Project  •  .astra") }, onClick = { onMenuChange(false); onOpenProject() })
                DropdownMenuItem(text = { Text("Save Project  •  .astra") }, onClick = { onMenuChange(false); onSaveProject() })
                HorizontalDivider()
                DropdownMenuItem(text = { Text("Duplicate Selected") }, onClick = { onMenuChange(false); onDuplicateSelected() })
                DropdownMenuItem(text = { Text("Rename Selected") }, onClick = { onMenuChange(false); onRenameSelected() })
                DropdownMenuItem(text = { Text("Delete Selected") }, onClick = { onMenuChange(false); onDeleteSelected() })
                HorizontalDivider()
                DropdownMenuItem(text = { Text("Export GLB  •  3D model") }, onClick = { onMenuChange(false); onExportGlb() })
                DropdownMenuItem(text = { Text("Export MP4  •  Turntable") }, onClick = { onMenuChange(false); onExportMp4() })
            }
        }
    }
}

@Composable
private fun WorkspaceStrip(selected: Workspace, onSelect: (Workspace) -> Unit) {
    LazyRow(
        modifier = Modifier.fillMaxWidth().background(Color(0xFF121B25)).padding(vertical = 5.dp),
        contentPadding = PaddingValues(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        items(Workspace.entries) { workspace ->
            val active = selected == workspace
            Surface(
                modifier = Modifier.clip(RoundedCornerShape(9.dp)).clickable { onSelect(workspace) },
                color = if (active) Color(0xFF245B49) else Color(0xFF202C39),
                shape = RoundedCornerShape(9.dp)
            ) {
                Text(
                    workspace.title,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    color = if (active) Color.White else AstraMuted,
                    fontSize = 11.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                )
            }
        }
    }
}

@Composable
private fun ViewportBadge(text: String, background: Color, foreground: Color = AstraText) {
    Surface(color = background, shape = RoundedCornerShape(6.dp)) {
        Text(text, modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp), color = foreground, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TransformToolbar(
    mode: String,
    onModeChange: (String) -> Unit,
    onToggleScene: () -> Unit,
    onAddPrimitive: (Int) -> Unit
) {
    var showAddMenu by remember { mutableStateOf(false) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        listOf("SELECT", "MOVE", "ROTATE", "SCALE").forEach { tool ->
            FilterChip(
                selected = mode == tool,
                onClick = { onModeChange(tool) },
                label = { Text(tool, fontSize = 9.sp) },
                modifier = Modifier.weight(1f),
                border = BorderStroke(1.dp, if (mode == tool) AstraAccent.copy(alpha = 0.5f) else Color(0xFF334253)),
                colors = FilterChipDefaults.filterChipColors()
            )
        }
        Box {
            IconButton(onClick = { showAddMenu = true }, modifier = Modifier.size(38.dp)) {
                Icon(Icons.Filled.ViewInAr, contentDescription = "Add primitive", tint = AstraAccent)
            }
            DropdownMenu(expanded = showAddMenu, onDismissRequest = { showAddMenu = false }) {
                DropdownMenuItem(text = { Text("Add Cube") }, onClick = { showAddMenu = false; onAddPrimitive(0) })
                DropdownMenuItem(text = { Text("Add UV Sphere") }, onClick = { showAddMenu = false; onAddPrimitive(1) })
                DropdownMenuItem(text = { Text("Add Cylinder") }, onClick = { showAddMenu = false; onAddPrimitive(2) })
            }
        }
        IconButton(onClick = onToggleScene, modifier = Modifier.size(38.dp)) {
            Icon(Icons.Filled.AccountTree, contentDescription = "Scene hierarchy", tint = AstraText)
        }
    }
}

@Composable
private fun WorkspacePanel(
    workspace: Workspace,
    panel: PanelSection,
    sceneSnapshot: List<StudioObject>,
    selectedId: Int,
    selectedObject: StudioObject,
    transformMode: String,
    vertices: FloatArray,
    onTransformStart: () -> Unit,
    onTransformChange: (StudioObject) -> Unit,
    onSelectObject: (Int) -> Unit,
    onRemoveObject: () -> Unit,
    materialColor: Color,
    metallic: Float,
    roughness: Float,
    textureName: String,
    autoRotate: Boolean,
    videoResolution: String,
    videoFps: Int,
    videoDuration: Float,
    isExporting: Boolean,
    exportProgress: Float,
    onColorChange: (Color) -> Unit,
    onAddTexture: () -> Unit,
    onMetallicChange: (Float) -> Unit,
    onRoughnessChange: (Float) -> Unit,
    onAutoRotateChange: (Boolean) -> Unit,
    onResolutionChange: (String) -> Unit,
    onFpsChange: (Int) -> Unit,
    onDurationChange: (Float) -> Unit,
    onExportGlb: () -> Unit,
    onExportMp4: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().heightIn(min = 154.dp, max = 220.dp)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(16.dp)).background(AstraPanel).padding(12.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(panel.title.uppercase(), color = AstraText, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
            Spacer(Modifier.weight(1f))
            Text(workspace.short, color = AstraMuted, fontSize = 9.sp)
        }
        when (panel) {
            PanelSection.SCENE -> ScenePanel(
                sceneSnapshot = sceneSnapshot,
                selectedId = selectedId,
                vertices = vertices,
                onSelect = onSelectObject,
                onRemove = onRemoveObject
            )
            PanelSection.TOOLS -> ToolsPanel(workspace, selectedObject, transformMode, onTransformStart, onTransformChange)
            PanelSection.MATERIAL -> MaterialPanel(materialColor, metallic, roughness, textureName, onColorChange, onAddTexture, onMetallicChange, onRoughnessChange)
            PanelSection.ANIMATION -> AnimationPanel(autoRotate, videoDuration, videoFps, onAutoRotateChange, onDurationChange, onFpsChange)
            PanelSection.EXPORT -> ExportPanel(videoResolution, onResolutionChange, isExporting, exportProgress, onExportGlb, onExportMp4)
        }
    }
}

@Composable
private fun ScenePanel(
    sceneSnapshot: List<StudioObject>,
    selectedId: Int,
    vertices: FloatArray,
    onSelect: (Int) -> Unit,
    onRemove: () -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(color = Color(0xFF253748), shape = RoundedCornerShape(10.dp)) {
            Icon(Icons.Filled.ViewInAr, contentDescription = null, modifier = Modifier.padding(10.dp), tint = Color(0xFF8CC8FF))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text("Scene Hierarchy", color = AstraText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Text("${sceneSnapshot.size} objects • active: ${sceneSnapshot.firstOrNull { it.id == selectedId }?.name ?: "None"}", color = AstraMuted, fontSize = 10.sp)
        }
        TextButton(onClick = onRemove, enabled = sceneSnapshot.size > 1, contentPadding = PaddingValues(horizontal = 8.dp)) {
            Text("Remove", fontSize = 9.sp)
        }
    }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(sceneSnapshot, key = { it.id }) { item ->
            val active = item.id == selectedId
            Surface(
                modifier = Modifier.clickable { onSelect(item.id) },
                color = if (active) Color(0xFF245B49) else Color(0xFF263342),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, if (active) AstraAccent else Color(0xFF334253))
            ) {
                Text(item.name, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), color = if (active) AstraAccent else AstraText, fontSize = 9.sp)
            }
        }
    }
    HorizontalDivider(color = Color(0xFF2A3949))
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        MiniStat("OBJECTS", sceneSnapshot.size.toString())
        MiniStat("TRIANGLES", (vertices.size / 18).toString())
        MiniStat("MATERIALS", "1")
        MiniStat("ANIMATIONS", "0")
    }
}

@Composable
private fun MiniStat(label: String, value: String) {
    Column {
        Text(value, color = AstraText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        Text(label, color = AstraMuted, fontSize = 8.sp)
    }
}

@Composable
private fun ToolsPanel(
    workspace: Workspace,
    selectedObject: StudioObject,
    transformMode: String,
    onTransformStart: () -> Unit,
    onTransformChange: (StudioObject) -> Unit
) {
    when (workspace) {
        Workspace.MODEL -> {
            Text("OBJECT TRANSFORM • ${transformMode}", color = AstraMuted, fontSize = 9.sp)
            when (transformMode) {
                "MOVE" -> {
                    TransformAxisSlider("X", selectedObject.positionX, -5f..5f, onTransformStart) { onTransformChange(selectedObject.copy(positionX = it)) }
                    TransformAxisSlider("Y", selectedObject.positionY, -5f..5f, onTransformStart) { onTransformChange(selectedObject.copy(positionY = it)) }
                    TransformAxisSlider("Z", selectedObject.positionZ, -5f..5f, onTransformStart) { onTransformChange(selectedObject.copy(positionZ = it)) }
                }
                "ROTATE" -> {
                    TransformAxisSlider("X°", selectedObject.rotationX, -180f..180f, onTransformStart) { onTransformChange(selectedObject.copy(rotationX = it)) }
                    TransformAxisSlider("Y°", selectedObject.rotationY, -180f..180f, onTransformStart) { onTransformChange(selectedObject.copy(rotationY = it)) }
                    TransformAxisSlider("Z°", selectedObject.rotationZ, -180f..180f, onTransformStart) { onTransformChange(selectedObject.copy(rotationZ = it)) }
                }
                "SCALE" -> {
                    TransformAxisSlider("X", selectedObject.scaleX, 0.1f..3f, onTransformStart) { onTransformChange(selectedObject.copy(scaleX = it)) }
                    TransformAxisSlider("Y", selectedObject.scaleY, 0.1f..3f, onTransformStart) { onTransformChange(selectedObject.copy(scaleY = it)) }
                    TransformAxisSlider("Z", selectedObject.scaleZ, 0.1f..3f, onTransformStart) { onTransformChange(selectedObject.copy(scaleZ = it)) }
                }
                else -> Text("Pilih MOVE, ROTATE, atau SCALE untuk mengubah objek aktif: ${selectedObject.name}.", color = AstraText, fontSize = 10.sp)
            }
            Text("Vertex / Edge / Face editing, extrude, bevel, and loop cut are not active yet.", color = AstraMuted, fontSize = 8.sp)
        }
        Workspace.SCULPT -> {
            Text("SCULPT TOOLKIT", color = AstraMuted, fontSize = 9.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Draw", "Clay", "Smooth", "Grab", "Crease").forEach { StatusPill(it, false) }
            }
            Text("Brush panel is staged; dynamic topology, remesh and brush deformation are not active in this build.", color = AstraMuted, fontSize = 9.sp)
        }
        Workspace.UV -> {
            Text("UV WORKSPACE", color = AstraMuted, fontSize = 9.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Unwrap", "Seams", "Pack", "Pin").forEach { StatusPill(it, false) }
            }
            Text("UV editor and texture-coordinate editing are planned; GLB currently writes procedural base UVs.", color = AstraMuted, fontSize = 9.sp)
        }
        Workspace.MATERIAL -> Text("Material workspace: use the Material panel below to edit PBR values.", color = AstraMuted, fontSize = 9.sp)
        Workspace.ANIMATION -> Text("Animation workspace: use the Timeline panel below for turntable export settings.", color = AstraMuted, fontSize = 9.sp)
        Workspace.RENDER -> Text("Render workspace: use Export to generate a GLB model or MP4 turntable.", color = AstraMuted, fontSize = 9.sp)
    }
}

@Composable
private fun TransformAxisSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onEditStart: () -> Unit,
    onChange: (Float) -> Unit
) {
    var trackingSlider by remember { mutableStateOf(false) }
    var numericText by remember(value) { mutableStateOf(String.format(java.util.Locale.US, "%.2f", value)) }
    val keyboard = LocalSoftwareKeyboardController.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = AstraMuted, fontSize = 9.sp, modifier = Modifier.width(24.dp))
        Slider(
            value = value.coerceIn(range),
            onValueChange = { next ->
                if (!trackingSlider) {
                    onEditStart()
                    trackingSlider = true
                }
                onChange(next)
            },
            onValueChangeFinished = { trackingSlider = false },
            valueRange = range,
            modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(thumbColor = AstraAccent, activeTrackColor = AstraAccent)
        )
        OutlinedTextField(
            value = numericText,
            onValueChange = { input ->
                if (input.length <= 12 && input.matches(Regex("-?\\d*([,\\.]\\d*)?"))) numericText = input
            },
            modifier = Modifier.width(72.dp).height(54.dp),
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(color = AstraText, fontSize = 10.sp, textAlign = TextAlign.End),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                val parsed = numericText.replace(",", ".").toFloatOrNull()
                if (parsed != null && parsed.isFinite()) {
                    onEditStart()
                    val clamped = parsed.coerceIn(range)
                    onChange(clamped)
                    numericText = String.format(java.util.Locale.US, "%.2f", clamped)
                } else {
                    numericText = String.format(java.util.Locale.US, "%.2f", value)
                }
                keyboard?.hide()
            }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = AstraAccent,
                unfocusedBorderColor = Color(0xFF405164),
                focusedTextColor = AstraText,
                unfocusedTextColor = AstraText,
                cursorColor = AstraAccent
            )
        )
    }
}

@Composable
private fun StatusPill(label: String, active: Boolean) {
    Surface(color = if (active) Color(0xFF245B49) else Color(0xFF263342), shape = RoundedCornerShape(7.dp)) {
        Text(label, modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp), color = if (active) AstraAccent else AstraMuted, fontSize = 9.sp)
    }
}

@Composable
private fun MaterialPanel(
    color: Color,
    metallic: Float,
    roughness: Float,
    textureName: String,
    onColorChange: (Color) -> Unit,
    onAddTexture: () -> Unit,
    onMetallicChange: (Float) -> Unit,
    onRoughnessChange: (Float) -> Unit
) {
    val palette = listOf(
        Color(0xFF8ED7B5), Color(0xFF7EA7E8), Color(0xFFE5B86C),
        Color(0xFFDA8792), Color(0xFFB49CEB), Color(0xFFB8C4D1), Color(0xFF353D49)
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("BASE COLOR", color = AstraMuted, fontSize = 9.sp)
        palette.forEach { swatch ->
            Box(
                modifier = Modifier.size(24.dp).clip(CircleShape)
                    .background(swatch)
                    .clickable { onColorChange(swatch) }
                    .then(if (swatch == color) Modifier.background(Color.Transparent, CircleShape) else Modifier)
            ) {
                if (swatch == color) Box(Modifier.align(Alignment.Center).size(8.dp).clip(CircleShape).background(Color.White))
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("METALLIC", color = AstraMuted, fontSize = 9.sp, modifier = Modifier.width(68.dp))
        Slider(value = metallic, onValueChange = onMetallicChange, modifier = Modifier.weight(1f), colors = SliderDefaults.colors(thumbColor = AstraAccent, activeTrackColor = AstraAccent))
        Text("${(metallic * 100).toInt()}%", color = AstraText, fontSize = 9.sp, modifier = Modifier.width(34.dp))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("ROUGHNESS", color = AstraMuted, fontSize = 9.sp, modifier = Modifier.width(68.dp))
        Slider(value = roughness, onValueChange = onRoughnessChange, modifier = Modifier.weight(1f), colors = SliderDefaults.colors(thumbColor = AstraAccent, activeTrackColor = AstraAccent))
        Text("${(roughness * 100).toInt()}%", color = AstraText, fontSize = 9.sp, modifier = Modifier.width(34.dp))
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(modifier = Modifier.weight(1f)) {
            Text("BASE COLOR TEXTURE", color = AstraMuted, fontSize = 9.sp)
            Text(textureName, color = AstraText, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        OutlinedButton(onClick = onAddTexture, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)) {
            Text("Import PNG/JPG", fontSize = 9.sp)
        }
    }
    Text("Image ditanam ke GLB dan memakai UV dasar otomatis. Texture painting / UV unwrapping belum aktif.", color = AstraMuted, fontSize = 8.sp)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AnimationPanel(
    autoRotate: Boolean,
    duration: Float,
    fps: Int,
    onAutoRotateChange: (Boolean) -> Unit,
    onDurationChange: (Float) -> Unit,
    onFpsChange: (Int) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Turntable preview", color = AstraText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Text("Rotate the active model in the viewport.", color = AstraMuted, fontSize = 9.sp)
        }
        Switch(checked = autoRotate, onCheckedChange = onAutoRotateChange)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("VIDEO LENGTH", color = AstraMuted, fontSize = 9.sp, modifier = Modifier.width(90.dp))
        Slider(value = duration, onValueChange = onDurationChange, valueRange = 3f..20f, steps = 16, modifier = Modifier.weight(1f), colors = SliderDefaults.colors(thumbColor = AstraAccent, activeTrackColor = AstraAccent))
        Text("${duration.toInt()}s", color = AstraText, fontSize = 10.sp, modifier = Modifier.width(28.dp))
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("FPS", color = AstraMuted, fontSize = 9.sp)
        listOf(24, 30, 60).forEach { value ->
            FilterChip(selected = fps == value, onClick = { onFpsChange(value) }, label = { Text(value.toString(), fontSize = 9.sp) })
        }
        Spacer(Modifier.weight(1f))
        Text("Timeline keyframes: next milestone", color = AstraMuted, fontSize = 8.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExportPanel(
    resolution: String,
    onResolutionChange: (String) -> Unit,
    isExporting: Boolean,
    progress: Float,
    onExportGlb: () -> Unit,
    onExportMp4: () -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ExportCard(
            title = "GLB 2.0",
            subtitle = "Mesh • normals • UV • PBR • texture • hierarchy",
            icon = Icons.Filled.ViewInAr,
            modifier = Modifier.weight(1f),
            onClick = onExportGlb,
            enabled = !isExporting
        )
        ExportCard(
            title = "MP4 Video",
            subtitle = "H.264 • 720p/1080p • silent turntable",
            icon = Icons.Filled.Movie,
            modifier = Modifier.weight(1f),
            onClick = onExportMp4,
            enabled = !isExporting
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        Text("VIDEO SIZE", color = AstraMuted, fontSize = 9.sp)
        listOf("720p", "1080p").forEach { value ->
            FilterChip(selected = resolution == value, onClick = { onResolutionChange(value) }, label = { Text(value, fontSize = 9.sp) }, enabled = !isExporting)
        }
        Spacer(Modifier.weight(1f))
        Text("MP4 saves through Android file picker", color = AstraMuted, fontSize = 8.sp)
    }
    if (isExporting) {
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = AstraAccent)
        Text("Rendering ${(progress * 100).toInt()}%", color = AstraText, fontSize = 9.sp)
    }
}

@Composable
private fun ExportCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier.clickable(enabled = enabled, onClick = onClick),
        color = Color(0xFF223342),
        shape = RoundedCornerShape(11.dp),
        border = BorderStroke(1.dp, Color(0xFF3A5061))
    ) {
        Row(Modifier.padding(9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, contentDescription = null, tint = AstraAccent, modifier = Modifier.size(22.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = AstraText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, color = AstraMuted, fontSize = 8.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = AstraMuted, modifier = Modifier.size(14.dp))
        }
    }
}

@Composable
private fun BottomPanelNavigation(selected: PanelSection, onSelect: (PanelSection) -> Unit) {
    val items = listOf(
        Triple(PanelSection.SCENE, "Scene", Icons.Filled.AccountTree),
        Triple(PanelSection.TOOLS, "Tools", Icons.Filled.Brush),
        Triple(PanelSection.MATERIAL, "Material", Icons.Filled.Tune),
        Triple(PanelSection.ANIMATION, "Animate", Icons.Filled.Movie),
        Triple(PanelSection.EXPORT, "Export", Icons.Filled.Download)
    )
    Row(
        modifier = Modifier.fillMaxWidth().background(Color(0xFF121B25)).navigationBarsPadding()
            .padding(horizontal = 4.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEach { (section, label, icon) ->
            val active = selected == section
            Column(
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).clickable { onSelect(section) }.padding(vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Icon(icon, contentDescription = label, tint = if (active) AstraAccent else AstraMuted, modifier = Modifier.size(19.dp))
                Text(label, color = if (active) AstraAccent else AstraMuted, fontSize = 9.sp)
            }
        }
    }
}

private fun createSceneSnapshot(
    assetName: String,
    objects: List<StudioObject>,
    color: Color,
    metallic: Float,
    roughness: Float,
    textureBase64: String?,
    textureMimeType: String?
): String {
    val nodes = JSONArray()
    objects.forEach { item ->
        nodes.put(JSONObject().apply {
            put("name", item.name)
            put("kind", item.kind)
            put("parentIndex", JSONObject.NULL)
            put("translation", JSONArray().put(item.positionX.toDouble()).put(item.positionY.toDouble()).put(item.positionZ.toDouble()))
            put("rotation", eulerToQuaternion(item.rotationX, item.rotationY, item.rotationZ))
            put("scale", JSONArray().put(item.scaleX.toDouble()).put(item.scaleY.toDouble()).put(item.scaleZ.toDouble()))
            put("materialIndex", 0)
        })
    }
    val material = JSONObject().apply {
        put("name", "Astra PBR Surface")
        put("baseColor", JSONArray().put(color.red.toDouble()).put(color.green.toDouble()).put(color.blue.toDouble()).put(color.alpha.toDouble()))
        put("metallic", metallic.toDouble())
        put("roughness", roughness.toDouble())
        put("doubleSided", false)
        if (!textureBase64.isNullOrBlank() && !textureMimeType.isNullOrBlank()) {
            put("baseColorTextureBase64", textureBase64)
            put("baseColorTextureMimeType", textureMimeType)
        }
    }
    return JSONObject().apply {
        put("assetName", assetName)
        put("nodes", nodes)
        put("materials", JSONArray().put(material))
        put("animations", JSONArray())
    }.toString()
}


private fun eulerToQuaternion(xDegrees: Float, yDegrees: Float, zDegrees: Float): JSONArray {
    val halfX = Math.toRadians(xDegrees.toDouble()) * 0.5
    val halfY = Math.toRadians(yDegrees.toDouble()) * 0.5
    val halfZ = Math.toRadians(zDegrees.toDouble()) * 0.5
    val sx = kotlin.math.sin(halfX); val cx = kotlin.math.cos(halfX)
    val sy = kotlin.math.sin(halfY); val cy = kotlin.math.cos(halfY)
    val sz = kotlin.math.sin(halfZ); val cz = kotlin.math.cos(halfZ)
    return JSONArray()
        .put(sx * cy * cz - cx * sy * sz)
        .put(cx * sy * cz + sx * cy * sz)
        .put(cx * cy * sz - sx * sy * cz)
        .put(cx * cy * cz + sx * sy * sz)
}

private fun buildPreviewVertices(native: NativeBridge, objects: List<StudioObject>): FloatArray {
    val combined = ArrayList<Float>()
    objects.forEach { item ->
        val vertices = native.nativePrimitiveVertices(item.kind)
        val rx = Math.toRadians(item.rotationX.toDouble())
        val ry = Math.toRadians(item.rotationY.toDouble())
        val rz = Math.toRadians(item.rotationZ.toDouble())
        val sx = kotlin.math.sin(rx).toFloat(); val cx = kotlin.math.cos(rx).toFloat()
        val sy = kotlin.math.sin(ry).toFloat(); val cy = kotlin.math.cos(ry).toFloat()
        val sz = kotlin.math.sin(rz).toFloat(); val cz = kotlin.math.cos(rz).toFloat()
        var index = 0
        while (index + 5 < vertices.size) {
            var x = vertices[index] * item.scaleX
            var y = vertices[index + 1] * item.scaleY
            var z = vertices[index + 2] * item.scaleZ
            // Apply X, then Y, then Z Euler rotation, matching the exported quaternion convention.
            val y1 = y * cx - z * sx
            val z1 = y * sx + z * cx
            y = y1; z = z1
            val x2 = x * cy + z * sy
            val z2 = -x * sy + z * cy
            x = x2; z = z2
            val x3 = x * cz - y * sz
            val y3 = x * sz + y * cz
            x = x3; y = y3
            combined.add(x + item.positionX)
            combined.add(y + item.positionY)
            combined.add(z + item.positionZ)
            combined.add(vertices[index + 3])
            combined.add(vertices[index + 4])
            combined.add(vertices[index + 5])
            index += 6
        }
    }
    return combined.toFloatArray()
}
