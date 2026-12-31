package com.dylnezx.matcha.animator

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.dylnezx.matcha.animator.data.model.GroupLayer
import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.Scene
import com.dylnezx.matcha.animator.data.model.ShapeLayer
import com.dylnezx.matcha.animator.data.model.TextLayer
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.data.model.findLayerRecursive
import com.dylnezx.matcha.animator.data.model.flattenAllLayers
import com.dylnezx.matcha.animator.data.model.flattenLeafLayers
import com.dylnezx.matcha.animator.data.model.removeLayerRecursive
import com.dylnezx.matcha.animator.data.model.replaceLayerRecursive
import com.dylnezx.matcha.animator.data.model.shiftTimingRecursive
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import com.dylnezx.matcha.animator.engine.render.FrameRenderer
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroupLayerTest {

    @Test
    fun projectSerializer_roundTripsGroupLayerWithChildren() {
        val childShape = ShapeLayer(
            id = "shape_1",
            name = "Rect Child",
            transform = Transform(positionX = listOf(Keyframe(0L, 40f))),
            startTimeMs = 100L,
            durationMs = 2000L,
            shapeType = "RECT",
            fillColor = Color.RED
        )
        val childText = TextLayer(
            id = "text_1",
            name = "Text Child",
            transform = Transform(),
            startTimeMs = 200L,
            durationMs = 1800L,
            text = "Hello Group"
        )
        val group = GroupLayer(
            id = "group_1",
            name = "Group 1",
            transform = Transform(
                positionX = listOf(Keyframe(0L, 100f)),
                opacity = listOf(Keyframe(0L, 0.8f))
            ),
            startTimeMs = 100L,
            durationMs = 2500L,
            isExpanded = false,
            children = listOf(childShape, childText)
        )
        val project = Project(
            id = "proj_group_test",
            name = "Group Test",
            lastEdited = 1000L,
            width = 400,
            height = 400,
            fps = 30,
            scenes = listOf(Scene(id = "scene_1", durationMs = 5000L, layers = listOf(group)))
        )

        val json = ProjectSerializer.serializeProject(project)
        val restored = ProjectSerializer.deserializeProject(json, "proj_group_test", "Group Test", 400, 400, 30)

        val restoredLayers = restored.scenes.first().layers
        assertEquals(1, restoredLayers.size)
        val restoredGroup = restoredLayers.first() as GroupLayer
        assertEquals("group_1", restoredGroup.id)
        assertEquals("Group 1", restoredGroup.name)
        assertFalse(restoredGroup.isExpanded)
        assertEquals(2, restoredGroup.children.size)
        assertTrue(restoredGroup.children[0] is ShapeLayer)
        assertEquals("Rect Child", restoredGroup.children[0].name)
        assertTrue(restoredGroup.children[1] is TextLayer)
        assertEquals("Hello Group", (restoredGroup.children[1] as TextLayer).text)
    }

    @Test
    fun layerRecursiveHelpers_workAcrossNestedGroups() {
        val leaf1 = ShapeLayer(id = "s1", name = "S1", transform = Transform(), shapeType = "RECT", startTimeMs = 100L, durationMs = 1000L)
        val leaf2 = ShapeLayer(id = "s2", name = "S2", transform = Transform(), shapeType = "CIRCLE", startTimeMs = 200L, durationMs = 1000L)
        val leaf3 = TextLayer(id = "t1", name = "T1", transform = Transform(), startTimeMs = 0L, durationMs = 500L)
        val innerGroup = GroupLayer(id = "g2", name = "Inner", transform = Transform(), children = listOf(leaf2))
        val outerGroup = GroupLayer(id = "g1", name = "Outer", transform = Transform(), startTimeMs = 100L, children = listOf(leaf1, innerGroup))
        val layers = listOf(outerGroup, leaf3)

        assertEquals(listOf("s1", "s2", "t1"), layers.flattenLeafLayers().map { it.id })
        assertEquals(listOf("g1", "s1", "g2", "s2", "t1"), layers.flattenAllLayers().map { it.id })
        assertEquals("S2", layers.findLayerRecursive("s2")?.name)

        val updated = layers.replaceLayerRecursive(leaf2.copy(name = "S2 Updated"))
        assertEquals("S2 Updated", updated.findLayerRecursive("s2")?.name)

        val shifted = outerGroup.shiftTimingRecursive(500L) as GroupLayer
        assertEquals(600L, shifted.startTimeMs)
        assertEquals(600L, shifted.children[0].startTimeMs)
        assertEquals(700L, (shifted.children[1] as GroupLayer).children[0].startTimeMs)

        // Removing the sole child of innerGroup prunes empty innerGroup
        val pruned = layers.removeLayerRecursive("s2")
        assertNull(pruned.findLayerRecursive("g2"))
        assertNotNull(pruned.findLayerRecursive("s1"))
    }

    @Test
    fun frameRenderer_rendersGroupLayerChildren_directAndOffscreen() {
        val childShape = ShapeLayer(
            id = "shape_in_group",
            name = "Green Square",
            transform = Transform(),
            startTimeMs = 0L,
            durationMs = 2000L,
            shapeType = "RECT",
            fillColor = Color.rgb(0, 220, 80),
            strokeWidth = 0f
        )
        // Direct pass-through group shifted right by +80px
        val directGroup = GroupLayer(
            id = "group_direct",
            name = "Direct Group",
            transform = Transform(positionX = listOf(Keyframe(0L, 80f))),
            startTimeMs = 0L,
            durationMs = 2000L,
            children = listOf(childShape)
        )

        val w = 400
        val h = 400
        val bmpDirect = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        FrameRenderer.renderFrame(
            canvas = Canvas(bmpDirect),
            layers = listOf(directGroup),
            curTimeMs = 500L,
            projWidth = w,
            projHeight = h,
            isExport = true
        )
        // Center + 80 = x=280, y=200 should be bright green; left side x=50, y=200 should be background
        val shiftedPixel = bmpDirect.getPixel(280, 200)
        val bgPixel = bmpDirect.getPixel(50, 200)
        assertTrue("Expected green inside shifted group, got $shiftedPixel", Color.green(shiftedPixel) > 180)
        assertTrue("Expected dark background outside group, got $bgPixel", Color.green(bgPixel) < 50)

        // Offscreen compositing path (opacity < 1f)
        val alphaGroup = directGroup.copy(
            transform = Transform(
                positionX = listOf(Keyframe(0L, 80f)),
                opacity = listOf(Keyframe(0L, 0.5f))
            )
        )
        val bmpAlpha = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        FrameRenderer.renderFrame(
            canvas = Canvas(bmpAlpha),
            layers = listOf(alphaGroup),
            curTimeMs = 500L,
            projWidth = w,
            projHeight = h,
            isExport = true
        )
        val alphaPixel = bmpAlpha.getPixel(280, 200)
        assertTrue(
            "Expected semi-transparent green over dark background (less than opaque ${Color.green(shiftedPixel)}), got ${Color.green(alphaPixel)}",
            Color.green(alphaPixel) in 70 until Color.green(shiftedPixel)
        )
    }
}
