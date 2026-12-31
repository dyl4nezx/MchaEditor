package com.dylnezx.matcha.animator

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import com.dylnezx.matcha.animator.data.model.ShapeLayer
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.engine.audio.VoiceAudioRecorder
import com.dylnezx.matcha.animator.ui.editor.audio.TimelineVoiceRecordBar
import com.dylnezx.matcha.animator.ui.editor.audio.TimelineVoiceRecordPhase
import com.dylnezx.matcha.animator.ui.editor.audio.TimelineVoiceRecordUiState
import com.dylnezx.matcha.animator.ui.editor.timeline.TimelineView
import com.dylnezx.matcha.animator.ui.editor.timeline.computeLiveVoiceClipEndMs
import com.dylnezx.matcha.animator.ui.theme.MatchaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TimelineVoiceRecordingTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun formatVoiceElapsedTime_formatsMinutesSecondsAndTenths() {
        assertEquals("00:00.0", VoiceAudioRecorder.formatVoiceElapsedTime(0L))
        assertEquals("00:00.0", VoiceAudioRecorder.formatVoiceElapsedTime(-150L))
        assertEquals("00:04.3", VoiceAudioRecorder.formatVoiceElapsedTime(4320L))
        assertEquals("01:05.9", VoiceAudioRecorder.formatVoiceElapsedTime(65980L))
    }

    @Test
    fun downsampleWaveformPairwise_preservesPeaksAndCapsLength() {
        val raw = List(320) { idx -> if (idx == 100) 0.95f else 0.1f }
        val compacted = VoiceAudioRecorder.downsampleWaveformPairwise(raw, maxBars = 160)
        assertEquals(160, compacted.size)
        assertTrue(compacted.maxOrNull()!! >= 0.94f)
        assertEquals(0.95f, compacted[50], 0.001f)
    }

    @Test
    fun computeLiveVoiceClipEndMs_tracksPlayheadWhileRecordingAndElapsedInReview() {
        val recording = TimelineVoiceRecordUiState(
            phase = TimelineVoiceRecordPhase.RECORDING,
            startTimeMs = 1500L,
            elapsedMs = 1000L
        )
        assertEquals(3200L, computeLiveVoiceClipEndMs(recording, currentPlayheadMs = 3200L))
        assertEquals(2500L, computeLiveVoiceClipEndMs(recording, currentPlayheadMs = 2000L))
        assertEquals(1560L, computeLiveVoiceClipEndMs(recording.copy(elapsedMs = 0L), currentPlayheadMs = 1500L))

        val review = recording.copy(phase = TimelineVoiceRecordPhase.REVIEW, elapsedMs = 2400L)
        assertEquals(3900L, computeLiveVoiceClipEndMs(review, currentPlayheadMs = 9999L))
    }

    @Test
    fun timelineVoiceRecordUiState_flagsMatchPhase() {
        assertFalse(TimelineVoiceRecordUiState(phase = TimelineVoiceRecordPhase.IDLE).isActiveOnTimeline)
        assertFalse(TimelineVoiceRecordUiState(phase = TimelineVoiceRecordPhase.NEEDS_PERMISSION).isActiveOnTimeline)
        assertTrue(TimelineVoiceRecordUiState(phase = TimelineVoiceRecordPhase.WAITING_FOR_PLAYBACK).isCapturingOrArming)
        assertTrue(TimelineVoiceRecordUiState(phase = TimelineVoiceRecordPhase.RECORDING).isActiveOnTimeline)
        assertFalse(TimelineVoiceRecordUiState(phase = TimelineVoiceRecordPhase.REVIEW, elapsedMs = 20L).hasValidRecording)
        assertTrue(TimelineVoiceRecordUiState(phase = TimelineVoiceRecordPhase.REVIEW, elapsedMs = 500L).hasValidRecording)
    }

    @Test
    fun timelineVoiceRecordBar_permissionState_triggersAllowAndCancel() {
        var allowClicked = false
        var cancelClicked = false
        composeRule.setContent {
            MatchaTheme {
                TimelineVoiceRecordBar(
                    state = TimelineVoiceRecordUiState(phase = TimelineVoiceRecordPhase.NEEDS_PERMISSION),
                    onLayerNameChange = {},
                    onRequestPermission = { allowClicked = true },
                    onStop = {},
                    onPreviewToggle = {},
                    onRetake = {},
                    onSave = {},
                    onDiscard = { cancelClicked = true }
                )
            }
        }
        composeRule.onNodeWithTag("timeline_voice_grant_permission_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("timeline_voice_cancel_permission_button").assertIsDisplayed().performClick()
        assertTrue(allowClicked)
        assertTrue(cancelClicked)
    }

    @Test
    fun timelineVoiceRecordBar_recordingAndReviewStates_workEndToEnd() {
        var state by mutableStateOf(
            TimelineVoiceRecordUiState(
                phase = TimelineVoiceRecordPhase.RECORDING,
                startTimeMs = 1000L,
                elapsedMs = 2300L,
                waveformBars = listOf(0.2f, 0.5f, 0.8f, 0.4f),
                layerName = "Voice 1"
            )
        )
        var saved = false
        var retaken = false
        var previewToggled = false
        var discarded = false

        composeRule.setContent {
            MatchaTheme {
                TimelineVoiceRecordBar(
                    state = state,
                    onLayerNameChange = { state = state.copy(layerName = it) },
                    onRequestPermission = {},
                    onStop = { state = state.copy(phase = TimelineVoiceRecordPhase.REVIEW) },
                    onPreviewToggle = { previewToggled = true },
                    onRetake = { retaken = true },
                    onSave = { saved = true },
                    onDiscard = { discarded = true }
                )
            }
        }

        composeRule.onNodeWithTag("timeline_voice_timer").assertTextContains("00:02.3")
        composeRule.onNodeWithTag("timeline_voice_level_meter").assertIsDisplayed()
        composeRule.onNodeWithTag("timeline_voice_stop_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("timeline_voice_name_input")
            .assertIsDisplayed()
            .performTextReplacement("Lead Vocal")
        assertEquals("Lead Vocal", state.layerName)

        composeRule.onNodeWithTag("timeline_voice_preview_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("timeline_voice_retake_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("timeline_voice_save_button").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("timeline_voice_discard_button").assertIsDisplayed().performClick()

        assertTrue(previewToggled)
        assertTrue(retaken)
        assertTrue(saved)
        assertTrue(discarded)
    }

    @Test
    fun timelineView_rendersLiveVoiceClipEvenOnEmptyTimeline_andBesideExistingLayers() {
        val recState = TimelineVoiceRecordUiState(
            phase = TimelineVoiceRecordPhase.RECORDING,
            startTimeMs = 1500L,
            elapsedMs = 4500L,
            waveformBars = listOf(0.3f, 0.7f, 0.5f, 0.9f),
            layerName = "Voice 1"
        )

        var layers by mutableStateOf<List<com.dylnezx.matcha.animator.data.model.Layer>>(emptyList())
        var playheadMs by mutableStateOf(6000L)

        composeRule.setContent {
            MatchaTheme {
                Box(modifier = Modifier.width(400.dp).height(260.dp)) {
                    TimelineView(
                        layers = layers,
                        selectedLayerId = null,
                        durationMs = 4000L,
                        currentTimeMs = playheadMs,
                        currentTimeProvider = { playheadMs },
                        isPlaying = true,
                        voiceRecordState = recState,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("timeline_live_voice_track_row").assertIsDisplayed()
        composeRule.onNodeWithTag("timeline_live_voice_clip").assertIsDisplayed()
        // Recording past the initial 4s scene extends timeline duration text past 00:04.
        composeRule.onNodeWithTag("timeline_duration_text").assertTextContains("00:07", substring = true)

        layers = listOf(
            ShapeLayer(
                id = "bg_shape",
                name = "Beat Shape",
                transform = Transform(),
                shapeType = "RECT",
                startTimeMs = 0L,
                durationMs = 4000L
            )
        )
        playheadMs = 2000L
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("timeline_live_voice_track_row").assertIsDisplayed()
        composeRule.onNodeWithTag("layer_track_bg_shape").assertIsDisplayed()
    }
}
