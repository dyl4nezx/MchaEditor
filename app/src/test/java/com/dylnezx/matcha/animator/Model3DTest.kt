package com.dylnezx.matcha.animator

import android.graphics.Color
import com.dylnezx.matcha.animator.data.model.Keyframe
import com.dylnezx.matcha.animator.data.model.Model3DLayer
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.Scene
import com.dylnezx.matcha.animator.data.model.SpeedCurve
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import android.net.Uri
import com.dylnezx.matcha.animator.engine.model3d.BuiltInObjPresets
import com.dylnezx.matcha.animator.engine.model3d.Model3DRenderer
import com.dylnezx.matcha.animator.engine.model3d.ObjParser
import com.dylnezx.matcha.animator.engine.model3d.Texture3DCache
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class Model3DTest {

    @Test
    fun objParser_parsesTriangleAndQuad_withNegativeIndices() {
        val objText = """
            v -2.0 -2.0 0.0
            v  2.0 -2.0 0.0
            v  2.0  2.0 0.0
            v -2.0  2.0 0.0
            f -4 -3 -2 -1
        """.trimIndent()

        val mesh = ObjParser.parse(objText)
        assertEquals(4, mesh.vertexCount)
        assertEquals(2, mesh.triCount)
        assertFalse(mesh.hasUvs)

        // Bounding box normalized into [-1, 1]
        for (p in mesh.positions) {
            assertTrue("Normalized coordinate $p out of [-1.01, 1.01]", p >= -1.01f && p <= 1.01f)
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun objParser_rejectsEmptyGeometry() {
        ObjParser.parse("# comment only\nv 0 0 0\n")
    }

    @Test
    fun renderer_rendersPresetCube_solidAndTextured() {
        val cubeObj = BuiltInObjPresets.getPresetObjText("preset://cube")
        assertNotNull(cubeObj)
        val mesh = ObjParser.parse(cubeObj!!)
        assertEquals(12, mesh.triCount)
        assertTrue(mesh.hasUvs)

        val solidLayer = Model3DLayer(
            id = "m1",
            name = "Cube",
            transform = Transform(),
            objUri = "preset://cube",
            textureUri = null,
            baseColor = Color.rgb(136, 169, 110),
            wireframe = true
        )

        val solidBmp = Model3DRenderer.renderModelToBitmap(
            context = null,
            layer = solidLayer,
            rotXDeg = 20f,
            rotYDeg = -30f,
            rotZDeg = 5f,
            modelScale = 1f,
            renderSize = 128
        )
        assertNotNull(solidBmp)
        val solidPixels = IntArray(128 * 128)
        solidBmp!!.getPixels(solidPixels, 0, 128, 0, 0, 128, 128)
        val nonTransparentSolid = solidPixels.count { Color.alpha(it) > 0 }
        assertTrue("Expected rendered cube pixels, got $nonTransparentSolid", nonTransparentSolid > 200)

        val texturedLayer = solidLayer.copy(id = "m2", textureUri = "preset:checker", wireframe = false)
        val texBmp = Model3DRenderer.renderModelToBitmap(
            context = null,
            layer = texturedLayer,
            rotXDeg = 20f,
            rotYDeg = -30f,
            rotZDeg = 5f,
            modelScale = 1f,
            renderSize = 128
        )
        assertNotNull(texBmp)
        val texPixels = IntArray(128 * 128)
        texBmp!!.getPixels(texPixels, 0, 128, 0, 0, 128, 128)
        val nonTransparentTex = texPixels.count { Color.alpha(it) > 0 }
        assertTrue("Expected textured cube pixels, got $nonTransparentTex", nonTransparentTex > 200)
    }

    @Test
    fun projectSerializer_roundTripsModel3DLayer() {
        val layer = Model3DLayer(
            id = "model_123",
            name = "Hero Torus",
            transform = Transform(),
            effects = emptyList(),
            startTimeMs = 250L,
            durationMs = 4000L,
            blendMode = "SCREEN",
            isMask = false,
            speedMultiplier = 1.25f,
            objUri = "preset://torus",
            originalPath = "torus.obj",
            textureUri = "preset:matcha_grid",
            baseColor = Color.rgb(100, 180, 90),
            rotX = listOf(Keyframe(0L, 10f), Keyframe(1000L, 90f, SpeedCurve(SpeedCurve.Type.EASE_IN_OUT))),
            rotY = listOf(Keyframe(0L, -25f)),
            rotZ = listOf(Keyframe(0L, 5f)),
            modelScale = listOf(Keyframe(0L, 1f), Keyframe(1000L, 1.5f)),
            fov = 55f,
            enableLighting = false,
            wireframe = true,
            doubleSided = false,
            animated3DProperties = setOf("rotX", "modelScale")
        )
        val project = Project(
            id = "proj_3d",
            name = "3D Test",
            lastEdited = 1000L,
            width = 1080,
            height = 1920,
            fps = 30,
            scenes = listOf(Scene("s1", 5000L, listOf(layer)))
        )

        val json = ProjectSerializer.serializeProject(project)
        val restored = ProjectSerializer.deserializeProject(json, "proj_3d", "3D Test", 1080, 1920, 30)
        val restoredLayer = restored.scenes.first().layers.first() as Model3DLayer
        assertEquals("model_123", restoredLayer.id)
        assertEquals("Hero Torus", restoredLayer.name)
        assertEquals("preset://torus", restoredLayer.objUri)
        assertEquals("torus.obj", restoredLayer.originalPath)
        assertEquals("preset:matcha_grid", restoredLayer.textureUri)
        assertEquals(2, restoredLayer.rotX.size)
        assertEquals(90f, restoredLayer.rotX[1].value, 0.01f)
        assertEquals(2, restoredLayer.modelScale.size)
        assertEquals(55f, restoredLayer.fov, 0.01f)
        assertFalse(restoredLayer.enableLighting)
        assertTrue(restoredLayer.wireframe)
        assertFalse(restoredLayer.doubleSided)
        assertTrue(restoredLayer.animated3DProperties.contains("rotX"))
        assertTrue(restoredLayer.animated3DProperties.contains("modelScale"))
        assertEquals("SCREEN", restoredLayer.blendMode)
        assertTrue(restoredLayer.partTextures.isEmpty())
    }

    @Test
    fun objParser_splitsPartsByObjectGroupAndMaterial() {
        val objText = """
            o EmptyObj
            # no faces here
            o Character
            v 0 0 0
            v 1 0 0
            v 1 1 0
            v 0 1 0
            usemtl Skin
            f 1 2 3
            usemtl Hair
            f 1 3 4
            g Cape
            usemtl Cloth
            f 1 2 3 4
            o Accessory
            g off
            usemtl Gold
            f 1 2 3
        """.trimIndent()

        val mesh = ObjParser.parse(objText)
        assertEquals(5, mesh.triCount)
        assertEquals(4, mesh.parts.size)
        assertEquals(listOf("Character / Skin", "Character / Hair", "Cape", "Accessory"), mesh.parts.map { it.name })
        assertEquals(listOf(1, 1, 2, 1), mesh.parts.map { it.triCount })
        assertEquals(listOf("Skin", "Hair", "Cloth", "Gold"), mesh.parts.map { it.materialName })
        assertEquals(mesh.triCount, mesh.parts.sumOf { it.triCount })
        assertEquals(listOf(0, 1, 2, 2, 3), mesh.triPartIndices.toList())
    }

    @Test
    fun renderer_appliesSeparateTexturesPerPart() {
        val multiPartObj = """
            o LeftQuad
            v -2 -1 0
            v -0.1 -1 0
            v -0.1  1 0
            v -2  1 0
            vt 0 0
            vt 1 0
            vt 1 1
            vt 0 1
            f 1/1 2/2 3/3 4/4
            o RightQuad
            v 0.1 -1 0
            v 2   -1 0
            v 2    1 0
            v 0.1  1 0
            f 5/1 6/2 7/3 8/4
        """.trimIndent()

        val tmpFile = File.createTempFile("multipart_test_", ".obj")
        try {
            tmpFile.writeText(multiPartObj)
            val fileUri = Uri.fromFile(tmpFile).toString()

            val baseColor = Color.rgb(220, 40, 40) // Bright red solid color
            val multiTexLayer = Model3DLayer(
                id = "mp_1",
                name = "TwoParts",
                transform = Transform(),
                objUri = fileUri,
                textureUri = null,
                baseColor = baseColor,
                enableLighting = false,
                partTextures = mapOf(
                    "LeftQuad" to Texture3DCache.SOLID_TEXTURE,
                    "RightQuad" to "preset:uv_rainbow"
                )
            )

            val singleSolidLayer = multiTexLayer.copy(id = "mp_2", partTextures = emptyMap())

            val multiBmp = Model3DRenderer.renderModelToBitmap(
                context = null,
                layer = multiTexLayer,
                rotXDeg = 0f,
                rotYDeg = 0f,
                rotZDeg = 0f,
                modelScale = 1f,
                renderSize = 128
            )
            val singleBmp = Model3DRenderer.renderModelToBitmap(
                context = null,
                layer = singleSolidLayer,
                rotXDeg = 0f,
                rotYDeg = 0f,
                rotZDeg = 0f,
                modelScale = 1f,
                renderSize = 128
            )
            assertNotNull(multiBmp)
            assertNotNull(singleBmp)

            val leftMulti = multiBmp!!.getPixel(36, 64)
            val rightMulti = multiBmp.getPixel(92, 64)
            val rightSingle = singleBmp!!.getPixel(92, 64)

            assertTrue("Expected left part pixel to be opaque", Color.alpha(leftMulti) > 200)
            assertTrue("Expected right part pixel to be opaque", Color.alpha(rightMulti) > 200)
            // LeftQuad stays red solid; RightQuad uses UV rainbow texture
            assertEquals(Color.red(baseColor), Color.red(leftMulti))
            assertEquals(Color.green(baseColor), Color.green(leftMulti))
            assertEquals(Color.blue(baseColor), Color.blue(leftMulti))
            assertNotEquals("Right part should differ from left solid part", leftMulti, rightMulti)
            assertNotEquals("Right part should differ from un-textured render", rightSingle, rightMulti)
        } finally {
            tmpFile.delete()
        }
    }

    @Test
    fun projectSerializer_roundTripsPartTextures_andHandlesLegacyJson() {
        val partMap = mapOf(
            "Body" to "preset:checker",
            "Head" to Texture3DCache.SOLID_TEXTURE,
            "Hat" to "preset:uv_rainbow"
        )
        val layer = Model3DLayer(
            id = "model_parts",
            name = "Avatar",
            transform = Transform(),
            objUri = "file:///tmp/avatar.obj",
            textureUri = "preset:matcha_grid",
            partTextures = partMap
        )
        val project = Project(
            id = "proj_parts",
            name = "Parts Test",
            lastEdited = 1000L,
            width = 1080,
            height = 1080,
            fps = 30,
            scenes = listOf(Scene("s1", 3000L, listOf(layer)))
        )

        val json = ProjectSerializer.serializeProject(project)
        val restored = ProjectSerializer.deserializeProject(json, "proj_parts", "Parts Test", 1080, 1080, 30)
        val restoredLayer = restored.scenes.first().layers.first() as Model3DLayer
        assertEquals(partMap, restoredLayer.partTextures)

        // Legacy JSON without partTextures field
        val rootObj = JSONObject(json)
        rootObj.getJSONArray("scenes")
            .getJSONObject(0)
            .getJSONArray("layers")
            .getJSONObject(0)
            .remove("partTextures")
        val legacyRestored = ProjectSerializer.deserializeProject(
            rootObj.toString(),
            "proj_parts",
            "Parts Test",
            1080,
            1080,
            30
        )
        val legacyLayer = legacyRestored.scenes.first().layers.first() as Model3DLayer
        assertTrue(legacyLayer.partTextures.isEmpty())
        assertEquals("preset:matcha_grid", legacyLayer.textureUri)
    }
}
