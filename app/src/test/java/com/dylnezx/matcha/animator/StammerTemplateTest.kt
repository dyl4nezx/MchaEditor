package com.dylnezx.matcha.animator

import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.dylnezx.matcha.animator.data.db.ProjectDao
import com.dylnezx.matcha.animator.data.db.entities.ProjectEntity
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.Scene
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.data.model.effectiveSourceTimeMs
import com.dylnezx.matcha.animator.data.project.ProjectRepository
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import com.dylnezx.matcha.animator.engine.audio.StammerConfig
import com.dylnezx.matcha.animator.engine.audio.StammerEngine
import com.dylnezx.matcha.animator.engine.audio.StammerMatcherMode
import com.dylnezx.matcha.animator.engine.audio.StammerProgress
import com.dylnezx.matcha.animator.ui.newproject.NewProjectMenu
import com.dylnezx.matcha.animator.ui.newproject.NewProjectViewModel
import com.dylnezx.matcha.animator.ui.newproject.SelectedMediaMeta
import com.dylnezx.matcha.animator.ui.newproject.StammerTemplateSetupScreen
import com.dylnezx.matcha.animator.ui.newproject.StammerUiState
import com.dylnezx.matcha.animator.ui.theme.MatchaTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class StammerTemplateTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeProjectDao : ProjectDao {
        private val store = MutableStateFlow<Map<String, ProjectEntity>>(emptyMap())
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

    private fun synthSegments(
        freqsHz: List<Float>,
        segmentMs: Int,
        sampleRate: Int,
        amplitude: Float = 0.5f
    ): ShortArray {
        val segLen = (sampleRate * segmentMs) / 1000
        val out = ShortArray(segLen * freqsHz.size)
        for ((segIdx, f) in freqsHz.withIndex()) {
            val base = segIdx * segLen
            for (i in 0 until segLen) {
                val sample = if (f <= 0f) 0f else sin(2.0 * PI * f * i / sampleRate).toFloat() * amplitude
                out[base + i] = (sample * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            }
        }
        return out
    }

    private fun segmentRms(pcm: ShortArray, start: Int, len: Int): Float {
        var sumSq = 0.0
        for (i in 0 until len) {
            val s = pcm[start + i] / 32768.0
            sumSq += s * s
        }
        return sqrt(sumSq / len).toFloat()
    }

    @Test
    fun stammerEngine_basicAndWeighted_matchReversedFrequencyOrder() = runBlocking {
        val sr = 16000
        val segMs = 100
        // Carrier: 0=220Hz, 1=900Hz, 2=2800Hz
        val carrier = synthSegments(listOf(220f, 900f, 2800f), segMs, sr, amplitude = 0.4f)
        // Modulator: 0=2800Hz (matches c2), 1=220Hz (matches c0), 2=900Hz (matches c1)
        val modulator = synthSegments(listOf(2800f, 220f, 900f), segMs, sr, amplitude = 0.4f)

        for (mode in listOf(StammerMatcherMode.BASIC, StammerMatcherMode.WEIGHTED)) {
            val result = StammerEngine.process(
                carrierPcm = carrier,
                carrierSampleRate = sr,
                carrierChannels = 1,
                modulatorPcm = modulator,
                modulatorSampleRate = sr,
                modulatorChannels = 1,
                config = StammerConfig(mode = mode, frameLengthMs = segMs, bandCount = 32, crossfadeMs = 4),
                targetSampleRate = sr
            )
            assertEquals(3, result.matches.size)
            assertEquals("Mode $mode frame 0 should pick carrier 2", 2, result.matches[0].carrierFrameIndices[0])
            assertEquals("Mode $mode frame 1 should pick carrier 0", 0, result.matches[1].carrierFrameIndices[0])
            assertEquals("Mode $mode frame 2 should pick carrier 1", 1, result.matches[2].carrierFrameIndices[0])
            assertEquals(listOf(200L, 0L, 100L), result.videoTimeRemapMs)
        }
    }

    @Test
    fun stammerEngine_uniqueAndCombinationModes_andVolumeScaling() = runBlocking {
        val sr = 16000
        val segMs = 100
        val carrier = synthSegments(listOf(220f, 660f, 1500f), segMs, sr, amplitude = 0.15f)
        val modLong = synthSegments(listOf(660f, 660f, 660f, 220f, 1500f), segMs, sr, amplitude = 0.6f)

        val uniqueRes = StammerEngine.process(
            carrierPcm = carrier,
            carrierSampleRate = sr,
            carrierChannels = 1,
            modulatorPcm = modLong,
            modulatorSampleRate = sr,
            modulatorChannels = 1,
            config = StammerConfig(mode = StammerMatcherMode.UNIQUE, frameLengthMs = segMs, normalizeVolume = true),
            targetSampleRate = sr
        )
        assertEquals(3, uniqueRes.matches.size) // truncated to carrier frame count
        val usedIndices = uniqueRes.matches.map { it.carrierFrameIndices[0] }.toSet()
        assertEquals(3, usedIndices.size) // strictly unique

        val comboRes = StammerEngine.process(
            carrierPcm = carrier,
            carrierSampleRate = sr,
            carrierChannels = 1,
            modulatorPcm = synthSegments(listOf(660f, 1500f, 220f), segMs, sr, amplitude = 0.6f),
            modulatorSampleRate = sr,
            modulatorChannels = 1,
            config = StammerConfig(mode = StammerMatcherMode.COMBINATION, frameLengthMs = segMs, combinationCount = 3),
            targetSampleRate = sr
        )
        comboRes.matches.forEach { m ->
            assertEquals(3, m.carrierFrameIndices.size)
            val wSum = m.carrierWeights.sum()
            assertEquals(1f, wSum, 0.01f)
        }

        // Silent modulator frame should yield very low RMS output when volume normalization is ON
        val silentMod = synthSegments(listOf(0f, 660f, 0f), segMs, sr, amplitude = 0.5f)
        val silentRes = StammerEngine.process(
            carrierPcm = carrier,
            carrierSampleRate = sr,
            carrierChannels = 1,
            modulatorPcm = silentMod,
            modulatorSampleRate = sr,
            modulatorChannels = 1,
            config = StammerConfig(mode = StammerMatcherMode.BASIC, frameLengthMs = segMs, normalizeVolume = true, crossfadeMs = 0),
            targetSampleRate = sr
        )
        val frameLen = (sr * segMs) / 1000
        val rmsSilent = segmentRms(silentRes.outputPcm, 0, frameLen)
        val rmsLoud = segmentRms(silentRes.outputPcm, frameLen, frameLen)
        assertTrue("Silent frame RMS ($rmsSilent) should be much quieter than loud frame ($rmsLoud)", rmsSilent < rmsLoud * 0.1f)
    }

    @Test
    fun aWeightingCurve_andMediaLayerTimeRemapSerialization() {
        val gain50 = StammerEngine.aWeightGain(50f)
        val gain1000 = StammerEngine.aWeightGain(1000f)
        assertEquals(1.0f, gain1000, 0.05f)
        assertTrue("50Hz should be strongly attenuated relative to 1kHz ($gain50 vs $gain1000)", gain50 < gain1000 * 0.2f)

        val videoLayer = MediaLayer(
            id = "stammer_v1",
            name = "Stammer Video",
            transform = Transform(),
            uri = "file:///tmp/carrier.mp4",
            startTimeMs = 0L,
            durationMs = 300L,
            sourceDurationMs = 1000L,
            timeRemapMs = listOf(400L, 100L, 700L),
            timeRemapFrameMs = 100L
        )
        assertEquals(425L, videoLayer.effectiveSourceTimeMs(25L))
        assertEquals(150L, videoLayer.effectiveSourceTimeMs(150L))
        assertEquals(710L, videoLayer.effectiveSourceTimeMs(210L))

        val project = Project(
            id = "p_stammer",
            name = "Stammer Test",
            lastEdited = 1L,
            width = 720,
            height = 1280,
            fps = 30,
            scenes = listOf(Scene("s1", 300L, listOf(videoLayer)))
        )
        val restored = ProjectSerializer.deserializeProject(
            ProjectSerializer.serializeProject(project),
            "p_stammer", "Stammer Test", 720, 1280, 30
        )
        val restoredMedia = restored.scenes.first().layers.first() as MediaLayer
        assertEquals(listOf(400L, 100L, 700L), restoredMedia.timeRemapMs)
        assertEquals(100L, restoredMedia.timeRemapFrameMs)
        assertEquals(710L, restoredMedia.effectiveSourceTimeMs(210L))
    }

    @Test
    fun newProjectMenu_templateTabOpensStammerSetup_andEnforcesInputs() {
        val repo = ProjectRepository(FakeProjectDao())
        val vm = NewProjectViewModel(repo)
        composeRule.setContent {
            MatchaTheme {
                NewProjectMenu(
                    viewModel = vm,
                    onProjectCreated = {},
                    onBack = {}
                )
            }
        }

        // Navigate: New Project -> Template -> Stammer
        composeRule.onNodeWithTag("new_project_tab_template").performScrollTo().performClick()
        composeRule.onNodeWithTag("template_card_stammer").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("stammer_setup_screen").assertIsDisplayed()

        // Both inputs required before Generate button is enabled
        composeRule.onNodeWithTag("stammer_create_button").performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun stammerSetupScreen_generateLoadingCancelAndCompletedDialogWork() {
        var generatedMode: StammerMatcherMode? = null
        var cancelled = false
        var dismissedComplete = false
        var navigatedBack = false
        val uiState = androidx.compose.runtime.mutableStateOf<StammerUiState>(StammerUiState.Idle)

        composeRule.setContent {
            MatchaTheme {
                StammerTemplateSetupScreen(
                    defaultProjectName = "Stammer",
                    uiState = uiState.value,
                    onBack = { navigatedBack = true },
                    onGenerate = { _, _, _, cfg -> generatedMode = cfg.mode },
                    onCancel = { cancelled = true },
                    onDismissError = {},
                    onDismissComplete = { dismissedComplete = true },
                    initialCarrierMedia = SelectedMediaMeta(Uri.parse("content://test/video.mp4"), "clip.mp4", 4000L, 1080, 1920),
                    initialModulatorMedia = SelectedMediaMeta(Uri.parse("content://test/mod.wav"), "song.wav", 3000L)
                )
            }
        }

        composeRule.onNodeWithTag("stammer_mode_unique").performScrollTo().performClick()
        composeRule.onNodeWithTag("stammer_create_button").performScrollTo().assertIsEnabled().performClick()
        assertEquals(StammerMatcherMode.UNIQUE, generatedMode)

        // Show loading overlay and verify Cancel callback
        uiState.value = StammerUiState.Processing(StammerProgress("Exporting MP4 video...", 0.72f, "Encoding video (35%)"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("stammer_loading_view").assertIsDisplayed()
        composeRule.onNodeWithTag("stammer_cancel_button").assertIsDisplayed().performClick()
        assertTrue(cancelled)

        // Show export complete dialog and verify Open/Share/Done actions
        uiState.value = StammerUiState.Completed(
            outputUri = Uri.parse("content://media/external/video/media/42"),
            fileName = "Stammer_12345.mp4",
            durationMs = 3000L,
            sliceCount = 37
        )
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("stammer_export_complete_view").assertIsDisplayed()
        composeRule.onNodeWithTag("stammer_open_video_button").assertIsDisplayed()
        composeRule.onNodeWithTag("stammer_share_video_button").assertIsDisplayed()
        composeRule.onNodeWithTag("stammer_export_another_button").assertIsDisplayed()
        composeRule.onNodeWithTag("stammer_done_button").assertIsDisplayed().performClick()
        assertTrue(dismissedComplete)
        assertTrue(navigatedBack)
    }
}
