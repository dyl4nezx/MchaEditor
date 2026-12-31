package com.dylnezx.matcha.animator

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.dylnezx.matcha.animator.data.model.AudioLayer
import com.dylnezx.matcha.animator.data.model.GroupLayer
import com.dylnezx.matcha.animator.data.model.MediaLayer
import com.dylnezx.matcha.animator.data.model.MidiNoteLayer
import com.dylnezx.matcha.animator.data.model.Model3DLayer
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.Scene
import com.dylnezx.matcha.animator.data.model.Transform
import com.dylnezx.matcha.animator.data.db.ProjectDao
import com.dylnezx.matcha.animator.data.db.entities.ProjectEntity
import com.dylnezx.matcha.animator.data.project.MchaProjectArchive
import com.dylnezx.matcha.animator.data.project.ProjectRepository
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import com.dylnezx.matcha.animator.data.project.ProjectStorageManager
import com.dylnezx.matcha.animator.data.project.import.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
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

        val zipHeader = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00)
        assertTrue(MchaProjectArchive.isZipArchive(zipHeader))
        assertNull(ImporterRegistry.getImporter("packed.mcha", zipHeader))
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

    @Test
    fun testPackedMchaArchiveRoundTripDeduplicatesAndPreservesBytes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempDir = Files.createTempDirectory("mcha_pack_test").toFile()
        val extractDir = Files.createTempDirectory("mcha_unpack_test").toFile()
        try {
            val videoBytes = ByteArray(1024) { (it * 7).toByte() }
            val audioBytes = "RIFF_FAKE_WAV_DATA".toByteArray()
            val sampleBytes = "MIDI_CUSTOM_SAMPLE".toByteArray()
            val objBytes = "v 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n".toByteArray()
            val texBytes = "PNG_FAKE_TEX".toByteArray()
            val partTexBytes = "PART_TEX_DATA".toByteArray()
            val nestedImgBytes = "NESTED_IMG_DATA".toByteArray()

            val videoFile = File(tempDir, "clip.mp4").apply { writeBytes(videoBytes) }
            val audioFile = File(tempDir, "voice.wav").apply { writeBytes(audioBytes) }
            val sampleFile = File(tempDir, "kick.wav").apply { writeBytes(sampleBytes) }
            val objFile = File(tempDir, "cube.obj").apply { writeBytes(objBytes) }
            val texFile = File(tempDir, "albedo.png").apply { writeBytes(texBytes) }
            val partTexFile = File(tempDir, "metal.png").apply { writeBytes(partTexBytes) }
            val nestedImgFile = File(tempDir, "overlay.png").apply { writeBytes(nestedImgBytes) }
            val missingFile = File(tempDir, "deleted.mp4")

            val project = Project(
                id = "proj_pack_1",
                name = "Packed Demo",
                lastEdited = 1000L,
                width = 1080,
                height = 1920,
                fps = 30,
                scenes = listOf(
                    Scene(
                        id = "scene_1",
                        durationMs = 5000L,
                        layers = listOf(
                            MediaLayer(id = "m1", name = "Clip A", transform = Transform(), uri = Uri.fromFile(videoFile).toString()),
                            MediaLayer(id = "m2", name = "Clip A Split", transform = Transform(), uri = Uri.fromFile(videoFile).toString()),
                            MediaLayer(id = "m_missing", name = "Gone", transform = Transform(), uri = Uri.fromFile(missingFile).toString()),
                            AudioLayer(id = "a1", name = "Voice", transform = Transform(), uri = Uri.fromFile(audioFile).toString()),
                            MidiNoteLayer(
                                id = "midi1",
                                name = "Synth",
                                transform = Transform(),
                                sampleUri = Uri.fromFile(sampleFile).toString(),
                                soundFontUri = "built_in://piano"
                            ),
                            Model3DLayer(
                                id = "model1",
                                name = "Cube",
                                transform = Transform(),
                                objUri = Uri.fromFile(objFile).toString(),
                                textureUri = Uri.fromFile(texFile).toString(),
                                partTextures = mapOf("body" to Uri.fromFile(partTexFile).toString())
                            ),
                            GroupLayer(
                                id = "grp1",
                                name = "Group",
                                transform = Transform(),
                                children = listOf(
                                    MediaLayer(id = "nested_m", name = "Overlay", transform = Transform(), uri = Uri.fromFile(nestedImgFile).toString())
                                )
                            )
                        )
                    )
                )
            )

            val outBytes = ByteArrayOutputStream()
            val packResult = MchaProjectArchive.packToOutputStream(context, project, outBytes)
            val archiveBytes = outBytes.toByteArray()

            assertTrue(MchaProjectArchive.isZipArchive(archiveBytes))
            // 7 distinct existing files (clip.mp4 deduplicated across m1 + m2; built_in://piano skipped)
            assertEquals(7, packResult.packedMediaCount)
            assertEquals(1, packResult.missingMediaUris.size)

            val zipEntries = mutableListOf<String>()
            ZipInputStream(ByteArrayInputStream(archiveBytes)).use { zis ->
                while (true) {
                    val e = zis.nextEntry ?: break
                    zipEntries.add(e.name)
                    zis.closeEntry()
                }
            }
            assertTrue(zipEntries.contains(MchaProjectArchive.PROJECT_ENTRY_NAME))
            assertTrue(zipEntries.contains(MchaProjectArchive.MANIFEST_ENTRY_NAME))
            assertEquals(7, zipEntries.count { it.startsWith(MchaProjectArchive.MEDIA_DIR_PREFIX) })

            val importResult = MchaProjectArchive.unpackFromStream(
                inputStream = ByteArrayInputStream(archiveBytes),
                mediaOutputDir = extractDir,
                options = ImportOptions(fallbackName = "Packed Demo")
            )
            val layers = importResult.project.scenes.first().layers
            val m1 = layers[0] as MediaLayer
            val m2 = layers[1] as MediaLayer
            val a1 = layers[3] as AudioLayer
            val midi = layers[4] as MidiNoteLayer
            val model = layers[5] as Model3DLayer
            val grp = layers[6] as GroupLayer
            val nested = grp.children.first() as MediaLayer

            assertEquals("Split clips should share the single extracted media file", m1.uri, m2.uri)
            assertArrayEquals(videoBytes, File(Uri.parse(m1.uri).path!!).readBytes())
            assertArrayEquals(audioBytes, File(Uri.parse(a1.uri).path!!).readBytes())
            assertArrayEquals(sampleBytes, File(Uri.parse(midi.sampleUri).path!!).readBytes())
            assertEquals("built_in://piano", midi.soundFontUri)
            assertArrayEquals(objBytes, File(Uri.parse(model.objUri).path!!).readBytes())
            assertArrayEquals(texBytes, File(Uri.parse(model.textureUri!!).path!!).readBytes())
            assertArrayEquals(partTexBytes, File(Uri.parse(model.partTextures["body"]!!).path!!).readBytes())
            assertArrayEquals(nestedImgBytes, File(Uri.parse(nested.uri).path!!).readBytes())
            assertEquals(7, importResult.report.warnings.size.let { extractDir.listFiles()?.size ?: 0 })
        } finally {
            tempDir.deleteRecursively()
            extractDir.deleteRecursively()
        }
    }

    @Test
    fun testUnpackSkipsPathTraversalEntries() {
        val extractDir = Files.createTempDirectory("mcha_slip_test").toFile()
        try {
            val out = ByteArrayOutputStream()
            ZipOutputStream(out).use { zos ->
                zos.putNextEntry(ZipEntry("project.json"))
                zos.write("{\"id\":\"p\",\"name\":\"Safe\",\"scenes\":[]}".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("../evil.txt"))
                zos.write("nope".toByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("media/../../also_evil.txt"))
                zos.write("nope".toByteArray())
                zos.closeEntry()
            }
            val result = MchaProjectArchive.unpackFromStream(
                ByteArrayInputStream(out.toByteArray()),
                extractDir,
                ImportOptions(fallbackName = "Safe")
            )
            assertEquals("Safe", result.project.name)
            assertFalse(File(extractDir.parentFile, "evil.txt").exists())
            assertFalse(File(extractDir.parentFile, "also_evil.txt").exists())
        } finally {
            extractDir.deleteRecursively()
        }
    }

    @Test
    fun testProjectStorageWriteRenameDeleteAndSync() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempRoot = Files.createTempDirectory("matcha_projects_dir_test").toFile()
        val projectsDir = File(tempRoot, "MatchaEditor/.Projects")
        try {
            val fakeDao = object : ProjectDao {
                private val items = LinkedHashMap<String, ProjectEntity>()
                private val flow = MutableStateFlow<List<ProjectEntity>>(emptyList())

                override fun getAllProjectsFlow(): Flow<List<ProjectEntity>> = flow
                override suspend fun getProjectById(id: String): ProjectEntity? = items[id]
                override suspend fun insertProject(project: ProjectEntity) {
                    items[project.id] = project
                    flow.value = items.values.toList()
                }
                override suspend fun deleteProjectById(id: String) {
                    items.remove(id)
                    flow.value = items.values.toList()
                }
            }

            val storage = ProjectStorageManager(context, overrideDir = projectsDir)
            val repo = ProjectRepository(fakeDao, storage)

            val proj = Project(
                id = "p_store_1",
                name = "First Name",
                lastEdited = 1000L,
                width = 1080,
                height = 1920,
                fps = 30,
                scenes = listOf(Scene("s1", 3000L, emptyList()))
            )
            val entity = ProjectEntity(
                id = proj.id,
                name = proj.name,
                lastEdited = proj.lastEdited,
                width = proj.width,
                height = proj.height,
                fps = proj.fps,
                serializedData = ProjectSerializer.serializeProject(proj)
            )
            repo.insertProject(entity)
            assertEquals(1, storage.listProjectFiles().size)
            assertTrue(storage.listProjectFiles().first().name.startsWith("First_Name__p_store_1"))

            repo.renameProject("p_store_1", "Renamed Project")
            val afterRename = storage.listProjectFiles()
            assertEquals(1, afterRename.size)
            assertTrue(afterRename.first().name.startsWith("Renamed_Project__p_store_1"))

            // Drop an external packed .mcha archive into .Projects/ and sync
            val extProject = Project(
                id = "p_external_2",
                name = "Dropped Archive",
                lastEdited = 2000L,
                width = 1280,
                height = 720,
                fps = 24,
                scenes = listOf(Scene("s2", 4000L, emptyList()))
            )
            val extFile = File(projectsDir, "dropped.mcha")
            extFile.outputStream().use { out ->
                MchaProjectArchive.packToOutputStream(context, extProject, out)
            }
            repo.syncWithStorage()
            val allInDb = fakeDao.getAllProjectsFlow().first()
            assertTrue(allInDb.any { it.id == "p_external_2" && it.name == "Dropped Archive" })

            repo.deleteProject("p_store_1")
            assertTrue(storage.listProjectFiles().none { it.name.contains("p_store_1") })
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
