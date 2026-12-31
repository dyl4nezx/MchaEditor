package com.dylnezx.matcha.animator

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.dylnezx.matcha.animator.ui.editor.export.ExportProgressDialog
import com.dylnezx.matcha.animator.ui.editor.export.ExportResolution
import com.dylnezx.matcha.animator.ui.editor.export.computeExportDimensions
import com.dylnezx.matcha.animator.ui.newproject.AspectRatioPreset
import com.dylnezx.matcha.animator.ui.newproject.CanvasSetupScreen
import com.dylnezx.matcha.animator.ui.newproject.computeDimensionsForAspectRatio
import com.dylnezx.matcha.animator.ui.newproject.detectAspectRatioPreset
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class NewProjectRatioAndResolutionTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun computeDimensionsForAllRatiosProducesExactEvenSizes() {
        assertEquals(640 to 360, computeDimensionsForAspectRatio(16, 9, 360))
        assertEquals(1280 to 720, computeDimensionsForAspectRatio(16, 9, 720))
        assertEquals(1920 to 1080, computeDimensionsForAspectRatio(16, 9, 1080))
        assertEquals(3840 to 2160, computeDimensionsForAspectRatio(16, 9, 2160))

        assertEquals(1080 to 1920, computeDimensionsForAspectRatio(9, 16, 1080))
        assertEquals(1080 to 1080, computeDimensionsForAspectRatio(1, 1, 1080))
        assertEquals(1440 to 1080, computeDimensionsForAspectRatio(4, 3, 1080))

        assertEquals(AspectRatioPreset.RATIO_16_9, detectAspectRatioPreset(1280, 720))

        // Resolution presets remain available in Export option
        assertEquals(404 to 720, computeExportDimensions(1080, 1920, ExportResolution.P720))
        assertEquals(3840 to 2160, computeExportDimensions(1920, 1080, ExportResolution.P2160))
    }

    @Test
    fun canvasSetupHasNoResolutionPresetsAndFitsAllControlsOnScreen() {
        composeTestRule.setContent {
            MaterialTheme {
                CanvasSetupScreen(
                    onBack = {},
                    onCreate = { _, _, _, _, _ -> }
                )
            }
        }

        // Resolution presets are removed from Canvas Setup (only pickable in Export)
        composeTestRule.onNodeWithTag("resolution_preset_360p").assertDoesNotExist()
        composeTestRule.onNodeWithTag("resolution_preset_720p").assertDoesNotExist()
        composeTestRule.onNodeWithTag("resolution_preset_1080p").assertDoesNotExist()
        composeTestRule.onNodeWithTag("resolution_preset_4K").assertDoesNotExist()

        // Starts at 9:16 1080 x 1920 and Create Project button is visible without scrolling
        composeTestRule.onNodeWithTag("width_input").assertTextContains("1080")
        composeTestRule.onNodeWithTag("height_input").assertTextContains("1920")
        composeTestRule.onNodeWithTag("create_project_button").assertIsDisplayed()

        // Switch ratio to 16:9 -> 1920 x 1080
        composeTestRule.onNodeWithTag("ratio_preset_16:9").performClick()
        composeTestRule.onNodeWithTag("width_input").assertTextContains("1920")
        composeTestRule.onNodeWithTag("height_input").assertTextContains("1080")

        // Switch ratio to 1:1 -> 1080 x 1080
        composeTestRule.onNodeWithTag("ratio_preset_1:1").performClick()
        composeTestRule.onNodeWithTag("width_input").assertTextContains("1080")
        composeTestRule.onNodeWithTag("height_input").assertTextContains("1080")

        // Switch ratio to 4:3 -> 1440 x 1080
        composeTestRule.onNodeWithTag("ratio_preset_4:3").performClick()
        composeTestRule.onNodeWithTag("width_input").assertTextContains("1440")
        composeTestRule.onNodeWithTag("height_input").assertTextContains("1080")
    }

    @Test
    fun ratioButtonsAreCenteredHorizontallyAndShapedLikeAspectRatio() {
        composeTestRule.setContent {
            MaterialTheme {
                CanvasSetupScreen(
                    onBack = {},
                    onCreate = { _, _, _, _, _ -> }
                )
            }
        }

        val rowBounds = composeTestRule.onNodeWithTag("aspect_ratio_presets_row").getUnclippedBoundsInRoot()
        val firstBtn = composeTestRule.onNodeWithTag("ratio_preset_9:16").getUnclippedBoundsInRoot()
        val lastBtn = composeTestRule.onNodeWithTag("ratio_preset_4:3").getUnclippedBoundsInRoot()

        val leftMargin = (firstBtn.left - rowBounds.left).value
        val rightMargin = (rowBounds.right - lastBtn.right).value
        assertTrue("Ratio buttons should be horizontally centered (left=$leftMargin, right=$rightMargin)", abs(leftMargin - rightMargin) <= 2f)

        // Verify each ratio button shape matches its aspect ratio
        AspectRatioPreset.entries.forEach { preset ->
            val bounds = composeTestRule.onNodeWithTag("ratio_shape_${preset.label}", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val w = (bounds.right - bounds.left).value
            val h = (bounds.bottom - bounds.top).value
            assertTrue("Expected positive size for ${preset.label}", w > 0f && h > 0f)
            assertEquals("Aspect ratio mismatch for ${preset.label}", preset.aspect, w / h, 0.03f)
        }
    }

    @Test
    fun exportProgressDialogDisplaysCancelButtonAndTriggersCallback() {
        var cancelled = false
        composeTestRule.setContent {
            MaterialTheme {
                ExportProgressDialog(
                    formatName = "Video (MP4)",
                    progress = 0.42f,
                    onCancel = { cancelled = true }
                )
            }
        }

        composeTestRule.onNodeWithTag("cancel_export_button").assertIsDisplayed().performClick()
        assertTrue("Expected tapping Cancel to invoke onCancel", cancelled)
    }

    @Test
    fun exportScreenShowsResolutionPresetsAndCompactFormatOptions() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            context,
            com.dylnezx.matcha.animator.data.db.MatchaDatabase::class.java
        )
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .build()
        try {
            val repo = com.dylnezx.matcha.animator.data.project.ProjectRepository(db.projectDao())
            val project = com.dylnezx.matcha.animator.data.model.Project(
                id = "export_ui_test",
                name = "Export UI Test",
                lastEdited = 1L,
                width = 1080,
                height = 1920,
                fps = 48,
                scenes = listOf(com.dylnezx.matcha.animator.data.model.Scene("s1", 3000L, emptyList()))
            )
            kotlinx.coroutines.runBlocking {
                repo.insertProject(
                    com.dylnezx.matcha.animator.data.db.entities.ProjectEntity(
                        id = project.id,
                        name = project.name,
                        lastEdited = project.lastEdited,
                        width = project.width,
                        height = project.height,
                        fps = project.fps,
                        serializedData = com.dylnezx.matcha.animator.data.project.ProjectSerializer.serializeProject(project)
                    )
                )
            }
            composeTestRule.setContent {
                MaterialTheme {
                    com.dylnezx.matcha.animator.ui.editor.export.ExportScreen(
                        projectId = project.id,
                        repository = repo,
                        onBack = {}
                    )
                }
            }

            composeTestRule.waitUntil(timeoutMillis = 3000) {
                runCatching {
                    composeTestRule.onNodeWithTag("export_fps_48").fetchSemanticsNode()
                    true
                }.getOrDefault(false)
            }

            composeTestRule.onNodeWithTag("export_res_p720").assertIsDisplayed().performClick()
            composeTestRule.onNodeWithTag("export_res_p1080").assertIsDisplayed()
            composeTestRule.onNodeWithTag("export_res_native").assertIsDisplayed()
            composeTestRule.onNodeWithTag("export_mp4_button").assertIsDisplayed()
            composeTestRule.onNodeWithTag("export_project_button").assertIsDisplayed()
            composeTestRule.waitForIdle()
        } finally {
            db.close()
        }
    }
}
