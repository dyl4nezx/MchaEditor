package com.dylnezx.matcha.animator

import com.dylnezx.matcha.animator.data.db.ProjectDao
import com.dylnezx.matcha.animator.data.db.entities.ProjectEntity
import com.dylnezx.matcha.animator.data.model.Project
import com.dylnezx.matcha.animator.data.model.Scene
import com.dylnezx.matcha.animator.data.project.DEFAULT_PROJECT_NAME
import com.dylnezx.matcha.animator.data.project.ProjectRepository
import com.dylnezx.matcha.animator.data.project.ProjectSerializer
import com.dylnezx.matcha.animator.data.project.resolveUniqueProjectName
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ProjectNamingTest {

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

    private fun makeEntity(id: String, name: String): ProjectEntity {
        val project = Project(
            id = id,
            name = name,
            lastEdited = 1000L,
            width = 1080,
            height = 1920,
            fps = 24,
            scenes = listOf(Scene("scene_1", 5000L, emptyList()))
        )
        return ProjectEntity(
            id = id,
            name = name,
            lastEdited = 1000L,
            width = 1080,
            height = 1920,
            fps = 24,
            serializedData = ProjectSerializer.serializeProject(project)
        )
    }

    @Test
    fun resolveUniqueProjectName_incrementsDuplicatesAndAvoidsDoubleSuffix() {
        assertEquals(
            "Untitled Project",
            resolveUniqueProjectName("Untitled Project", emptyList())
        )
        assertEquals(
            "Untitled Project (1)",
            resolveUniqueProjectName("Untitled Project", listOf("Untitled Project"))
        )
        assertEquals(
            "Untitled Project (2)",
            resolveUniqueProjectName(
                "Untitled Project",
                listOf("Untitled Project", "Untitled Project (1)")
            )
        )
        // Already numbered colliding name increments cleanly instead of "(1) (1)"
        assertEquals(
            "Untitled Project (2)",
            resolveUniqueProjectName(
                "Untitled Project (1)",
                listOf("Untitled Project", "Untitled Project (1)")
            )
        )
        // Blank name uses fallback and still increments on collision
        assertEquals(
            "Untitled Project (1)",
            resolveUniqueProjectName("   ", listOf("Untitled Project"))
        )
        // Case-insensitive and trimmed collision detection
        assertEquals(
            "My Edit (1)",
            resolveUniqueProjectName("My Edit", listOf("  my edit  "))
        )
        // Reuses lowest available suffix when a middle/first numbered copy is deleted
        assertEquals(
            "Untitled Project (1)",
            resolveUniqueProjectName(
                "Untitled Project",
                listOf("Untitled Project", "Untitled Project (2)")
            )
        )
    }

    @Test
    fun repository_appliesUniqueNumberingAcrossCreateDuplicateRenameAndImport() = runBlocking {
        val dao = FakeProjectDao()
        val repo = ProjectRepository(dao)

        assertEquals(DEFAULT_PROJECT_NAME, repo.resolveUniqueName(DEFAULT_PROJECT_NAME))
        val first = makeEntity("p1", repo.resolveUniqueName(DEFAULT_PROJECT_NAME))
        repo.insertProject(first)

        assertEquals("Untitled Project (1)", repo.resolveUniqueName(DEFAULT_PROJECT_NAME))
        val second = makeEntity("p2", repo.resolveUniqueName(DEFAULT_PROJECT_NAME))
        repo.insertProject(second)

        assertEquals("Untitled Project (2)", repo.resolveUniqueName(DEFAULT_PROJECT_NAME))

        // Duplicating twice appends Copy then Copy (1)
        val dup1 = repo.duplicateProject(first)
        val dup2 = repo.duplicateProject(first)
        assertEquals("Untitled Project Copy", dup1.name)
        assertEquals("Untitled Project Copy (1)", dup2.name)

        // Renaming to self stays unchanged; renaming to another existing name gets next suffix
        val renamedSelf = repo.renameProject(first.id, "Untitled Project")
        assertNotNull(renamedSelf)
        assertEquals("Untitled Project", renamedSelf!!.name)

        val renamedCollide = repo.renameProject(second.id, "Untitled Project")
        assertNotNull(renamedCollide)
        assertEquals("Untitled Project (1)", renamedCollide!!.name)

        // Renaming another project to "Untitled Project" gets (2)
        val renamedDup = repo.renameProject(dup1.id, "Untitled Project")
        assertNotNull(renamedDup)
        assertEquals("Untitled Project (2)", renamedDup!!.name)

        // Importing a project with a colliding name gets (3)
        val imported = repo.insertImportedProject(
            Project(
                id = "ext_1",
                name = "Untitled Project",
                lastEdited = 2000L,
                width = 1080,
                height = 1920,
                fps = 24,
                scenes = listOf(Scene("s1", 5000L, emptyList()))
            )
        )
        assertEquals("Untitled Project (3)", imported.name)
    }
}
