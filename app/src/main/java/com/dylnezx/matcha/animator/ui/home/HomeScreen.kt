package com.dylnezx.matcha.animator.ui.home

import android.provider.OpenableColumns
import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.MovieCreation
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dylnezx.matcha.animator.data.db.entities.ProjectEntity
import com.dylnezx.matcha.animator.data.model.Layer
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import com.dylnezx.matcha.animator.data.project.ProjectThumbnailCache
import com.dylnezx.matcha.animator.data.project.import.ImportReport
import com.dylnezx.matcha.animator.ui.editor.relink.RelinkMediaDialog
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onNewProject: () -> Unit,
    onOpenProject: (String) -> Unit
) {
    val context = LocalContext.current
    val projects by viewModel.projects.collectAsState()
    var selectedProjectForAction by remember { mutableStateOf<ProjectEntity?>(null) }
    var projectToDelete by remember { mutableStateOf<ProjectEntity?>(null) }
    var projectToRename by remember { mutableStateOf<ProjectEntity?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var projectToExport by remember { mutableStateOf<ProjectEntity?>(null) }

    var showImportInfoDialog by remember { mutableStateOf(false) }
    var latestImportProject by remember { mutableStateOf<ProjectEntity?>(null) }
    var latestImportReport by remember { mutableStateOf<ImportReport?>(null) }
    var projectToRelink by remember { mutableStateOf<Pair<ProjectEntity, List<Layer>>?>(null) }

    val supportedImportMimeTypes = remember {
        arrayOf(
            "*/*",
            "application/octet-stream",
            "application/json",
            "text/plain"
        )
    }

    // File Picker Launcher for Importing Matcha Project (.mcha, .json)
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            try {
                var fileName = uri.lastPathSegment ?: "imported_project"
                context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIndex != -1 && cursor.moveToFirst()) {
                        val name = cursor.getString(nameIndex)
                        if (!name.isNullOrBlank()) fileName = name
                    }
                }

                viewModel.importProjectUri(
                    context = context,
                    uri = uri,
                    fileName = fileName,
                    onSuccess = { imported, report ->
                        latestImportProject = imported
                        latestImportReport = report
                    },
                    onError = { err ->
                        Log.e("HomeScreen", "Failed to import project: $err")
                        Toast.makeText(context, "Failed to import project: $err", Toast.LENGTH_LONG).show()
                    }
                )
            } catch (e: Exception) {
                Log.e("HomeScreen", "Error reading project file", e)
                Toast.makeText(context, "Error reading file: ${e.localizedMessage}", Toast.LENGTH_LONG).show()
            }
        }
    }

    // File Exporter Launcher for Exporting packed .mcha Project Archive (project + used media)
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val target = projectToExport
        if (uri != null && target != null) {
            projectToExport = null
            Toast.makeText(context, "Packing \"${target.name}.mcha\"…", Toast.LENGTH_SHORT).show()
            viewModel.exportProjectToUri(
                context = context,
                entity = target,
                outputUri = uri,
                onComplete = { result ->
                    val message = when {
                        result.missingMediaUris.isNotEmpty() ->
                            "Exported \"${target.name}.mcha\" (${result.packedMediaCount} media packed, ${result.missingMediaUris.size} unavailable)."
                        result.packedMediaCount > 0 ->
                            "Exported \"${target.name}.mcha\" with ${result.packedMediaCount} media file(s)."
                        else ->
                            "Project \"${target.name}.mcha\" exported successfully!"
                    }
                    Toast.makeText(context, message, Toast.LENGTH_LONG).show()
                },
                onError = { err ->
                    Toast.makeText(context, "Failed to export .mcha project: $err", Toast.LENGTH_LONG).show()
                }
            )
        } else {
            projectToExport = null
        }
    }

    Scaffold(
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
            ) {
                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                "MchaEditor",
                                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    },
                    actions = {
                        OutlinedButton(
                            onClick = { showImportInfoDialog = true },
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .padding(end = 12.dp)
                                .heightIn(min = 48.dp)
                                .testTag("import_project_button_topbar")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FileOpen,
                                contentDescription = "Import project",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                "Import",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onBackground
                    )
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
            }
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = onNewProject,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                shape = RoundedCornerShape(14.dp),
                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
                modifier = Modifier.testTag("new_project_fab")
            ) {
                Icon(Icons.Filled.Add, contentDescription = "New Project")
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(horizontal = 20.dp)
        ) {
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Projects",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = if (projects.size == 1) "1 file" else "${projects.size} files",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(12.dp))

            if (projects.isEmpty()) {
                val frameOutline = MaterialTheme.colorScheme.outlineVariant
                val accent = MaterialTheme.colorScheme.primary
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(bottom = 84.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .border(1.dp, frameOutline, RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 28.dp, vertical = 24.dp)
                    ) {
                        Canvas(modifier = Modifier.size(width = 96.dp, height = 64.dp)) {
                            val stroke = Stroke(width = 2f)
                            drawRoundRect(
                                color = frameOutline,
                                topLeft = Offset(8f, 6f),
                                size = Size(size.width - 16f, size.height - 12f),
                                cornerRadius = CornerRadius(10f, 10f),
                                style = stroke
                            )
                            val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                            drawLine(
                                color = accent.copy(alpha = 0.45f),
                                start = Offset(size.width / 2f, 14f),
                                end = Offset(size.width / 2f, size.height - 14f),
                                strokeWidth = 1.5f,
                                pathEffect = dash
                            )
                            drawLine(
                                color = accent.copy(alpha = 0.45f),
                                start = Offset(16f, size.height / 2f),
                                end = Offset(size.width - 16f, size.height / 2f),
                                strokeWidth = 1.5f,
                                pathEffect = dash
                            )
                            drawCircle(
                                color = accent,
                                radius = 4f,
                                center = Offset(size.width / 2f, size.height / 2f)
                            )
                        }
                        Spacer(modifier = Modifier.height(18.dp))
                        Text(
                            "No projects yet",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            "Tap + to start a blank canvas or export with the Stammer template.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                        OutlinedButton(
                            onClick = { showImportInfoDialog = true },
                            border = BorderStroke(1.dp, frameOutline),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("import_project_button_empty")
                        ) {
                            Text("Import .mcha file")
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 88.dp)
                ) {
                    items(projects, key = { it.id }) { project ->
                        ProjectListItem(
                            project = project,
                            onClick = { onOpenProject(project.id) },
                            onLongClick = { selectedProjectForAction = project }
                        )
                    }
                }
            }
        }
    }

    // Action Bottom Sheet on Long Press
    selectedProjectForAction?.let { project ->
        ModalBottomSheet(
            onDismissRequest = { selectedProjectForAction = null },
            sheetState = rememberModalBottomSheetState()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = project.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                val sdf = SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.getDefault())
                Text(
                    text = "Last edited: ${sdf.format(Date(project.lastEdited))}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                // Rename Project Option
                Surface(
                    onClick = {
                        val target = project
                        selectedProjectForAction = null
                        renameInput = target.name
                        projectToRename = target
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("home_action_rename_project_${project.id}")
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.Edit,
                            contentDescription = "Rename Project",
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(16.dp))
                        Text(
                            "Rename Project",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                // Duplicate / Copy Option
                Surface(
                    onClick = {
                        val target = project
                        selectedProjectForAction = null
                        viewModel.duplicateProject(target)
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.ContentCopy,
                            contentDescription = "Copy Project",
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(16.dp))
                        Text(
                            "Duplicate Project",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                // Relink Media Option
                Surface(
                    onClick = {
                        val target = project
                        selectedProjectForAction = null
                        try {
                            val parsed = ProjectSerializer.deserializeProject(
                                target.serializedData,
                                fallbackId = target.id,
                                fallbackName = target.name,
                                fallbackW = target.width,
                                fallbackH = target.height,
                                fallbackFps = target.fps
                            )
                            val layers = parsed.scenes.firstOrNull()?.layers ?: emptyList()
                            projectToRelink = Pair(target, layers)
                        } catch (e: Exception) {
                            Log.e("HomeScreen", "Error loading project layers for relinking", e)
                            Toast.makeText(context, "Could not load project layers: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.Link,
                            contentDescription = "Relink Media",
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(16.dp))
                        Text(
                            "Relink Media",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                // Export Project Option (.mcha)
                Surface(
                    onClick = {
                        val target = project
                        selectedProjectForAction = null
                        projectToExport = target
                        val safeFileName = "${target.name.replace("\\s+".toRegex(), "_")}.mcha"
                        exportLauncher.launch(safeFileName)
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.FileDownload,
                            contentDescription = "Export Project",
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(16.dp))
                        Text(
                            "Export Project (.mcha)",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                // Delete Option
                Surface(
                    onClick = {
                        val target = project
                        selectedProjectForAction = null
                        projectToDelete = target
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.Delete,
                            contentDescription = "Delete Project",
                            tint = MaterialTheme.colorScheme.error
                        )
                        Spacer(modifier = Modifier.width(16.dp))
                        Text(
                            "Delete Project",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    // Delete Confirmation Dialog
    projectToDelete?.let { project ->
        AlertDialog(
            onDismissRequest = { projectToDelete = null },
            title = { Text("Delete Project?") },
            text = { Text("Are you sure you want to delete \"${project.name}\"? This action cannot be undone.") },
            confirmButton = {
                Button(
                    onClick = {
                        ProjectThumbnailCache.deleteProjectThumbnails(context, project.id)
                        viewModel.deleteProject(project.id)
                        projectToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { projectToDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Rename Project Dialog
    projectToRename?.let { project ->
        AlertDialog(
            onDismissRequest = { projectToRename = null },
            title = { Text("Rename Project") },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    label = { Text("Project Name") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("home_rename_project_input")
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val target = projectToRename
                        val name = renameInput.trim()
                        if (target != null && name.isNotBlank()) {
                            viewModel.renameProject(target.id, name)
                        }
                        projectToRename = null
                    },
                    modifier = Modifier.testTag("home_rename_project_confirm")
                ) {
                    Text("Rename")
                }
            },
            dismissButton = {
                TextButton(onClick = { projectToRename = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showImportInfoDialog) {
        ImportInfoDialog(
            onDismiss = { showImportInfoDialog = false },
            onProceedToFilePicker = {
                importLauncher.launch(supportedImportMimeTypes)
            }
        )
    }

    if (latestImportReport != null && latestImportProject != null) {
        ImportReportDialog(
            report = latestImportReport!!,
            importedProject = latestImportProject!!,
            onDismiss = {
                latestImportReport = null
                latestImportProject = null
            },
            onOpenProject = { id ->
                latestImportReport = null
                latestImportProject = null
                onOpenProject(id)
            },
            onRelinkMedia = {
                val entity = latestImportProject!!
                try {
                    val parsed = ProjectSerializer.deserializeProject(
                        entity.serializedData,
                        fallbackId = entity.id,
                        fallbackName = entity.name,
                        fallbackW = entity.width,
                        fallbackH = entity.height,
                        fallbackFps = entity.fps
                    )
                    val layers = parsed.scenes.firstOrNull()?.layers ?: emptyList()
                    projectToRelink = Pair(entity, layers)
                } catch (e: Exception) {
                    Log.e("HomeScreen", "Error deserializing project for relinking", e)
                }
                latestImportReport = null
                latestImportProject = null
            }
        )
    }

    projectToRelink?.let { (entity, layers) ->
        RelinkMediaDialog(
            layers = layers,
            onSave = { updatedLayers ->
                viewModel.updateProjectLayers(entity, updatedLayers) {
                    Toast.makeText(context, "Media relinked successfully!", Toast.LENGTH_SHORT).show()
                }
                projectToRelink = null
            },
            onDismiss = { projectToRelink = null }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ProjectListItem(
    project: ProjectEntity,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val context = LocalContext.current
    val outlineVariant = MaterialTheme.colorScheme.outlineVariant
    val primary = MaterialTheme.colorScheme.primary
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val dateText = remember(project.lastEdited) {
        SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(project.lastEdited))
    }
    val thumbnail by produceState<Bitmap?>(
        initialValue = ProjectThumbnailCache.getCached(project),
        key1 = project.id,
        key2 = project.lastEdited
    ) {
        value = ProjectThumbnailCache.getOrRenderThumbnail(context, project)
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Aspect-accurate rendered project thumbnail (wireframe fallback while loading)
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(surfaceVariant)
                    .border(1.dp, outlineVariant, RoundedCornerShape(10.dp))
                    .testTag("project_thumbnail_${project.id}"),
                contentAlignment = Alignment.Center
            ) {
                val bmp = thumbnail
                if (bmp != null && !bmp.isRecycled) {
                    val safeW = bmp.width.coerceAtLeast(1).toFloat()
                    val safeH = bmp.height.coerceAtLeast(1).toFloat()
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "${project.name} thumbnail",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .padding(4.dp)
                            .aspectRatio(safeW / safeH, matchHeightConstraintsFirst = safeH > safeW)
                            .clip(RoundedCornerShape(5.dp))
                            .border(0.5.dp, outlineVariant, RoundedCornerShape(5.dp))
                    )
                } else {
                    Canvas(modifier = Modifier.fillMaxSize().padding(8.dp)) {
                        val safeW = project.width.coerceAtLeast(1).toFloat()
                        val safeH = project.height.coerceAtLeast(1).toFloat()
                        val aspect = safeW / safeH
                        val frameW: Float
                        val frameH: Float
                        if (aspect >= 1f) {
                            frameW = size.width
                            frameH = (size.width / aspect).coerceAtLeast(12f)
                        } else {
                            frameH = size.height
                            frameW = (size.height * aspect).coerceAtLeast(12f)
                        }
                        val left = (size.width - frameW) / 2f
                        val top = (size.height - frameH) / 2f
                        drawRoundRect(
                            color = primary.copy(alpha = 0.16f),
                            topLeft = Offset(left, top),
                            size = Size(frameW, frameH),
                            cornerRadius = CornerRadius(4f, 4f)
                        )
                        drawRoundRect(
                            color = primary.copy(alpha = 0.72f),
                            topLeft = Offset(left, top),
                            size = Size(frameW, frameH),
                            cornerRadius = CornerRadius(4f, 4f),
                            style = Stroke(width = 2f)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = project.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${project.width}×${project.height} · ${project.fps}fps",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = dateText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = onLongClick) {
                Icon(
                    Icons.Filled.MoreVert,
                    contentDescription = "Project options",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
