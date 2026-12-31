package com.dylnezx.matcha.animator.ui.newproject

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dylnezx.matcha.animator.data.project.DEFAULT_PROJECT_NAME
import com.dylnezx.matcha.animator.ui.editor.common.CanvasBackgroundSelectorSection
import com.dylnezx.matcha.animator.ui.editor.common.DEFAULT_CANVAS_BACKGROUND_COLOR
import com.dylnezx.matcha.animator.ui.editor.common.SnappingSlider
import com.dylnezx.matcha.animator.ui.editor.common.TypeableValueChip
import kotlin.math.abs
import kotlin.math.roundToInt

enum class AspectRatioPreset(
    val label: String,
    val ratioW: Int,
    val ratioH: Int,
    val buttonWidth: Dp,
    val buttonHeight: Dp
) {
    RATIO_9_16("9:16", 9, 16, 27.dp, 48.dp),
    RATIO_1_1("1:1", 1, 1, 40.dp, 40.dp),
    RATIO_16_9("16:9", 16, 9, 56.dp, 31.5.dp),
    RATIO_4_3("4:3", 4, 3, 48.dp, 36.dp);

    val aspect: Float get() = ratioW.toFloat() / ratioH.toFloat()
}

private fun roundToEvenPx(value: Double): Int {
    val rounded = value.roundToInt().coerceAtLeast(2)
    return if (rounded % 2 == 0) rounded else rounded + 1
}

fun computeDimensionsForAspectRatio(
    ratioW: Int,
    ratioH: Int,
    shortSide: Int
): Pair<Int, Int> {
    val safeW = ratioW.coerceAtLeast(1)
    val safeH = ratioH.coerceAtLeast(1)
    val safeShort = roundToEvenPx(shortSide.toDouble())
    return if (safeW >= safeH) {
        val w = roundToEvenPx(safeShort.toDouble() * safeW.toDouble() / safeH.toDouble())
        w to safeShort
    } else {
        val h = roundToEvenPx(safeShort.toDouble() * safeH.toDouble() / safeW.toDouble())
        safeShort to h
    }
}

fun detectAspectRatioPreset(width: Int, height: Int): AspectRatioPreset? {
    if (width <= 0 || height <= 0) return null
    val currentAspect = width.toFloat() / height.toFloat()
    return AspectRatioPreset.entries.firstOrNull { preset ->
        abs(currentAspect - preset.aspect) <= 0.015f
    }
}

private enum class NewProjectTab {
    BLANK,
    TEMPLATE
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewProjectMenu(
    viewModel: NewProjectViewModel,
    onProjectCreated: (String) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val defaultProjectName by viewModel.defaultProjectName.collectAsStateWithLifecycle()
    val defaultStammerName by viewModel.defaultStammerName.collectAsStateWithLifecycle()
    val stammerUiState by viewModel.stammerUiState.collectAsStateWithLifecycle()

    var activeTab by remember { mutableStateOf(NewProjectTab.BLANK) }
    var showStammerSetup by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.refreshDefaultProjectName()
    }

    if (showStammerSetup) {
        StammerTemplateSetupScreen(
            defaultProjectName = defaultStammerName,
            uiState = stammerUiState,
            onBack = {
                viewModel.resetStammerState()
                showStammerSetup = false
            },
            onGenerate = { name, carrierUri, modulatorUri, config ->
                viewModel.exportStammerVideo(
                    context = context,
                    name = name,
                    carrierVideoUri = carrierUri,
                    modulatorUri = modulatorUri,
                    config = config
                )
            },
            onCancel = { viewModel.cancelStammer() },
            onDismissError = { viewModel.resetStammerState() },
            onDismissComplete = { viewModel.resetStammerState() }
        )
        return
    }

    if (activeTab == NewProjectTab.TEMPLATE) {
        BackHandler { activeTab = NewProjectTab.BLANK }
        Scaffold(
            topBar = {
                Surface(
                    color = MaterialTheme.colorScheme.background,
                    modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars)
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                            }
                            Text(
                                "New Project",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                        }
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant,
                            thickness = 1.dp
                        )
                    }
                }
            },
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing
        ) { padding ->
            Column(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
            ) {
                NewProjectModeTabs(
                    activeTab = activeTab,
                    onTabSelected = { activeTab = it },
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
                TemplateGalleryContent(
                    onSelectStammer = {
                        viewModel.resetStammerState()
                        showStammerSetup = true
                    }
                )
            }
        }
        return
    }

    CanvasSetupScreen(
        defaultProjectName = defaultProjectName,
        onBack = onBack,
        onCreate = { projectName, width, height, fps, backgroundColor ->
            viewModel.createProject(
                name = projectName,
                width = width,
                height = height,
                fps = fps,
                backgroundColor = backgroundColor,
                onSuccess = onProjectCreated
            )
        },
        headerSlot = {
            NewProjectModeTabs(
                activeTab = activeTab,
                onTabSelected = { activeTab = it }
            )
        }
    )
}

@Composable
private fun NewProjectModeTabs(
    activeTab: NewProjectTab,
    onTabSelected: (NewProjectTab) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            listOf(
                NewProjectTab.BLANK to "Blank",
                NewProjectTab.TEMPLATE to "Template"
            ).forEach { (tab, label) ->
                val selected = tab == activeTab
                Surface(
                    shape = RoundedCornerShape(7.dp),
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .clickable { onTabSelected(tab) }
                        .testTag(if (tab == NewProjectTab.BLANK) "new_project_tab_blank" else "new_project_tab_template")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CanvasSetupScreen(
    onBack: () -> Unit,
    onCreate: (name: String, width: Int, height: Int, fps: Int, backgroundColor: Int) -> Unit,
    defaultProjectName: String = DEFAULT_PROJECT_NAME,
    headerSlot: (@Composable () -> Unit)? = null
) {
    var projectName by remember { mutableStateOf(defaultProjectName) }
    var hasEditedProjectName by remember { mutableStateOf(false) }
    LaunchedEffect(defaultProjectName) {
        if (!hasEditedProjectName) {
            projectName = defaultProjectName
        }
    }
    var selectedRatio by remember { mutableStateOf<AspectRatioPreset?>(AspectRatioPreset.RATIO_9_16) }
    var width by remember { mutableIntStateOf(1080) }
    var height by remember { mutableIntStateOf(1920) }
    var fps by remember { mutableFloatStateOf(24f) }
    var backgroundColor by remember { mutableIntStateOf(DEFAULT_CANVAS_BACKGROUND_COLOR) }

    Scaffold(
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.background,
                modifier = Modifier.windowInsetsPadding(WindowInsets.statusBars)
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                        Text(
                            "Canvas Setup",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        thickness = 1.dp
                    )
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (headerSlot != null) {
                headerSlot()
            }
            OutlinedTextField(
                value = projectName,
                onValueChange = {
                    projectName = it
                    hasEditedProjectName = true
                },
                label = { Text("Project Name") },
                textStyle = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("project_name_input"),
                singleLine = true
            )

            Text(
                "Aspect Ratio & Size",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onBackground
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("aspect_ratio_presets_row"),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AspectRatioPreset.entries.forEach { preset ->
                    val isSelected = selectedRatio == preset || detectAspectRatioPreset(width, height) == preset
                    AspectRatioButton(
                        preset = preset,
                        isSelected = isSelected,
                        onClick = {
                            selectedRatio = preset
                            val targetShortSide = minOf(width, height).takeIf { it >= 16 } ?: 1080
                            val (newW, newH) = computeDimensionsForAspectRatio(
                                ratioW = preset.ratioW,
                                ratioH = preset.ratioH,
                                shortSide = targetShortSide
                            )
                            width = newW
                            height = newH
                        }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = width.toString(),
                    onValueChange = { raw ->
                        val nextW = raw.toIntOrNull() ?: 0
                        width = nextW
                        selectedRatio = detectAspectRatioPreset(nextW, height)
                    },
                    label = { Text("Width (px)") },
                    textStyle = MaterialTheme.typography.labelSmall.copy(fontSize = 13.sp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("width_input"),
                    singleLine = true
                )
                OutlinedTextField(
                    value = height.toString(),
                    onValueChange = { raw ->
                        val nextH = raw.toIntOrNull() ?: 0
                        height = nextH
                        selectedRatio = detectAspectRatioPreset(width, nextH)
                    },
                    label = { Text("Height (px)") },
                    textStyle = MaterialTheme.typography.labelSmall.copy(fontSize = 13.sp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("height_input"),
                    singleLine = true
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Framerate",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onBackground
                )
                TypeableValueChip(
                    value = fps,
                    label = "Framerate",
                    range = 8f..240f,
                    unit = "FPS",
                    snapToInt = true,
                    onValueCommitted = { fps = it }
                )
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item { FramerateChip(24, fps.toInt()) { fps = it.toFloat() } }
                item { FramerateChip(30, fps.toInt()) { fps = it.toFloat() } }
                item { FramerateChip(60, fps.toInt()) { fps = it.toFloat() } }
                item { FramerateChip(120, fps.toInt()) { fps = it.toFloat() } }
                item { FramerateChip(240, fps.toInt()) { fps = it.toFloat() } }
            }
            SnappingSlider(
                value = fps,
                onValueChange = { fps = it },
                valueRange = 8f..240f,
                paramName = "Framerate",
                customSnapPoints = listOf(12f, 24f, 25f, 30f, 50f, 60f, 120f, 240f),
                snapToInt = true,
                modifier = Modifier.height(30.dp)
            )

            CanvasBackgroundSelectorSection(
                backgroundColor = backgroundColor,
                onBackgroundColorChange = { backgroundColor = it },
                previewWidth = width.coerceAtLeast(1),
                previewHeight = height.coerceAtLeast(1),
                showAspectPreview = true,
                compact = true
            )

            Button(
                onClick = {
                    val finalW = if (width > 0) width else 1080
                    val finalH = if (height > 0) height else 1920
                    val finalName = if (projectName.isNotBlank()) projectName else defaultProjectName
                    onCreate(finalName, finalW, finalH, fps.toInt(), backgroundColor)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("create_project_button"),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("Create Project", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
fun AspectRatioButton(
    preset: AspectRatioPreset,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(6.dp)
    val containerColor = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
    val borderColor = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val borderWidth = if (isSelected) 2.dp else 1.dp
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .clip(shape)
            .clickable(onClick = onClick)
            .testTag("ratio_preset_${preset.label}"),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .width(preset.buttonWidth)
                .height(preset.buttonHeight)
                .clip(shape)
                .background(containerColor)
                .border(BorderStroke(borderWidth, borderColor), shape)
                .testTag("ratio_shape_${preset.label}"),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = preset.label,
                color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                fontSize = 10.sp,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
fun FramerateChip(fpsVal: Int, currentFps: Int, onClick: (Int) -> Unit) {
    val isSelected = fpsVal == currentFps
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            1.dp,
            if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .clickable { onClick(fpsVal) }
    ) {
        Text(
            text = "$fpsVal fps",
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            color = if (isSelected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium
        )
    }
}

