package com.dylnezx.matcha.animator

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.dylnezx.matcha.animator.data.db.MatchaDatabase
import com.dylnezx.matcha.animator.data.db.entities.ProjectEntity
import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.Scene
import com.dylnezx.matcha.animator.data.model.ShapeLayer
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.data.project.ProjectRepository
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import com.dylnezx.matcha.animator.engine.export.Mp4Exporter
import com.dylnezx.matcha.animator.engine.render.FrameRenderer
import com.dylnezx.matcha.animator.ui.editor.EditorViewModel
import com.dylnezx.matcha.animator.ui.editor.common.DEFAULT_CANVAS_BACKGROUND_COLOR
import com.dylnezx.matcha.animator.ui.newproject.CanvasSetupScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CanvasBackgroundColorTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun projectSerializerRoundTripsBackgroundColorAndFallsBackOnLegacyJson() {
        val colors = listOf(
            DEFAULT_CANVAS_BACKGROUND_COLOR,
            Color.WHITE,
            0x80336699.toInt(),
            Color.TRANSPARENT
        )
        colors.forEachIndexed { idx, argb ->
            val project = Project(
                id = "bg_$idx",
                name = "BG Test $idx",
                lastEdited = 100L,
                width = 1080,
                height = 1920,
                fps = 30,
                scenes = listOf(Scene("s1", 5000L, emptyList())),
                backgroundColor = argb
            )
            val json = ProjectSerializer.serializeProject(project)
            val restored = ProjectSerializer.deserializeProject(json, "bg_$idx", "BG Test $idx", 1080, 1920, 30)
            assertEquals("Expected backgroundColor $argb to round-trip", argb, restored.backgroundColor)
        }

        val legacyJson = """
            {
              "id": "legacy_1",
              "name": "Legacy",
              "width": 1080,
              "height": 1920,
              "fps": 30,
              "scenes": []
            }
        """.trimIndent()
        val legacyRestored = ProjectSerializer.deserializeProject(legacyJson, "legacy_1", "Legacy", 1080, 1920, 30)
        assertEquals(DEFAULT_CANVAS_BACKGROUND_COLOR, legacyRestored.backgroundColor)
    }

    @Test
    fun frameRendererDrawsSolidAndTransparentBackgroundsAccurately() {
        val width = 120
        val height = 120
        val centerSquare = ShapeLayer(
            id = "sq1",
            name = "Center Square",
            transform = Transform(
                positionX = listOf(Keyframe(0L, 0f)),
                positionY = listOf(Keyframe(0L, 0f)),
                scaleX = listOf(Keyframe(0L, 1f)),
                scaleY = listOf(Keyframe(0L, 1f))
            ),
            shapeType = "RECT",
            fillColor = Color.BLUE,
            strokeWidth = 0f,
            shapeParams = mapOf(
                "width" to listOf(Keyframe(0L, 40f)),
                "height" to listOf(Keyframe(0L, 40f))
            )
        )

        // White background
        val whiteBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        whiteBmp.eraseColor(Color.TRANSPARENT)
        FrameRenderer.renderFrame(
            canvas = Canvas(whiteBmp),
            layers = listOf(centerSquare),
            curTimeMs = 0L,
            projWidth = width,
            projHeight = height,
            isExport = true,
            backgroundColor = Color.WHITE
        )
        assertEquals(Color.WHITE, whiteBmp.getPixel(5, 5))
        assertEquals(Color.BLUE, whiteBmp.getPixel(60, 60))

        // Red background
        val redBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        redBmp.eraseColor(Color.TRANSPARENT)
        FrameRenderer.renderFrame(
            canvas = Canvas(redBmp),
            layers = listOf(centerSquare),
            curTimeMs = 0L,
            projWidth = width,
            projHeight = height,
            isExport = true,
            backgroundColor = Color.RED
        )
        assertEquals(Color.RED, redBmp.getPixel(5, 5))

        // Transparent background preserves alpha == 0 outside layers
        val transparentBmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        transparentBmp.eraseColor(Color.TRANSPARENT)
        FrameRenderer.renderFrame(
            canvas = Canvas(transparentBmp),
            layers = listOf(centerSquare),
            curTimeMs = 0L,
            projWidth = width,
            projHeight = height,
            isExport = true,
            backgroundColor = Color.TRANSPARENT
        )
        assertEquals(0, Color.alpha(transparentBmp.getPixel(5, 5)))
        assertEquals(255, Color.alpha(transparentBmp.getPixel(60, 60)))
        assertEquals(Color.BLUE, transparentBmp.getPixel(60, 60))
    }

    @Test
    fun mp4RenderScaledScenePropagatesBackgroundColorAndKeepsOpaqueVideoFallback() {
        val targetWhite = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        targetWhite.eraseColor(Color.BLACK)
        Mp4Exporter.renderScaledScene(
            target = Canvas(targetWhite),
            layers = emptyList(),
            curTimeMs = 0L,
            projectWidth = 100,
            projectHeight = 100,
            targetWidth = 100,
            targetHeight = 100,
            bitmapCache = emptyMap(),
            backgroundColor = Color.WHITE
        )
        assertEquals(Color.WHITE, targetWhite.getPixel(10, 10))

        // When project background is transparent, Mp4Exporter pre-erases to BLACK so video remains opaque
        val targetTransparent = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        targetTransparent.eraseColor(Color.BLACK)
        Mp4Exporter.renderScaledScene(
            target = Canvas(targetTransparent),
            layers = emptyList(),
            curTimeMs = 0L,
            projectWidth = 100,
            projectHeight = 100,
            targetWidth = 100,
            targetHeight = 100,
            bitmapCache = emptyMap(),
            backgroundColor = Color.TRANSPARENT
        )
        assertEquals(Color.BLACK, targetTransparent.getPixel(10, 10))
    }

    @Test
    fun canvasSetupScreenCollectsPresetAndTransparentBackgroundColors() {
        var createdBackground: Int? = null
        composeTestRule.setContent {
            MaterialTheme {
                CanvasSetupScreen(
                    onBack = {},
                    onCreate = { _, _, _, _, bg ->
                        createdBackground = bg
                    }
                )
            }
        }

        composeTestRule.onNodeWithTag("canvas_bg_preset_white").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("create_project_button").performScrollTo().performClick()
        assertEquals(Color.WHITE, createdBackground)

        composeTestRule.onNodeWithTag("canvas_bg_preset_transparent").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("create_project_button").performScrollTo().performClick()
        assertEquals(Color.TRANSPARENT, createdBackground)
    }

    @Test
    fun editorViewModelUpdatesBackgroundColorWithUndoSupport() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, MatchaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = ProjectRepository(db.projectDao())
            val project = Project(
                id = "vm_bg_1",
                name = "VM BG Test",
                lastEdited = 1L,
                width = 1080,
                height = 1920,
                fps = 30,
                scenes = listOf(Scene("s1", 5000L, emptyList())),
                backgroundColor = DEFAULT_CANVAS_BACKGROUND_COLOR
            )
            repo.insertProject(
                ProjectEntity(
                    id = project.id,
                    name = project.name,
                    lastEdited = project.lastEdited,
                    width = project.width,
                    height = project.height,
                    fps = project.fps,
                    serializedData = ProjectSerializer.serializeProject(project)
                )
            )

            val viewModel = EditorViewModel(repo, project.id)
            val deadline = System.currentTimeMillis() + 3000L
            while (viewModel.project.value == null && System.currentTimeMillis() < deadline) {
                ShadowLooper.idleMainLooper()
                Thread.sleep(20L)
            }
            assertNotNull("Expected EditorViewModel to load project", viewModel.project.value)
            assertEquals(DEFAULT_CANVAS_BACKGROUND_COLOR, viewModel.project.value?.backgroundColor)

            viewModel.updateBackgroundColor(Color.WHITE)
            assertEquals(Color.WHITE, viewModel.project.value?.backgroundColor)

            viewModel.undo()
            assertEquals(DEFAULT_CANVAS_BACKGROUND_COLOR, viewModel.project.value?.backgroundColor)
        } finally {
            db.close()
        }
    }
}
