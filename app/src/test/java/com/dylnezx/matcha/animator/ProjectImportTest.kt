package com.dylnezx.matcha.animator

import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.data.project.import.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ProjectImportTest {

    @Test
    fun testImporterRegistryDetectionAndUnsupportedFormatsRemoved() {
        val edlBytes = "TITLE: TEST\n001 AX V C 00:00:00:00 00:00:01:00 00:00:00:00 00:00:01:00".toByteArray()
        assertNull(ImporterRegistry.getImporter("test.edl", edlBytes))

        val xmlBytes = "<?xml version=\"1.0\"?><fcpxml version=\"1.8\"></fcpxml>".toByteArray()
        assertNull(ImporterRegistry.getImporter("test.fcpxml", xmlBytes))

        val vegBytes = ByteArray(48).apply {
            this[0] = 0x72
            this[1] = 0x69
            this[2] = 0x66
            this[3] = 0x66
        }
        assertNull(ImporterRegistry.getImporter("test.veg", vegBytes))

        val jsonBytes = "{\"id\":\"p1\",\"name\":\"Test\",\"scenes\":[]}".toByteArray()
        val importerJson = ImporterRegistry.getImporter("test.mcha", jsonBytes)
        assertTrue(importerJson is MatchaJsonImporter)
    }

    @Test
    fun testMediaRelinkerMissingCheck() {
        val missingLayer = MediaLayer(
            id = "layer_1",
            name = "clip.mp4",
            uri = "missing_clip.mp4",
            originalPath = "C:\\Projects\\Media\\clip.mp4",
            transform = Transform()
        )
        assertTrue(MediaRelinker.isMediaMissing(missingLayer, context = null))
        assertEquals("clip.mp4", MediaRelinker.getOriginalFileName(missingLayer))

        val resolvedLayer = MediaLayer(
            id = "layer_2",
            name = "clip.mp4",
            uri = "content://com.android.providers.media/123",
            originalPath = "C:\\Projects\\Media\\clip.mp4",
            transform = Transform()
        )
        // With context = null, resolved URI without "missing_" returns false
        assertFalse(MediaRelinker.isMediaMissing(resolvedLayer, context = null))
    }
}
