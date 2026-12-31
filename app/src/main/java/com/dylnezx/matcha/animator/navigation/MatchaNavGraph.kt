package com.dylnezx.matcha.animator.navigation

import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.dylnezx.matcha.animator.data.project.ProjectRepository
import com.dylnezx.matcha.animator.ui.home.HomeScreen
import com.dylnezx.matcha.animator.ui.home.HomeViewModel
import com.dylnezx.matcha.animator.ui.newproject.NewProjectMenu
import com.dylnezx.matcha.animator.ui.newproject.NewProjectViewModel
import com.dylnezx.matcha.animator.ui.editor.EditorScreen
import com.dylnezx.matcha.animator.ui.editor.EditorViewModel
import com.dylnezx.matcha.animator.ui.editor.export.ExportScreen

@Composable
fun MatchaNavGraph(repository: ProjectRepository) {
    val navController = rememberNavController()
    NavHost(navController = navController, startDestination = "home") {
        composable("home") {
            val homeViewModel: HomeViewModel = viewModel(
                factory = HomeViewModel.provideFactory(repository)
            )
            HomeScreen(
                viewModel = homeViewModel,
                onNewProject = { navController.navigate("new_project") },
                onOpenProject = { projectId -> navController.navigate("editor/$projectId") }
            )
        }
        composable("new_project") {
            val newProjectViewModel: NewProjectViewModel = viewModel(
                factory = NewProjectViewModel.provideFactory(repository)
            )
            NewProjectMenu(
                viewModel = newProjectViewModel,
                onProjectCreated = { projectId ->
                    navController.popBackStack()
                    navController.navigate("editor/$projectId")
                },
                onBack = { navController.popBackStack() }
            )
        }
        composable("editor/{projectId}") { backStackEntry ->
            val projectId = backStackEntry.arguments?.getString("projectId") ?: ""
            val editorViewModel: EditorViewModel = viewModel(
                factory = EditorViewModel.provideFactory(repository, projectId)
            )
            EditorScreen(
                viewModel = editorViewModel,
                onExport = { navController.navigate("export/$projectId") },
                onBack = { navController.popBackStack() }
            )
        }
        composable("export/{projectId}") { backStackEntry ->
            val projectId = backStackEntry.arguments?.getString("projectId") ?: ""
            ExportScreen(repository = repository, 
                projectId = projectId,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
