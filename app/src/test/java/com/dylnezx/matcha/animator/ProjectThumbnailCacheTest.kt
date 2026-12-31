package com.dylnezx.matcha.animator

import android.content.Context
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.dylnezx.matcha.animator.data.db.entities.ProjectEntity
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.Scene
import com.dylnezx.matcha.animator.data.model.ShapeLayer
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import com.dylnezx.matcha.animator.data.project.ProjectThumbnailCache
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProjectThumbnailCacheTest {

    @Test
    fun computeThumbnailSize_preservesAspectRatioWithoutUpscaling() {
        assertEquals(135 to 240, ProjectThumbnailCache.computeThumbnailSize(1080, 1920, maxEdge = 240))
        assertEquals(240 to 135, ProjectThumbnailCache.computeThumbnailSize(1920, 1080, maxEdge = 240))
        assertEquals(240 to 240, ProjectThumbnailCache.computeThumbnailSize(1080, 1080, maxEdge = 240))
        assertEquals(240 to 180, ProjectThumbnailCache.computeThumbnailSize(1440, 1080, maxEdge = 240))
        assertEquals(120 to 80, ProjectThumbnailCache.computeThumbnailSize(120, 80, maxEdge = 240))
    }

    @Test
    fun pickThumbnailTimeMs_skipsAudioAndHiddenLayersAndSamplesFirstVisual() {
        val audio = AudioLayer(
            id = "a1",
            name = "Beat",
            uri = "content://audio/beat.wav",
            startTimeMs = 0L,
            durationMs = 5000L,
            transform = Transform()
        )
        val hiddenShape = ShapeLayer(
            id = "s_hidden",
            name = "Hidden",
            shapeType = "circle",
            startTimeMs = 0L,
            durationMs = 5000L,
            isVisible = false,
            transform = Transform()
        )
        val delayedShape = ShapeLayer(
            id = "s_delayed",
            name = "Delayed",
            shapeType = "circle",
            startTimeMs = 1200L,
            durationMs = 2000L,
            transform = Transform()
        )

        assertEquals(1450L, ProjectThumbnailCache.pickThumbnailTimeMs(listOf(audio, hiddenShape, delayedShape)))
        assertEquals(0L, ProjectThumbnailCache.pickThumbnailTimeMs(listOf(audio, hiddenShape)))
    }

    @Test
    fun renderProjectThumbnailBitmap_rendersBackgroundAndVisibleShape() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val project = Project(
            id = "thumb_render_test",
            name = "Thumb Render",
            lastEdited = 100L,
            width = 1080,
            height = 1080,
            fps = 30,
            backgroundColor = Color.BLUE,
            scenes = listOf(
                Scene(
                    id = "s1",
                    durationMs = 3000L,
                    layers = listOf(
                        ShapeLayer(
                            id = "center_circle",
                            name = "Center Circle",
                            shapeType = "circle",
                            fillColor = Color.RED,
                            strokeWidth = 0f,
                            startTimeMs = 0L,
                            durationMs = 3000L,
                            shapeParams = mapOf(
                                "width" to listOf(Keyframe(0L, 500f)),
                                "height" to listOf(Keyframe(0L, 500f))
                            ),
                            transform = Transform()
                        )
                    )
                )
            )
        )

        val bmp = ProjectThumbnailCache.renderProjectThumbnailBitmap(context, project, maxEdge = 240)
        assertNotNull(bmp)
        assertEquals(240, bmp!!.width)
        assertEquals(240, bmp.height)

        // Center pixel should be red (circle), corner pixel should be blue (background)
        val center = bmp.getPixel(120, 120)
        val corner = bmp.getPixel(5, 5)
        assertTrue("Expected red center, got #${Integer.toHexString(center)}", Color.red(center) > 200 && Color.blue(center) < 50)
        assertTrue("Expected blue corner, got #${Integer.toHexString(corner)}", Color.blue(corner) > 200 && Color.red(corner) < 50)
        bmp.recycle()
    }

    @Test
    fun getOrRenderThumbnail_cachesToDiskReplacesStaleAndDeletesCleanly() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val projectId = "thumb_cache_lifecycle"
        ProjectThumbnailCache.deleteProjectThumbnails(context, projectId)

        val baseProject = Project(
            id = projectId,
            name = "Lifecycle Test",
            lastEdited = 1000L,
            width = 1080,
            height = 1920,
            fps = 30,
            backgroundColor = Color.rgb(30, 80, 40),
            scenes = listOf(Scene("s1", 3000L, emptyList()))
        )
        val entityV1 = ProjectEntity(
            id = projectId,
            name = baseProject.name,
            lastEdited = 1000L,
            width = baseProject.width,
            height = baseProject.height,
            fps = baseProject.fps,
            serializedData = ProjectSerializer.serializeProject(baseProject)
        )

        val thumbV1 = ProjectThumbnailCache.getOrRenderThumbnail(context, entityV1)
        assertNotNull(thumbV1)
        assertNotNull(ProjectThumbnailCache.getCached(entityV1))

        val cacheDir = File(context.cacheDir, "project_thumbnails")
        val v1File = File(cacheDir, "${projectId}_1000.jpg")
        assertTrue("Expected disk cache file for v1", v1File.exists())

        // Saving a newer version replaces stale disk file
        val entityV2 = entityV1.copy(lastEdited = 2000L)
        val thumbV2 = ProjectThumbnailCache.getOrRenderThumbnail(context, entityV2)
        assertNotNull(thumbV2)
        val v2File = File(cacheDir, "${projectId}_2000.jpg")
        assertTrue("Expected disk cache file for v2", v2File.exists())
        assertFalse("Expected stale v1 file to be cleaned up", v1File.exists())

        // Deleting cleans up both memory and disk caches
        ProjectThumbnailCache.deleteProjectThumbnails(context, projectId)
        assertNull(ProjectThumbnailCache.getCached(entityV2))
        assertFalse(v2File.exists())
    }
}
