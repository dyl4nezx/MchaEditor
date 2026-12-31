package com.dylnezx.matcha.animator

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import com.dylnezx.matcha.animator.data.db.ProjectDao
import com.dylnezx.matcha.animator.data.db.entities.ProjectEntity
import com.dylnezx.matcha.animator.data.model.*
import com.dylnezx.matcha.animator.data.project.ProjectRepository
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import com.dylnezx.matcha.animator.engine.effects.EffectRegistry
import com.dylnezx.matcha.animator.engine.export.OpticalFlowInterpolator
import com.dylnezx.matcha.animator.engine.render.FrameRenderer
import androidx.compose.ui.unit.dp
import com.dylnezx.matcha.animator.ui.editor.DrawerTile
import com.dylnezx.matcha.animator.ui.editor.EditorBottomControlPanel
import com.dylnezx.matcha.animator.ui.editor.EditorViewModel
import com.dylnezx.matcha.animator.ui.editor.LayoutDrawer
import com.dylnezx.matcha.animator.ui.editor.computeEditorCanvasSize
import com.dylnezx.matcha.animator.ui.editor.timeline.TimelineView
import com.dylnezx.matcha.animator.ui.editor.timeline.applySnapping
import com.dylnezx.matcha.animator.ui.editor.timeline.snapTimelineScrubTime
import com.dylnezx.matcha.animator.ui.editor.transform.ColorFillPanel
import com.dylnezx.matcha.animator.ui.editor.transform.SpeedPanel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EditorLayoutAndEditingTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private class FakeProjectDao(initial: List<ProjectEntity> = emptyList()) : ProjectDao {
        private val store = MutableStateFlow(initial.associateBy { it.id })

        override fun getAllProjectsFlow(): Flow<List<ProjectEntity>> =
            store.map { it.values.sortedByDescending { e -> e.lastEdited } }

        override suspend fun getProjectById(id: String): ProjectEntity? = store.value[id]

        override suspend fun insertProject(project: ProjectEntity) {
            store.value = store.value + (project.id to project)
        }

        override suspend fun deleteProjectById(id: String) {
            store.value = store.value - id
        }
    }

    private fun createViewModelWithProject(project: Project): EditorViewModel {
        val entity = ProjectEntity(
            id = project.id,
            name = project.name,
            lastEdited = project.lastEdited,
            width = project.width,
            height = project.height,
            fps = project.fps,
            serializedData = ProjectSerializer.serializeProject(project)
        )
        val repo = ProjectRepository(FakeProjectDao(listOf(entity)))
        val vm = EditorViewModel(repo, project.id)
        val deadline = System.currentTimeMillis() + 3000L
        while (vm.project.value == null && System.currentTimeMillis() < deadline) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            Thread.sleep(10L)
        }
        return vm
    }

    @Test
    fun trimHeadTrimTailAndMoveLayerStartEndAdjustOffsetsChildrenAndUndo() {
        val shape = ShapeLayer(
            id = "shape_1",
            name = "Rect",
            transform = Transform(),
            shapeType = "rectangle",
            startTimeMs = 1000L,
            durationMs = 4000L
        )
        val media = MediaLayer(
            id = "media_1",
            name = "Clip",
            transform = Transform(),
            uri = "content://test/video.mp4",
            startTimeMs = 1000L,
            durationMs = 4000L,
            sourceOffsetMs = 200L,
            speedMultiplier = 1.5f
        )
        val audio = AudioLayer(
            id = "audio_1",
            name = "Loop",
            transform = Transform(),
            uri = "content://test/loop.wav",
            startTimeMs = 1000L,
            durationMs = 4000L,
            sourceOffsetMs = 100L,
            speedMultiplier = 1f,
            detectedBpm = 120f,
            syncToProjectBpm = true
        )
        val groupChild = ShapeLayer(
            id = "child_1",
            name = "Child",
            transform = Transform(),
            shapeType = "circle",
            startTimeMs = 1500L,
            durationMs = 2000L
        )
        val group = GroupLayer(
            id = "group_1",
            name = "Group 1",
            transform = Transform(),
            startTimeMs = 1000L,
            durationMs = 3000L,
            children = listOf(groupChild)
        )

        val project = Project(
            id = "proj_trim",
            name = "Trim Test",
            lastEdited = 1L,
            width = 1080,
            height = 1920,
            fps = 30,
            bpm = 150f,
            beatsAndMeasuresEnabled = true,
            scenes = listOf(Scene("s1", 5000L, listOf(shape, media, audio, group)))
        )

        val vm = createViewModelWithProject(project)

        // Invalid trim past clip end (for head) or before clip start (for tail) fails and returns false
        assertFalse(vm.trimHeadToPlayhead(shape, 5100L))
        assertFalse(vm.trimTailToPlayhead(shape, 900L))

        // Trim head before shape start extends shape head back (end stays 5000ms)
        assertTrue(vm.trimHeadToPlayhead(shape, 600L))
        val extendedShape = vm.project.value!!.scenes.first().layers.findLayerRecursive("shape_1") as ShapeLayer
        assertEquals(600L, extendedShape.startTimeMs)
        assertEquals(4400L, extendedShape.durationMs)
        vm.undo()

        // Trim head on media inside clip shifts sourceOffsetMs by deltaMs * speedMultiplier (1000 * 1.5 = 1500)
        assertTrue(vm.trimHeadToPlayhead(media, 2000L))
        val updatedMedia = vm.project.value!!.scenes.first().layers.findLayerRecursive("media_1") as MediaLayer
        assertEquals(2000L, updatedMedia.startTimeMs)
        assertEquals(3000L, updatedMedia.durationMs)
        assertEquals(1700L, updatedMedia.sourceOffsetMs)

        // Extend media head back when sourceOffsetMs has room (1700 >= 1000*1.5)
        assertTrue(vm.trimHeadToPlayhead(updatedMedia, 1000L))
        val reExtendedMedia = vm.project.value!!.scenes.first().layers.findLayerRecursive("media_1") as MediaLayer
        assertEquals(1000L, reExtendedMedia.startTimeMs)
        assertEquals(4000L, reExtendedMedia.durationMs)
        assertEquals(200L, reExtendedMedia.sourceOffsetMs)

        // When media has partial sourceOffsetMs (200 < 500*1.5), trimHeadToPlayhead clamps to source start (867ms, offset 0) without moving end (5000ms)
        assertTrue(vm.trimHeadToPlayhead(reExtendedMedia, 500L))
        val clampedMedia = vm.project.value!!.scenes.first().layers.findLayerRecursive("media_1") as MediaLayer
        assertEquals(867L, clampedMedia.startTimeMs)
        assertEquals(4133L, clampedMedia.durationMs)
        assertEquals(0L, clampedMedia.sourceOffsetMs)
        // Extending again when sourceOffsetMs == 0 returns false and never moves the clip
        assertFalse(vm.trimHeadToPlayhead(clampedMedia, 500L))

        // Undo restores back to 1000ms before trimming audio
        vm.undo()
        vm.undo()
        vm.undo()
        val restoredMedia = vm.project.value!!.scenes.first().layers.findLayerRecursive("media_1") as MediaLayer
        assertEquals(1000L, restoredMedia.startTimeMs)
        assertEquals(200L, restoredMedia.sourceOffsetMs)

        // Trim head on tempo-synced audio (150/120 = 1.25x -> 1000 * 1.25 = 1250)
        assertTrue(vm.trimHeadToPlayhead(audio, 2000L))
        val updatedAudio = vm.project.value!!.scenes.first().layers.findLayerRecursive("audio_1") as AudioLayer
        assertEquals(2000L, updatedAudio.startTimeMs)
        assertEquals(3000L, updatedAudio.durationMs)
        assertEquals(1350L, updatedAudio.sourceOffsetMs)

        // Trim tail on shape (both shrink and extend forward)
        assertTrue(vm.trimTailToPlayhead(shape, 3200L))
        val updatedShape = vm.project.value!!.scenes.first().layers.findLayerRecursive("shape_1") as ShapeLayer
        assertEquals(1000L, updatedShape.startTimeMs)
        assertEquals(2200L, updatedShape.durationMs)

        assertTrue(vm.trimTailToPlayhead(updatedShape, 4800L))
        val tailExtendedShape = vm.project.value!!.scenes.first().layers.findLayerRecursive("shape_1") as ShapeLayer
        assertEquals(1000L, tailExtendedShape.startTimeMs)
        assertEquals(3800L, tailExtendedShape.durationMs)

        // Move Group start shifts child layers proportionally, moveLayerEndTo aligns end to playhead
        assertTrue(vm.moveLayerStartTo(group, 2500L))
        val movedGroup = vm.project.value!!.scenes.first().layers.findLayerRecursive("group_1") as GroupLayer
        assertEquals(2500L, movedGroup.startTimeMs)
        assertEquals(3000L, movedGroup.children.first().startTimeMs)

        assertTrue(vm.moveLayerEndTo(movedGroup, 1000L))
        val clampedGroup = vm.project.value!!.scenes.first().layers.findLayerRecursive("group_1") as GroupLayer
        assertEquals(0L, clampedGroup.startTimeMs)
        assertEquals(500L, clampedGroup.children.first().startTimeMs)
    }

    @Test
    fun mutedVolumeVisibilityRenderingAndSerializerRoundTrip() {
        val audio = AudioLayer(
            id = "a1",
            name = "Track",
            transform = Transform(),
            uri = "content://audio",
            volume = 0.75f,
            isMuted = true
        )
        assertEquals(0f, effectiveVolume(audio), 0.0001f)
        val unmuted = audio.withMuted(false) as AudioLayer
        assertEquals(0.75f, effectiveVolume(unmuted), 0.0001f)
        assertEquals(0.75f, unmuted.volume, 0.0001f)

        val visibleShape = ShapeLayer(
            id = "s_vis",
            name = "Green Box",
            transform = Transform(
                positionX = listOf(Keyframe(0L, 100f)),
                positionY = listOf(Keyframe(0L, 100f))
            ),
            shapeType = "rectangle",
            fillColor = Color.GREEN,
            isVisible = true,
            durationMs = 2000L
        )
        val hiddenShape = visibleShape.withVisible(false) as ShapeLayer
        assertFalse(hiddenShape.isVisible)

        val bmpHidden = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        FrameRenderer.renderFrame(
            canvas = Canvas(bmpHidden),
            layers = listOf(hiddenShape),
            curTimeMs = 500L,
            projWidth = 200,
            projHeight = 200,
            backgroundColor = Color.BLACK
        )
        assertEquals(Color.BLACK, bmpHidden.getPixel(100, 100))

        val bmpVisible = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        FrameRenderer.renderFrame(
            canvas = Canvas(bmpVisible),
            layers = listOf(visibleShape),
            curTimeMs = 500L,
            projWidth = 200,
            projHeight = 200,
            backgroundColor = Color.BLACK
        )
        assertEquals(Color.GREEN, bmpVisible.getPixel(100, 100))

        val marker = TimelineMarker(id = "m1", timeMs = 1250L, durationMs = 400L, label = "Drop")
        val proj = Project(
            id = "p_ser",
            name = "Ser",
            lastEdited = 10L,
            width = 1080,
            height = 1920,
            fps = 30,
            scenes = listOf(Scene("sc", 5000L, listOf(audio, hiddenShape))),
            markers = listOf(marker)
        )
        val json = ProjectSerializer.serializeProject(proj)
        val roundTripped = ProjectSerializer.deserializeProject(json, "p_ser", "Ser", 1080, 1920, 30)
        assertEquals(listOf(marker), roundTripped.markers)
        val rtAudio = roundTripped.scenes.first().layers.findLayerRecursive("a1") as AudioLayer
        val rtShape = roundTripped.scenes.first().layers.findLayerRecursive("s_vis") as ShapeLayer
        assertTrue(rtAudio.isMuted)
        assertEquals(0.75f, rtAudio.volume, 0.001f)
        assertFalse(rtShape.isVisible)
    }

    @Test
    fun markerCrudAndSnappingWorkWhenBeatsIsOff() {
        val project = Project(
            id = "proj_markers",
            name = "Markers",
            lastEdited = 1L,
            width = 1080,
            height = 1920,
            fps = 30,
            beatsAndMeasuresEnabled = false,
            scenes = listOf(Scene("s1", 5000L, emptyList()))
        )
        val vm = createViewModelWithProject(project)
        val added = vm.addMarker(timeMs = 1500L, durationMs = 300L, label = "Chorus")
        assertNotNull(added)
        assertEquals(1, vm.project.value!!.markers.size)

        vm.updateMarker(added!!.id, label = "Hook")
        assertEquals("Hook", vm.project.value!!.markers.first().label)

        val markers = vm.project.value!!.markers
        // Snap scrub & clip edge to marker even with Beats OFF
        val (scrubSnapped, _) = snapTimelineScrubTime(
            rawMs = 1525L,
            totalDurationMs = 5000L,
            beatsAndMeasuresEnabled = false,
            bpm = 120f,
            pxPerMs = 0.2f,
            snapEnabled = true,
            markers = markers
        )
        assertEquals(1500L, scrubSnapped)

        val edgeSnapped = applySnapping(
            timeMs = 1520L,
            fps = 30,
            beatsAndMeasuresEnabled = false,
            bpm = 120f,
            pxPerMs = 0.2f,
            snapEnabled = true,
            markers = markers
        )
        assertEquals(1500L, edgeSnapped)

        vm.deleteMarker(added.id)
        assertTrue(vm.project.value!!.markers.isEmpty())
        vm.undo()
        assertEquals(1, vm.project.value!!.markers.size)
        vm.clearAllMarkers()
        assertTrue(vm.project.value!!.markers.isEmpty())
    }

    @Test
    fun dropShadowIsInternalAndRendersShadowPixelsOnCpuCanvas() {
        assertTrue(EffectRegistry.DESCRIPTORS.none { it.id == "DropShadow" })
        val effect = EffectRegistry.getVisualEffect("DropShadow")
        assertNotNull(effect)
        effect!!.setParameter("offsetX", 12f)
        effect.setParameter("offsetY", 12f)
        effect.setParameter("blur", 4f)
        effect.setParameter("opacity", 0.9f)
        effect.setColorParameter("color", Color.RED)

        val src = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        val c = Canvas(src)
        val paint = android.graphics.Paint().apply { color = Color.WHITE }
        c.drawRect(20f, 20f, 44f, 44f, paint)

        val out = effect.applyCpu(src)
        // Shadow shifted by +12,+12 covers (48, 48) where original rect didn't reach
        val shadowPixel = out.getPixel(48, 48)
        assertTrue("Expected shadow alpha > 0 at (48,48), got ${Color.alpha(shadowPixel)}", Color.alpha(shadowPixel) > 0)
        // Center stays white
        assertEquals(Color.WHITE, out.getPixel(32, 32))
    }

    @Test
    fun layoutDrawerTileMatrixAndControlBarInteractionsWork() {
        val shape = ShapeLayer(id = "s1", name = "Rectangle 1", transform = Transform(), shapeType = "rectangle")
        val audio = AudioLayer(id = "a1", name = "Audio 1", transform = Transform(), uri = "content://a")
        val media = MediaLayer(id = "m1", name = "Media 1", transform = Transform(), uri = "content://m")
        val text = TextLayer(id = "t1", name = "Text 1", transform = Transform(), text = "Hi")
        val midi = MidiNoteLayer(id = "mid1", name = "MIDI 1", transform = Transform())
        val model3d = Model3DLayer(id = "d1", name = "Model 1", transform = Transform(), objUri = "content://obj")
        val group = GroupLayer(id = "g1", name = "Group 1", transform = Transform(), children = listOf(shape))

        var selectedLayer by mutableStateOf<Layer?>(shape)
        var forceAddMode by mutableStateOf(false)
        var activeTile by mutableStateOf<DrawerTile?>(null)
        var beatsEnabled by mutableStateOf(false)
        var clipEditMode by mutableStateOf(true)
        var undoCount = 0
        var redoCount = 0
        var toggleCount = 0

        composeTestRule.setContent {
            MaterialTheme {
                EditorBottomControlPanel(
                    beatsEnabled = beatsEnabled,
                    bpm = 128f,
                    pxPerMs = 0.05f,
                    isDrawerOpen = true,
                    canUndo = true,
                    canRedo = false,
                    onBeatsToggle = { beatsEnabled = it },
                    onBpmChange = {},
                    onToggleDrawer = { toggleCount++ },
                    onUndo = { undoCount++ },
                    onRedo = { redoCount++ }
                ) {
                    LayoutDrawer(
                        selectedLayer = selectedLayer,
                        forceAddMode = forceAddMode,
                        activeTile = activeTile,
                        currentTimeMs = 1000L,
                        durationMs = 5000L,
                        projectBpm = 128f,
                        beatsEnabled = beatsEnabled,
                        availableLayers = listOfNotNull(selectedLayer),
                        markers = emptyList(),
                        pxPerMs = 0.05f,
                        scrollMs = 0L,
                        onSelectTile = { activeTile = it },
                        onSetForceAddMode = { forceAddMode = it },
                        onCloseDrawer = {},
                        onSeek = {},
                        onScrollChange = {},
                        onEnableBeats = { beatsEnabled = true },
                        onLayerUpdated = {},
                        onTransformChanged = { _, _ -> },
                        onImportedMidiWithBpm = { _, _ -> },
                        onDeleteLayer = {},
                        onTrimHeadToPlayhead = { true },
                        onTrimTailToPlayhead = { true },
                        onMoveLayerStartTo = { true },
                        onMoveLayerEndTo = { true },
                        onSplitLayer = {},
                        onAddPhotoVideo = {},
                        onAdd3DModel = {},
                        onAddAudio = {},
                        onAddMidi = {},
                        onAddShapes = {},
                        onAddText = {}
                    )
                }
            }
        }

        // Control bar assertions
        composeTestRule.onNodeWithTag("beats_and_measures_switch").performClick()
        assertTrue(beatsEnabled)
        composeTestRule.onNodeWithTag("bpm_value_text").assertIsDisplayed()
        composeTestRule.onNodeWithTag("timeline_grid_resolution_hint").assertIsDisplayed()
        composeTestRule.onNodeWithTag("editor_undo_button").performClick()
        assertEquals(1, undoCount)
        composeTestRule.onNodeWithTag("editor_redo_button").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("layout_drawer_toggle_button").performClick()
        assertEquals(1, toggleCount)

        // ShapeLayer: Color&Fill, Border&Shadow, Blending, Move&Transform, EditContent, Effects enabled; Mute & Audio effects disabled
        composeTestRule.onNodeWithTag("drawer_tile_color_fill").assertIsEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_border_shadow").assertIsEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_blending_opacity").assertIsEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_move_transform").assertIsEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_edit_content").assertIsEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_effects").assertIsEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_audio_transform").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_audio_effects").assertIsNotEnabled()

        // AudioLayer: Speed, Start, Split, End, Audio Transform, Audio effects enabled; visual tiles disabled
        composeTestRule.runOnUiThread { selectedLayer = audio }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("drawer_tile_audio_transform").assertIsEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_audio_effects").assertIsEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_color_fill").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_border_shadow").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_move_transform").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_effects").assertIsNotEnabled()

        // MediaLayer: Audio Transform, Border&Shadow, Blending, Move&Transform, Audio effects, Effects enabled; Color&Fill & EditContent disabled
        composeTestRule.runOnUiThread { selectedLayer = media }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("drawer_tile_audio_transform").assertIsEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_border_shadow").assertIsEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_move_transform").assertIsEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_audio_effects").assertIsEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_effects").assertIsEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_color_fill").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_edit_content").assertIsNotEnabled()

        // TextLayer, MidiNoteLayer, Model3DLayer, GroupLayer spot checks
        composeTestRule.runOnUiThread { selectedLayer = text }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("drawer_tile_color_fill").assertIsEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_edit_content").assertIsEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_audio_transform").assertIsNotEnabled()

        composeTestRule.runOnUiThread { selectedLayer = midi }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("drawer_tile_audio_transform").assertIsEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_edit_content").assertIsEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_audio_effects").assertIsEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_effects").assertIsNotEnabled()

        composeTestRule.runOnUiThread { selectedLayer = model3d }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("drawer_tile_color_fill").assertIsEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_edit_content").assertIsEnabled()

        composeTestRule.runOnUiThread { selectedLayer = group }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("drawer_tile_border_shadow").assertIsEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_color_fill").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("drawer_tile_edit_content").assertIsNotEnabled()

        // Clicking '+' switches to Add Mode and '<' returns to Edit Mode
        composeTestRule.onNodeWithTag("drawer_switch_to_add_button").performClick()
        composeTestRule.onNodeWithTag("drawer_add_photo_video").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_add_3d").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_add_audio").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_add_midi").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_add_shapes").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_add_text").assertIsDisplayed()

        composeTestRule.onNodeWithTag("drawer_add_back_button").performClick()
        composeTestRule.onNodeWithTag("compact_strip_layer_bar").assertIsDisplayed()

        // Verify Clip move/trim toggle in TimelineView
        composeTestRule.runOnUiThread { selectedLayer = shape }
    }

    @Test
    fun audioTransformTileOpensAudioControlsAndMuteToggle() {
        var audioLayer by mutableStateOf<Layer>(
            AudioLayer(id = "a1", name = "Audio 1", transform = Transform(), uri = "content://a")
        )
        var activeTile by mutableStateOf<DrawerTile?>(null)

        composeTestRule.setContent {
            MaterialTheme {
                EditorBottomControlPanel(
                    beatsEnabled = false,
                    bpm = 120f,
                    pxPerMs = 0.05f,
                    isDrawerOpen = true,
                    canUndo = false,
                    canRedo = false,
                    onBeatsToggle = {},
                    onBpmChange = {},
                    onToggleDrawer = {},
                    onUndo = {},
                    onRedo = {}
                ) {
                    LayoutDrawer(
                        selectedLayer = audioLayer,
                        forceAddMode = false,
                        activeTile = activeTile,
                        currentTimeMs = 1000L,
                        durationMs = 5000L,
                        projectBpm = 120f,
                        beatsEnabled = false,
                        availableLayers = listOf(audioLayer),
                        markers = emptyList(),
                        pxPerMs = 0.05f,
                        scrollMs = 0L,
                        onSelectTile = { activeTile = it },
                        onSetForceAddMode = {},
                        onCloseDrawer = {},
                        onSeek = {},
                        onScrollChange = {},
                        onEnableBeats = {},
                        onLayerUpdated = { audioLayer = it },
                        onTransformChanged = { _, _ -> },
                        onImportedMidiWithBpm = { _, _ -> },
                        onDeleteLayer = {},
                        onTrimHeadToPlayhead = { true },
                        onTrimTailToPlayhead = { true },
                        onMoveLayerStartTo = { true },
                        onMoveLayerEndTo = { true },
                        onSplitLayer = {},
                        onAddPhotoVideo = {},
                        onAdd3DModel = {},
                        onAddAudio = {},
                        onAddMidi = {},
                        onAddShapes = {},
                        onAddText = {}
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("drawer_tile_audio_transform").performClick()
        composeTestRule.waitForIdle()

        assertEquals(DrawerTile.AUDIO_TRANSFORM, activeTile)
        composeTestRule.onNodeWithTag("audio_transform_mute_toggle").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        assertTrue(audioLayer.isMuted)

        composeTestRule.onNodeWithTag("transform_pitch_slider").assertExists()
        composeTestRule.onNodeWithTag("transform_pan_slider").assertExists()
    }

    @Test
    fun timelineSnapToggleNearPlaybackUpdatesState() {
        var snapEnabled by mutableStateOf(true)
        composeTestRule.setContent {
            MaterialTheme {
                TimelineView(
                    layers = listOf(ShapeLayer(id = "s1", name = "Rect", transform = Transform(), shapeType = "rectangle")),
                    selectedLayerId = "s1",
                    durationMs = 5000L,
                    showBeatsControlsInToolbar = false,
                    snapEnabledState = snapEnabled,
                    onSnapEnabledChange = { snapEnabled = it }
                )
            }
        }
        composeTestRule.onNodeWithTag("timeline_clip_edit_toggle").assertDoesNotExist()
        composeTestRule.onNodeWithTag("timeline_snap_toggle").assertIsDisplayed().performClick()
        assertFalse(snapEnabled)
        composeTestRule.onNodeWithTag("timeline_snap_toggle").performClick()
        assertTrue(snapEnabled)
    }

    @Test
    fun splitSpeedMediaAndBpmSyncedAudioAdjustsSourceOffsetByRate() {
        val media = MediaLayer(
            id = "m_fast",
            name = "Fast Video",
            transform = Transform(),
            uri = "content://test/video.mp4",
            startTimeMs = 0L,
            durationMs = 4000L,
            sourceOffsetMs = 100L,
            speedMultiplier = 1.5f
        )
        val audio = AudioLayer(
            id = "a_sync",
            name = "Beat Loop",
            transform = Transform(),
            uri = "content://test/loop.wav",
            startTimeMs = 0L,
            durationMs = 4000L,
            sourceOffsetMs = 200L,
            speedMultiplier = 1.0f,
            detectedBpm = 120f,
            syncToProjectBpm = true
        )
        val project = Project(
            id = "p_split_rate",
            name = "Split Rate",
            lastEdited = 1L,
            width = 1080,
            height = 1920,
            fps = 30,
            bpm = 150f,
            beatsAndMeasuresEnabled = true,
            scenes = listOf(Scene("s1", 4000L, listOf(media, audio)))
        )
        val vm = createViewModelWithProject(project)

        val secondMediaId = vm.splitLayer(media, 1000L)
        assertNotNull(secondMediaId)
        val secondAudioId = vm.splitLayer(audio, 1000L)
        assertNotNull(secondAudioId)

        val layers = vm.project.value!!.scenes.first().layers
        val m1 = layers.findLayerRecursive("m_fast") as MediaLayer
        val m2 = layers.findLayerRecursive(secondMediaId!!) as MediaLayer
        assertEquals(1000L, m1.durationMs)
        assertEquals(100L, m1.sourceOffsetMs)
        assertEquals(1000L, m2.startTimeMs)
        assertEquals(3000L, m2.durationMs)
        assertEquals(1600L, m2.sourceOffsetMs) // 100 + 1000 * 1.5

        val a1 = layers.findLayerRecursive("a_sync") as AudioLayer
        val a2 = layers.findLayerRecursive(secondAudioId!!) as AudioLayer
        assertEquals(1000L, a1.durationMs)
        assertEquals(200L, a1.sourceOffsetMs)
        assertEquals(1000L, a2.startTimeMs)
        assertEquals(3000L, a2.durationMs)
        assertEquals(1450L, a2.sourceOffsetMs) // 200 + 1000 * (150/120 = 1.25)
    }

    @Test
    fun splitShapeLayerRebasesTransformEffectShapeAndBezierKeyframesContinuously() {
        val kfs = listOf(Keyframe(0L, 0f), Keyframe(2000L, 200f))
        val pathStart = com.dylnezx.matcha.animator.engine.vector.BezierPath.createDefaultPath().toJson()
        val pathEnd = com.dylnezx.matcha.animator.engine.vector.BezierPath(
            knots = mutableListOf(
                com.dylnezx.matcha.animator.engine.vector.BezierKnot(android.graphics.PointF(100f, 100f)),
                com.dylnezx.matcha.animator.engine.vector.BezierKnot(android.graphics.PointF(300f, 100f)),
                com.dylnezx.matcha.animator.engine.vector.BezierKnot(android.graphics.PointF(200f, 300f))
            ),
            isClosed = true
        ).toJson()
        val shape = ShapeLayer(
            id = "s_anim_split",
            name = "Morph Shape",
            startTimeMs = 1000L,
            durationMs = 2000L,
            transform = Transform(
                positionX = kfs,
                animatedProperties = setOf("position")
            ),
            effects = listOf(
                EffectModel(
                    id = "eff1",
                    type = "Gaussian Blur",
                    params = mapOf("radius" to listOf(Keyframe(0L, 0f), Keyframe(2000L, 40f)))
                )
            ),
            shapeType = "VECTOR",
            shapeParams = mapOf("cornerRadius" to listOf(Keyframe(0L, 10f), Keyframe(2000L, 50f))),
            bezierPathData = pathStart,
            bezierPathKeyframes = listOf(Keyframe(0L, pathStart), Keyframe(2000L, pathEnd))
        )
        val project = Project(
            id = "p_shape_split",
            name = "Shape Split",
            lastEdited = 1L,
            width = 1080,
            height = 1920,
            fps = 30,
            scenes = listOf(Scene("s1", 3000L, listOf(shape)))
        )
        val vm = createViewModelWithProject(project)
        val secondId = vm.splitLayer(shape, 1800L) // cutMs = 800L -> 40% through
        assertNotNull(secondId)

        val layers = vm.project.value!!.scenes.first().layers
        val firstHalf = layers.findLayerRecursive("s_anim_split") as ShapeLayer
        val secondHalf = layers.findLayerRecursive(secondId!!) as ShapeLayer

        // Just before split (1799ms -> local 799) vs at split on second half (1800ms -> local 0)
        val xBefore = com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator.evaluateFloat(
            firstHalf.transform.positionX, getEffectTime(firstHalf, 1799L), 0f
        )
        val xAtSplit = com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator.evaluateFloat(
            secondHalf.transform.positionX, getEffectTime(secondHalf, 1800L), 0f
        )
        assertEquals(80f, xAtSplit, 0.01f)
        assertEquals(xAtSplit, xBefore, 0.25f)

        // End of second half (3000ms -> local 1200) still reaches original 200f
        val xEnd = com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator.evaluateFloat(
            secondHalf.transform.positionX, getEffectTime(secondHalf, 3000L), 0f
        )
        assertEquals(200f, xEnd, 0.01f)

        // Effects & shapeParams rebased seamlessly
        val effAtSplit = com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator.evaluateFloat(
            secondHalf.effects.first().params["radius"]!!, getEffectTime(secondHalf, 1800L), 0f
        )
        assertEquals(16f, effAtSplit, 0.01f)
        val paramAtSplit = com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator.evaluateFloat(
            secondHalf.shapeParams["cornerRadius"]!!, getEffectTime(secondHalf, 1800L), 0f
        )
        assertEquals(26f, paramAtSplit, 0.01f)

        // Bezier path rebased at t=0 on second half
        assertEquals(2, secondHalf.bezierPathKeyframes.size)
        assertEquals(0L, secondHalf.bezierPathKeyframes[0].timeMs)
        assertEquals(1200L, secondHalf.bezierPathKeyframes[1].timeMs)
    }

    @Test
    fun splitModel3DLayerRebasesPoseKeyframesContinuously() {
        val model = Model3DLayer(
            id = "m3d_1",
            name = "Cube",
            transform = Transform(),
            objUri = "content://cube.obj",
            startTimeMs = 500L,
            durationMs = 2000L,
            rotX = listOf(Keyframe(0L, 0f), Keyframe(2000L, 180f)),
            rotY = listOf(Keyframe(0L, -30f), Keyframe(2000L, 90f)),
            animated3DProperties = setOf("rotX", "rotY")
        )
        val project = Project(
            id = "p_3d_split",
            name = "3D Split",
            lastEdited = 1L,
            width = 1080,
            height = 1920,
            fps = 30,
            scenes = listOf(Scene("s1", 2500L, listOf(model)))
        )
        val vm = createViewModelWithProject(project)
        val secondId = vm.splitLayer(model, 1500L) // cutMs = 1000L
        assertNotNull(secondId)

        val second = vm.project.value!!.scenes.first().layers.findLayerRecursive(secondId!!) as Model3DLayer
        assertEquals(90f, second.rotX.first().value, 0.01f)
        assertEquals(0L, second.rotX.first().timeMs)
        assertEquals(1000L, second.rotX.last().timeMs)
        assertEquals(30f, second.rotY.first().value, 0.01f)
    }

    @Test
    fun splitAtBoundaryOrTinyFragmentIsRejectedWithoutUndoEntry() {
        val shape = ShapeLayer(
            id = "s_bound",
            name = "Box",
            transform = Transform(),
            shapeType = "rectangle",
            startTimeMs = 1000L,
            durationMs = 1000L
        )
        val project = Project(
            id = "p_split_reject",
            name = "Reject",
            lastEdited = 1L,
            width = 1080,
            height = 1920,
            fps = 30, // minLayerDurationMs = max(50, 33) = 50ms
            scenes = listOf(Scene("s1", 2000L, listOf(shape)))
        )
        val vm = createViewModelWithProject(project)

        assertEquals(null, vm.splitLayer(shape, 1000L))
        assertEquals(null, vm.splitLayer(shape, 2000L))
        assertEquals(null, vm.splitLayer(shape, 1020L)) // < 50ms first half
        assertEquals(null, vm.splitLayer(shape, 1980L)) // < 50ms second half
        assertFalse(vm.canUndo.value)
        assertEquals(1, vm.project.value!!.scenes.first().layers.size)
    }

    @Test
    fun splitGroupLayerSplitsStraddlingChildrenAndDropsEmptyHalf() {
        val earlyChild = ShapeLayer(
            id = "c_early",
            name = "Early",
            transform = Transform(),
            shapeType = "rectangle",
            startTimeMs = 0L,
            durationMs = 800L
        )
        val straddlingChild = ShapeLayer(
            id = "c_straddle",
            name = "Straddle",
            transform = Transform(positionX = listOf(Keyframe(0L, 0f), Keyframe(1000L, 100f))),
            shapeType = "rectangle",
            startTimeMs = 500L,
            durationMs = 1000L
        )
        val lateChild = ShapeLayer(
            id = "c_late",
            name = "Late",
            transform = Transform(),
            shapeType = "rectangle",
            startTimeMs = 1200L,
            durationMs = 800L
        )
        val group = GroupLayer(
            id = "grp_1",
            name = "Group",
            transform = Transform(),
            startTimeMs = 0L,
            durationMs = 2000L,
            children = listOf(earlyChild, straddlingChild, lateChild)
        )
        val ctx = RetimeContext(bpm = 120f, beatsEnabled = false, fps = 30)
        var counter = 0
        val split = splitLayerAt(group, 1000L, ctx) { "gen_${++counter}" }
        assertNotNull(split)
        val firstGroup = split!!.firstHalf as GroupLayer
        val secondGroup = split.secondHalf as GroupLayer
        assertEquals(listOf("c_early", "c_straddle"), firstGroup.children.map { it.id })
        assertEquals(2, secondGroup.children.size)
        assertTrue(secondGroup.children.none { it.id == "c_early" || it.id == "c_straddle" || it.id == "c_late" })
        val splitStraddleSecond = secondGroup.children.first { it.startTimeMs == 1000L } as ShapeLayer
        assertEquals(50f, splitStraddleSecond.transform.positionX.first().value, 0.01f)

        // When all children are after splitTime, first half is empty and dropped cleanly
        val lateOnlyGroup = GroupLayer(
            id = "grp_late",
            name = "LateGroup",
            transform = Transform(),
            startTimeMs = 0L,
            durationMs = 2000L,
            children = listOf(lateChild)
        )
        val oneSidedSplit = splitLayerAt(lateOnlyGroup, 600L, ctx) { "gen_${++counter}" }
        assertNotNull(oneSidedSplit)
        assertEquals(null, oneSidedSplit!!.firstHalf)
        assertNotNull(oneSidedSplit.secondHalf)
    }

    @Test
    fun frameRendererRendersSplitBoundaryHalfOpenInterval() {
        val left = ShapeLayer(
            id = "left_box",
            name = "Red",
            transform = Transform(
                positionX = listOf(Keyframe(0L, 100f)),
                positionY = listOf(Keyframe(0L, 100f))
            ),
            shapeType = "rectangle",
            fillColor = Color.RED,
            startTimeMs = 0L,
            durationMs = 1000L
        )
        val right = ShapeLayer(
            id = "right_box",
            name = "Blue",
            transform = Transform(
                positionX = listOf(Keyframe(0L, 100f)),
                positionY = listOf(Keyframe(0L, 100f))
            ),
            shapeType = "rectangle",
            fillColor = Color.BLUE,
            startTimeMs = 1000L,
            durationMs = 1000L
        )

        val bmpAtSplit = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        FrameRenderer.renderFrame(
            canvas = Canvas(bmpAtSplit),
            layers = listOf(left, right),
            curTimeMs = 1000L,
            projWidth = 200,
            projHeight = 200,
            backgroundColor = Color.BLACK
        )
        // Only right_box is active at curTimeMs == 1000L (half-open [start, end))
        assertEquals(Color.BLUE, bmpAtSplit.getPixel(100, 100))

        val bmpAfterEnd = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        FrameRenderer.renderFrame(
            canvas = Canvas(bmpAfterEnd),
            layers = listOf(left, right),
            curTimeMs = 2000L,
            projWidth = 200,
            projHeight = 200,
            backgroundColor = Color.BLACK
        )
        assertEquals(Color.BLACK, bmpAfterEnd.getPixel(100, 100))
    }

    @Test
    fun trimTailIsNonDestructiveAndPreservesKeyframesBeyondNewEnd() {
        val shape = ShapeLayer(
            id = "s_tail",
            name = "TailBox",
            transform = Transform(
                positionX = listOf(Keyframe(0L, 0f), Keyframe(3000L, 300f)),
                animatedProperties = setOf("position")
            ),
            effects = listOf(
                EffectModel("e1", "Gaussian Blur", mapOf("radius" to listOf(Keyframe(0L, 0f), Keyframe(3000L, 30f))))
            ),
            shapeType = "rectangle",
            startTimeMs = 0L,
            durationMs = 4000L
        )
        val project = Project(
            id = "p_tail_nondestruct",
            name = "Tail NonDestruct",
            lastEdited = 1L,
            width = 1080,
            height = 1920,
            fps = 30,
            scenes = listOf(Scene("s1", 4000L, listOf(shape)))
        )
        val vm = createViewModelWithProject(project)

        assertTrue(vm.trimTailToPlayhead(shape, 2000L))
        val trimmed = vm.project.value!!.scenes.first().layers.findLayerRecursive("s_tail") as ShapeLayer
        assertEquals(2000L, trimmed.durationMs)
        assertEquals(3000L, trimmed.transform.positionX.last().timeMs)
        assertEquals(3000L, trimmed.effects.first().params["radius"]!!.last().timeMs)

        // Extend tail back out to 4000ms -> 3000ms keyframe is still intact and evaluates cleanly
        assertTrue(vm.trimTailToPlayhead(trimmed, 4000L))
        val reExtended = vm.project.value!!.scenes.first().layers.findLayerRecursive("s_tail") as ShapeLayer
        assertEquals(4000L, reExtended.durationMs)
        assertEquals(
            300f,
            com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator.evaluateFloat(
                reExtended.transform.positionX, getEffectTime(reExtended, 3000L), 0f
            ),
            0.01f
        )
    }

    @Test
    fun leftEdgeRetimeAdjustsSourceOffsetAndRebasesKeyframesToKeepWorldAnimationAligned() {
        val media = MediaLayer(
            id = "m_retime",
            name = "Clip",
            transform = Transform(
                positionX = listOf(Keyframe(0L, 0f), Keyframe(2000L, 200f)),
                animatedProperties = setOf("position")
            ),
            uri = "content://clip.mp4",
            startTimeMs = 1000L,
            durationMs = 3000L,
            sourceOffsetMs = 1000L,
            sourceDurationMs = 6000L
        )
        val ctx = RetimeContext(bpm = 120f, beatsEnabled = false, fps = 30)
        // Trim head in by +500ms -> start=1500, end=4000, duration=2500, sourceOffset=1500
        val res = retimeLayer(media, 1500L, 4000L, ctx)!!
        val trimmed = res.layer as MediaLayer
        assertEquals(1500L, trimmed.startTimeMs)
        assertEquals(2500L, trimmed.durationMs)
        assertEquals(1500L, trimmed.sourceOffsetMs)

        // At project time 2000ms (originally local 1000 -> 100f; now local 500 -> still 100f)
        val evalAt2000 = com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator.evaluateFloat(
            trimmed.transform.positionX, getEffectTime(trimmed, 2000L), 0f
        )
        assertEquals(100f, evalAt2000, 0.01f)
    }

    @Test
    fun extendHeadOnStillImageAndShapeSucceedsWhileVideoClampsAtSourceZero() {
        val still = MediaLayer(
            id = "m_img",
            name = "Photo.png",
            transform = Transform(),
            uri = "content://photo.png",
            startTimeMs = 1000L,
            durationMs = 2000L,
            sourceOffsetMs = 0L,
            isStillImage = true
        )
        val videoAtZero = MediaLayer(
            id = "m_vid",
            name = "Vid.mp4",
            transform = Transform(),
            uri = "content://vid.mp4",
            startTimeMs = 1000L,
            durationMs = 2000L,
            sourceOffsetMs = 0L,
            sourceDurationMs = 2000L,
            isStillImage = false
        )
        val project = Project(
            id = "p_still_head",
            name = "Still",
            lastEdited = 1L,
            width = 1080,
            height = 1920,
            fps = 30,
            scenes = listOf(Scene("s1", 3000L, listOf(still, videoAtZero)))
        )
        val vm = createViewModelWithProject(project)

        assertTrue(vm.trimHeadToPlayhead(still, 400L))
        val extStill = vm.project.value!!.scenes.first().layers.findLayerRecursive("m_img") as MediaLayer
        assertEquals(400L, extStill.startTimeMs)
        assertEquals(2600L, extStill.durationMs) // end stayed 3000L

        assertFalse(vm.trimHeadToPlayhead(videoAtZero, 400L))
        val unchangedVid = vm.project.value!!.scenes.first().layers.findLayerRecursive("m_vid") as MediaLayer
        assertEquals(1000L, unchangedVid.startTimeMs)
        assertEquals(2000L, unchangedVid.durationMs)
    }

    @Test
    fun extendTailOnFiniteVideoAndAudioClampsToSourceDurationWithoutMovingStart() {
        val video = MediaLayer(
            id = "m_fin",
            name = "Vid",
            transform = Transform(),
            uri = "content://vid.mp4",
            startTimeMs = 1000L,
            durationMs = 1500L,
            sourceOffsetMs = 500L,
            sourceDurationMs = 3000L, // remaining = 2500ms -> maxEnd = 3500ms
            isStillImage = false
        )
        val project = Project(
            id = "p_tail_clamp",
            name = "Tail Clamp",
            lastEdited = 1L,
            width = 1080,
            height = 1920,
            fps = 30,
            scenes = listOf(Scene("s1", 5000L, listOf(video)))
        )
        val vm = createViewModelWithProject(project)

        // Playhead at 5000ms exceeds source limit (3500ms); clamps duration to 2500ms and keeps startTimeMs at 1000ms
        assertTrue(vm.trimTailToPlayhead(video, 5000L))
        val clamped = vm.project.value!!.scenes.first().layers.findLayerRecursive("m_fin") as MediaLayer
        assertEquals(1000L, clamped.startTimeMs)
        assertEquals(2500L, clamped.durationMs)

        // Trying again at 5000ms now returns false instead of sliding startTimeMs
        assertFalse(vm.trimTailToPlayhead(clamped, 5000L))
    }

    @Test
    fun moveLayerPreservesAnimationAndSerializerMigratesV1AbsoluteKeyframesToV2Local() {
        val shape = ShapeLayer(
            id = "s_move",
            name = "Mover",
            transform = Transform(
                positionX = listOf(Keyframe(0L, 10f), Keyframe(1000L, 110f)),
                animatedProperties = setOf("position")
            ),
            shapeType = "rectangle",
            startTimeMs = 500L,
            durationMs = 2000L
        )
        val moved = moveLayerTiming(shape, 1500L) as ShapeLayer
        assertEquals(1500L, moved.startTimeMs)
        assertEquals(2000L, moved.durationMs)
        assertEquals(listOf(0L, 1000L), moved.transform.positionX.map { it.timeMs })
        // At 500ms into the moved clip (project 2000ms), evaluates halfway = 60f
        assertEquals(
            60f,
            com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator.evaluateFloat(
                moved.transform.positionX, getEffectTime(moved, 2000L), 0f
            ),
            0.01f
        )

        // Legacy v1 JSON (no schemaVersion) with absolute Transform + 3D keyframes on startTimeMs=1000L layer
        val v1Json = """
            {
              "id": "p_v1",
              "name": "Legacy V1",
              "width": 1080,
              "height": 1920,
              "fps": 30,
              "scenes": [{
                "id": "s1",
                "durationMs": 4000,
                "layers": [{
                  "type": "Model3DLayer",
                  "id": "m1",
                  "name": "Obj",
                  "startTimeMs": 1000,
                  "durationMs": 2000,
                  "objUri": "content://a.obj",
                  "transform": {
                    "positionX": [{"t": 1000, "v": 0.0}, {"t": 2000, "v": 100.0}],
                    "animatedProperties": ["position"]
                  },
                  "rotX": [{"t": 1000, "v": 0.0}, {"t": 3000, "v": 90.0}],
                  "animated3DProperties": ["rotX"]
                }]
              }]
            }
        """.trimIndent()
        val migrated = ProjectSerializer.deserializeProject(v1Json, "p_v1", "Legacy V1", 1080, 1920, 30)
        val migratedLayer = migrated.scenes.first().layers.first() as Model3DLayer
        assertEquals(listOf(0L, 1000L), migratedLayer.transform.positionX.map { it.timeMs })
        assertEquals(listOf(0L, 2000L), migratedLayer.rotX.map { it.timeMs })
        assertEquals(
            50f,
            com.dylnezx.matcha.animator.engine.timeline.KeyframeInterpolator.evaluateFloat(
                migratedLayer.transform.positionX, getEffectTime(migratedLayer, 1500L), 0f
            ),
            0.01f
        )
    }

    @Test
    fun splitUndoRedoRoundTripRestoresExactIdsAndDurations() {
        val shape = ShapeLayer(
            id = "s_undo",
            name = "Box",
            transform = Transform(),
            shapeType = "rectangle",
            startTimeMs = 0L,
            durationMs = 3000L
        )
        val project = Project(
            id = "p_split_undo",
            name = "Split Undo",
            lastEdited = 1L,
            width = 1080,
            height = 1920,
            fps = 30,
            scenes = listOf(Scene("s1", 3000L, listOf(shape)))
        )
        val vm = createViewModelWithProject(project)

        val secondId = vm.splitLayer(shape, 1200L)
        assertNotNull(secondId)
        assertEquals(2, vm.project.value!!.scenes.first().layers.size)

        vm.undo()
        val afterUndo = vm.project.value!!.scenes.first().layers
        assertEquals(1, afterUndo.size)
        assertEquals("s_undo", afterUndo.first().id)
        assertEquals(3000L, afterUndo.first().durationMs)

        vm.redo()
        val afterRedo = vm.project.value!!.scenes.first().layers
        assertEquals(listOf("s_undo", secondId!!), afterRedo.map { it.id })
        assertEquals(listOf(1200L, 1800L), afterRedo.map { it.durationMs })
    }

    @Test
    fun computeEditorCanvasSizeCapsPortraitToSquareHeight() {
        // Tall portrait phone (e.g. Pixel w411dp-h915dp with ~800dp available below TopAppBar)
        val (sqW, sqH) = computeEditorCanvasSize(411.dp, 800.dp, 1f)
        val (portW, portH) = computeEditorCanvasSize(411.dp, 800.dp, 9f / 16f)
        val (wideW, wideH) = computeEditorCanvasSize(411.dp, 800.dp, 16f / 9f)
        val (tallW, tallH) = computeEditorCanvasSize(411.dp, 800.dp, 9f / 20f)

        assertEquals(sqW.value, sqH.value, 0.01f)
        assertEquals(sqH.value, portH.value, 0.01f)
        assertEquals(9f / 16f, portW.value / portH.value, 0.005f)
        assertEquals(sqH.value, tallH.value, 0.01f)
        assertEquals(9f / 20f, tallW.value / tallH.value, 0.005f)
        assertEquals(379f, wideW.value, 0.01f)
        assertEquals(16f / 9f, wideW.value / wideH.value, 0.005f)

        // Compact phone
        val (_, smallSqH) = computeEditorCanvasSize(360.dp, 650.dp, 1f)
        val (smallPortW, smallPortH) = computeEditorCanvasSize(360.dp, 650.dp, 9f / 16f)
        assertEquals(smallSqH.value, smallPortH.value, 0.01f)
        assertEquals(9f / 16f, smallPortW.value / smallPortH.value, 0.005f)

        // Tablet / landscape
        val (_, tabSqH) = computeEditorCanvasSize(960.dp, 600.dp, 1f)
        val (tabPortW, tabPortH) = computeEditorCanvasSize(960.dp, 600.dp, 9f / 16f)
        assertEquals(tabSqH.value, tabPortH.value, 0.01f)
        assertEquals(9f / 16f, tabPortW.value / tabPortH.value, 0.005f)

        // Open drawer reserves more height for playback + timeline + tile grid while still capping 9:16 to 1:1
        val (_, openSqH) = computeEditorCanvasSize(411.dp, 800.dp, 1f, isDrawerOpen = true)
        val (openPortW, openPortH) = computeEditorCanvasSize(411.dp, 800.dp, 9f / 16f, isDrawerOpen = true)
        assertTrue("Expected open drawer canvas height to be shorter than closed", openSqH.value < sqH.value)
        assertEquals(openSqH.value, openPortH.value, 0.01f)
        assertEquals(9f / 16f, openPortW.value / openPortH.value, 0.005f)
    }

    @Test
    fun drawerKeepsPlaybackTimelineAndTileGridVisibleTogether() {
        val media = MediaLayer(
            id = "m_play",
            name = "YTDown.com_YouTube_Klask",
            transform = Transform(),
            uri = "content://video",
            durationMs = 5800L
        )
        var isDrawerOpen by mutableStateOf(false)
        var activeTile by mutableStateOf<DrawerTile?>(null)

        composeTestRule.setContent {
            MaterialTheme {
                Column(modifier = Modifier.fillMaxSize()) {
                    EditorBottomControlPanel(
                        beatsEnabled = false,
                        bpm = 120f,
                        pxPerMs = 0.05f,
                        isDrawerOpen = isDrawerOpen,
                        canUndo = true,
                        canRedo = false,
                        onBeatsToggle = {},
                        onBpmChange = {},
                        onToggleDrawer = { isDrawerOpen = !isDrawerOpen },
                        onUndo = {},
                        onRedo = {},
                        fillAvailableHeight = true,
                        modifier = Modifier.fillMaxWidth().weight(1f)
                    ) {
                        val showTileGrid = isDrawerOpen && activeTile == null
                        TimelineView(
                            layers = listOf(media),
                            selectedLayerId = media.id,
                            durationMs = 5800L,
                            currentTimeMs = 0L,
                            isPlaying = false,
                            showBeatsControlsInToolbar = false,
                            compactMode = isDrawerOpen,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(if (!isDrawerOpen) 1f else if (showTileGrid) 0.45f else 0.36f)
                        )
                        if (isDrawerOpen) {
                            HorizontalDivider()
                            LayoutDrawer(
                                selectedLayer = media,
                                forceAddMode = false,
                                activeTile = activeTile,
                                currentTimeMs = 0L,
                                durationMs = 5800L,
                                projectBpm = 120f,
                                beatsEnabled = false,
                                availableLayers = listOf(media),
                                markers = emptyList(),
                                pxPerMs = 0.05f,
                                showHeaderStrip = false,
                                onSelectTile = { activeTile = it },
                                onSetForceAddMode = {},
                                onCloseDrawer = { isDrawerOpen = false },
                                onSeek = {},
                                onEnableBeats = {},
                                onLayerUpdated = {},
                                onTransformChanged = { _, _ -> },
                                onImportedMidiWithBpm = { _, _ -> },
                                onDeleteLayer = {},
                                onTrimHeadToPlayhead = { true },
                                onTrimTailToPlayhead = { true },
                                onMoveLayerStartTo = { true },
                                onMoveLayerEndTo = { true },
                                onSplitLayer = {},
                                onAddPhotoVideo = {},
                                onAdd3DModel = {},
                                onAddAudio = {},
                                onAddMidi = {},
                                onAddShapes = {},
                                onAddText = {},
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(if (showTileGrid) 0.55f else 0.64f)
                            )
                        }
                    }
                }
            }
        }

        // Open drawer by tapping the pencil toggle
        composeTestRule.onNodeWithTag("layout_drawer_toggle_button").performClick()
        composeTestRule.waitForIdle()

        // Playback controls & timeline stay visible
        composeTestRule.onNodeWithTag("timeline_duration_text").assertIsDisplayed()
        composeTestRule.onNodeWithTag("timeline_play_pause_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("timeline_clip_edit_toggle").assertDoesNotExist()
        composeTestRule.onNodeWithTag("timeline_snap_toggle").assertIsDisplayed()

        // Redundant CompactSelectedLayerStrip is omitted
        composeTestRule.onNodeWithTag("compact_strip_layer_bar").assertDoesNotExist()

        // All 3 rows of tool tiles are visible
        composeTestRule.onNodeWithTag("drawer_tile_speed").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_tile_audio_transform").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_tile_border_shadow").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_tile_blending_opacity").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_tile_move_transform").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_tile_effects").assertIsDisplayed()

        // Tapping a tool opens its sub-panel with a back button while keeping playback visible
        composeTestRule.onNodeWithTag("drawer_tile_effects").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("timeline_play_pause_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_subpanel_back_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("drawer_tile_effects").assertIsDisplayed()
    }

    @Test
    fun combineScaleXyToggle_syncsScaleYAndTogglesUnifiedSlider() {
        var layer by mutableStateOf<Layer>(
            TextLayer(
                id = "t_scale",
                name = "Title",
                transform = Transform(
                    scaleX = listOf(Keyframe(0L, 1.8f)),
                    scaleY = listOf(Keyframe(0L, 0.7f))
                ),
                text = "Hello"
            )
        )

        composeTestRule.setContent {
            MaterialTheme {
                Column(modifier = Modifier.fillMaxSize()) {
                    com.dylnezx.matcha.animator.ui.editor.transform.MoveTransformContent(
                        layer = layer,
                        currentTimeMs = 0L,
                        durationMs = 5000L,
                        onTransformChanged = { updated ->
                            layer = (layer as TextLayer).copy(transform = updated)
                        }
                    )
                }
            }
        }

        // Initially split: Scale X and Scale Y are shown separately
        composeTestRule.onNodeWithText("Scale X").assertIsDisplayed()
        composeTestRule.onNodeWithText("Scale Y").assertIsDisplayed()
        composeTestRule.onNodeWithText("Scale X/Y").assertDoesNotExist()

        // Toggle Combine X/Y on -> syncs scaleY to scaleX (1.8f) and shows single Scale X/Y slider
        composeTestRule.onNodeWithTag("combine_scale_xy_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        assertEquals(1.8f, layer.transform.scaleX.first().value, 0.001f)
        assertEquals(1.8f, layer.transform.scaleY.first().value, 0.001f)
        composeTestRule.onNodeWithText("Scale X/Y").assertIsDisplayed()
        composeTestRule.onNodeWithText("Scale X").assertDoesNotExist()
        composeTestRule.onNodeWithText("Scale Y").assertDoesNotExist()

        // Toggle back off -> separate Scale X and Scale Y sliders return
        composeTestRule.onNodeWithTag("combine_scale_xy_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Scale X").assertIsDisplayed()
        composeTestRule.onNodeWithText("Scale Y").assertIsDisplayed()
        composeTestRule.onNodeWithText("Scale X/Y").assertDoesNotExist()
    }

    @Test
    fun timelineDeselect_removesXButtonAndSupportsTapToDeselect() {
        val sampleLayer = ShapeLayer(
            id = "s_desel",
            name = "Box",
            transform = Transform(),
            shapeType = "rectangle",
            fillColor = Color.GREEN,
            startTimeMs = 3500L,
            durationMs = 1500L
        )
        var selectedLayerId by mutableStateOf<String?>("s_desel")

        composeTestRule.setContent {
            MaterialTheme {
                TimelineView(
                    layers = listOf(sampleLayer),
                    selectedLayerId = selectedLayerId,
                    durationMs = 5000L,
                    currentTimeMs = 0L,
                    isPlaying = false,
                    onSeek = {},
                    onPlayPause = {},
                    onLayerSelected = { id -> selectedLayerId = id.takeIf { it.isNotBlank() } },
                    onLayerUpdated = {},
                    onSplitLayer = {},
                    onDuplicateLayer = {},
                    onDeleteLayer = {},
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // X deselect button no longer exists in timeline toolbar
        composeTestRule.onNodeWithTag("timeline_unselect_layer_button").assertDoesNotExist()

        // Tapping empty space near the bottom of the timeline tracks viewport deselects
        composeTestRule.onNodeWithTag("timeline_tracks_viewport").performTouchInput {
            click(Offset(x = width * 0.5f, y = height * 0.85f))
        }
        composeTestRule.waitForIdle()
        assertEquals(null, selectedLayerId)

        // Select layer via its track header pill, then tap the empty bubble gap strip to deselect
        composeTestRule.onNodeWithTag("layer_header_pill_s_desel").performTouchInput {
            click(Offset(x = width * 0.8f, y = height * 0.5f))
        }
        composeTestRule.waitForIdle()
        assertEquals("s_desel", selectedLayerId)

        composeTestRule.onNodeWithTag("timeline_bubble_gap_area").performTouchInput {
            click(Offset(x = width * 0.2f, y = height * 0.5f))
        }
        composeTestRule.waitForIdle()
        assertEquals(null, selectedLayerId)

        // Select layer again, then tap the empty track lane (no clip contact) to deselect
        composeTestRule.onNodeWithTag("layer_header_pill_s_desel").performTouchInput {
            click(Offset(x = width * 0.8f, y = height * 0.5f))
        }
        composeTestRule.waitForIdle()
        assertEquals("s_desel", selectedLayerId)

        composeTestRule.onNodeWithTag("timeline_tracks_viewport").performTouchInput {
            click(Offset(x = width * 0.35f, y = 12f))
        }
        composeTestRule.waitForIdle()
        assertEquals(null, selectedLayerId)

        // Select layer via its track header pill, then tap it again to deselect
        composeTestRule.onNodeWithTag("layer_header_pill_s_desel").performTouchInput {
            click(Offset(x = width * 0.8f, y = height * 0.5f))
        }
        composeTestRule.waitForIdle()
        assertEquals("s_desel", selectedLayerId)

        composeTestRule.onNodeWithTag("layer_header_pill_s_desel").performTouchInput {
            click(Offset(x = width * 0.8f, y = height * 0.5f))
        }
        composeTestRule.waitForIdle()
        assertEquals(null, selectedLayerId)
    }

    @Test
    fun opticalFlowSpeed_togglesPerLayerAndPreservesOnSpeedChangeAndSerialization() {
        var mediaLayer by mutableStateOf<Layer>(
            MediaLayer(
                id = "m_flow",
                name = "Clip",
                transform = Transform(),
                uri = "content://video/1",
                isStillImage = false,
                speedMultiplier = 0.5f,
                opticalFlow = false
            )
        )

        composeTestRule.setContent {
            MaterialTheme {
                SpeedPanel(
                    layer = mediaLayer,
                    onLayerUpdated = { mediaLayer = it }
                )
            }
        }

        // Toggle optical flow switch ON
        composeTestRule.onNodeWithTag("speed_optical_flow_switch").assertIsDisplayed().assertIsEnabled().performClick()
        composeTestRule.waitForIdle()
        val enabledLayer = mediaLayer as MediaLayer
        assertTrue(enabledLayer.opticalFlow)
        assertTrue(OpticalFlowInterpolator.shouldUseOpticalFlowForLayer(enabledLayer))
        composeTestRule.onNodeWithText("Active").assertIsDisplayed()

        // Changing speed preset preserves opticalFlow
        composeTestRule.onNodeWithText("0.25x").performClick()
        composeTestRule.waitForIdle()
        val slowedLayer = mediaLayer as MediaLayer
        assertEquals(0.25f, slowedLayer.speedMultiplier, 0.001f)
        assertTrue(slowedLayer.opticalFlow)

        // Interpolation ratio helper checks
        assertEquals(0.5f, OpticalFlowInterpolator.computeInterpolationRatio(50L, 0L, 100L)!!, 0.001f)
        assertNull(OpticalFlowInterpolator.computeInterpolationRatio(1L, 0L, 100L))
        assertNull(OpticalFlowInterpolator.computeInterpolationRatio(99L, 0L, 100L))

        // Serialization round-trip + backward compatibility
        val project = Project(
            id = "p_flow",
            name = "Flow Test",
            lastEdited = 10L,
            width = 1080,
            height = 1920,
            fps = 30,
            scenes = listOf(Scene("sc_flow", 5000L, listOf(slowedLayer)))
        )
        val json = ProjectSerializer.serializeProject(project)
        val restored = ProjectSerializer.deserializeProject(json, "p_flow", "Flow Test", 1080, 1920, 30)
            .scenes.first().layers.single() as MediaLayer
        assertTrue(restored.opticalFlow)

        val legacyJson = json.replace("\"opticalFlow\":true", "\"ignored\":true")
        val legacyRestored = ProjectSerializer.deserializeProject(legacyJson, "p_flow", "Flow Test", 1080, 1920, 30)
            .scenes.first().layers.single() as MediaLayer
        assertFalse(legacyRestored.opticalFlow)
    }

    @Test
    fun colorFillPanel_displaysInlineColorPickerAndOpensDialog() {
        var shapeLayer by mutableStateOf<Layer>(
            ShapeLayer(
                id = "s_color",
                name = "Card",
                transform = Transform(),
                shapeType = "rectangle",
                fillColor = 0xFF88A96E.toInt()
            )
        )

        composeTestRule.setContent {
            MaterialTheme {
                ColorFillPanel(
                    layer = shapeLayer,
                    onLayerUpdated = { shapeLayer = it }
                )
            }
        }

        // Inline color picker controls are visible and interactive
        composeTestRule.onNodeWithTag("color_fill_sv_picker").assertIsDisplayed()
        composeTestRule.onNodeWithTag("color_fill_hue_slider").assertIsDisplayed()
        composeTestRule.onNodeWithTag("color_fill_alpha_slider").assertIsDisplayed()

        // Tap saturation/value picker near top-right (saturated & bright)
        val initialColor = (shapeLayer as ShapeLayer).fillColor
        composeTestRule.onNodeWithTag("color_fill_sv_picker").performScrollTo().performTouchInput {
            click(Offset(x = width * 0.9f, y = height * 0.1f))
        }
        composeTestRule.waitForIdle()
        assertTrue((shapeLayer as ShapeLayer).fillColor != initialColor)

        // Hex input updates layer color
        composeTestRule.onNodeWithTag("color_fill_hex_input").performScrollTo().performTextReplacement("#336699")
        composeTestRule.waitForIdle()
        assertEquals(0xFF336699.toInt(), (shapeLayer as ShapeLayer).fillColor)

        // Verify explicit Color Picker button is displayed and clickable
        composeTestRule.onNodeWithTag("color_fill_open_picker_button").performScrollTo().assertIsDisplayed().assertIsEnabled()
    }
}
