package com.qingjian.notes.nav

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.qingjian.notes.NotesApplication
import com.qingjian.notes.share.SharedContent
import com.qingjian.notes.ui.screens.AttachmentsScreen
import com.qingjian.notes.ui.screens.BacklinkGraphScreen
import com.qingjian.notes.ui.screens.CategoriesScreen
import com.qingjian.notes.ui.screens.DailyReviewScreen
import com.qingjian.notes.ui.screens.FlashcardsScreen
import com.qingjian.notes.ui.screens.NoteEditScreen
import com.qingjian.notes.ui.screens.NotesListScreen
import com.qingjian.notes.ui.screens.SearchScreen
import com.qingjian.notes.ui.screens.SettingsScreen
import com.qingjian.notes.ui.screens.ShareReceiveScreen
import com.qingjian.notes.ui.screens.StatsScreen
import com.qingjian.notes.ui.screens.TagsScreen
import com.qingjian.notes.ui.screens.TemplateGalleryScreen
import com.qingjian.notes.ui.screens.TodoListScreen
import com.qingjian.notes.ui.screens.TrashScreen
import com.qingjian.notes.ui.viewmodel.NotesViewModel
import com.qingjian.notes.WidgetIntent
import kotlinx.coroutines.launch

object Routes {
    const val LIST = "list"
    const val EDIT = "edit/{noteId}"
    const val CATEGORIES = "categories"
    const val TAGS = "tags"
    const val SEARCH = "search"
    const val SETTINGS = "settings"
    // F2: 回收站
    const val TRASH = "trash"
    // F13: 统计仪表盘
    const val STATS = "stats"
    // 待办任务
    const val TODOS = "todos"
    // 模板库 / 闪卡复习 / 双链图谱 / 附件中心 / 每日回顾 / 分享落地
    const val TEMPLATES = "templates"
    const val FLASHCARDS = "flashcards"
    const val GRAPH = "graph"
    const val ATTACHMENTS = "attachments"
    const val REVIEW = "review"
    const val SHARE = "share"

    fun edit(noteId: Long) = "edit/$noteId"
}

@Composable
fun NotesNavGraph(
    viewModel: NotesViewModel,
    widgetIntent: WidgetIntent? = null,
    sharedContent: SharedContent? = null,
    onShareConsumed: () -> Unit = {}
) {
    val navController = rememberNavController()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // NavHost 的 destination lambda 只在建图时捕获一次参数, 用 rememberUpdatedState
    // 保证分享内容变化时 ShareReceiveScreen 能读到最新值。
    val currentSharedContent = androidx.compose.runtime.rememberUpdatedState(sharedContent)
    val repository = remember {
        (context.applicationContext as NotesApplication).repository
    }

    // F3 + F4: 桌面小部件 / 快捷方式启动时直接跳到目标页
    androidx.compose.runtime.LaunchedEffect(widgetIntent) {
        when (widgetIntent) {
            is WidgetIntent.NewNote -> {
                navController.navigate(Routes.edit(0L)) { launchSingleTop = true }
            }
            is WidgetIntent.OpenNote -> {
                navController.navigate(Routes.edit(widgetIntent.noteId)) { launchSingleTop = true }
            }
            is WidgetIntent.OpenSearch -> {
                navController.navigate(Routes.SEARCH) { launchSingleTop = true }
            }
            is WidgetIntent.OpenTrash -> {
                navController.navigate(Routes.TRASH) { launchSingleTop = true }
            }
            is WidgetIntent.OpenStats -> {
                navController.navigate(Routes.STATS) { launchSingleTop = true }
            }
            null -> Unit
        }
    }

    // v12: 系统分享 / 划词分享进入时跳到分享落地页
    androidx.compose.runtime.LaunchedEffect(sharedContent) {
        if (sharedContent != null) {
            navController.navigate(Routes.SHARE) { launchSingleTop = true }
        }
    }

    NavHost(
        navController = navController,
        startDestination = Routes.LIST,
        enterTransition = {
            slideInHorizontally(
                initialOffsetX = { 300 },
                animationSpec = tween(300)
            ) + fadeIn(animationSpec = tween(300))
        },
        exitTransition = {
            slideOutHorizontally(
                targetOffsetX = { -300 },
                animationSpec = tween(300)
            ) + fadeOut(animationSpec = tween(300))
        },
        popEnterTransition = {
            slideInHorizontally(
                initialOffsetX = { -300 },
                animationSpec = tween(300)
            ) + fadeIn(animationSpec = tween(300))
        },
        popExitTransition = {
            slideOutHorizontally(
                targetOffsetX = { 300 },
                animationSpec = tween(300)
            ) + fadeOut(animationSpec = tween(300))
        }
    ) {
        composable(Routes.LIST) {
            NotesListScreen(
                viewModel = viewModel,
                onAddNote = { navController.navigate(Routes.edit(0L)) { launchSingleTop = true } },
                onCreateFromTemplate = { templateType ->
                    // 进阶功能: 用模板新建笔记
                    scope.launch {
                        val ctx = navController.context.applicationContext
                        val newId = viewModel.createNoteFromTemplate(ctx, templateType)
                        if (newId > 0L) {
                            navController.navigate(Routes.edit(newId)) { launchSingleTop = true }
                        }
                    }
                },
                onOpenNote = { id -> navController.navigate(Routes.edit(id)) { launchSingleTop = true } },
                onOpenCategories = { navController.navigate(Routes.CATEGORIES) { launchSingleTop = true } },
                onOpenTags = { navController.navigate(Routes.TAGS) { launchSingleTop = true } },
                onOpenSearch = { navController.navigate(Routes.SEARCH) { launchSingleTop = true } },
                onOpenSettings = { navController.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                // F2: 回收站
                onOpenTrash = { navController.navigate(Routes.TRASH) { launchSingleTop = true } },
                // F13: 统计
                onOpenStats = { navController.navigate(Routes.STATS) { launchSingleTop = true } },
                // 待办任务
                onOpenTodos = { navController.navigate(Routes.TODOS) { launchSingleTop = true } },
                onOpenTemplates = { navController.navigate(Routes.TEMPLATES) { launchSingleTop = true } },
                onOpenFlashcards = { navController.navigate(Routes.FLASHCARDS) { launchSingleTop = true } },
                onOpenGraph = { navController.navigate(Routes.GRAPH) { launchSingleTop = true } },
                onOpenAttachments = { navController.navigate(Routes.ATTACHMENTS) { launchSingleTop = true } },
                onOpenReview = { navController.navigate(Routes.REVIEW) { launchSingleTop = true } }
            )
        }
        composable(
            route = Routes.EDIT,
            arguments = listOf(navArgument("noteId") { type = NavType.LongType })
        ) { entry ->
            val id = entry.arguments?.getLong("noteId") ?: 0L
            NoteEditScreen(
                noteId = id,
                viewModel = viewModel,
                repository = repository,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Routes.CATEGORIES) {
            CategoriesScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Routes.SEARCH) {
            SearchScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
                onOpenNote = { id -> navController.navigate(Routes.edit(id)) { launchSingleTop = true } }
            )
        }
        composable(Routes.SETTINGS) {
            SettingsScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
                onNoteImported = { id ->
                    navController.navigate(Routes.edit(id)) { launchSingleTop = true }
                }
            )
        }
        composable(Routes.TAGS) {
            TagsScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() }
            )
        }
        // F2: 回收站
        composable(Routes.TRASH) {
            TrashScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() }
            )
        }
        // F13: 统计
        composable(Routes.STATS) {
            StatsScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() }
            )
        }
        // 待办任务
        composable(Routes.TODOS) {
            TodoListScreen(
                onBack = { navController.popBackStack() }
            )
        }
        // 模板库
        composable(Routes.TEMPLATES) {
            TemplateGalleryScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
                onOpenNote = { id ->
                    navController.navigate(Routes.edit(id)) { launchSingleTop = true }
                }
            )
        }
        // 闪卡复习
        composable(Routes.FLASHCARDS) {
            FlashcardsScreen(
                onBack = { navController.popBackStack() },
                onOpenNote = { id ->
                    navController.navigate(Routes.edit(id)) { launchSingleTop = true }
                }
            )
        }
        // 双链图谱
        composable(Routes.GRAPH) {
            BacklinkGraphScreen(
                repository = repository,
                onBack = { navController.popBackStack() },
                onOpenNote = { id ->
                    navController.navigate(Routes.edit(id)) { launchSingleTop = true }
                }
            )
        }
        // v12: 附件中心
        composable(Routes.ATTACHMENTS) {
            AttachmentsScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
                onOpenNote = { id -> navController.navigate(Routes.edit(id)) { launchSingleTop = true } }
            )
        }
        // v12: 每日回顾 / 随机漫游
        composable(Routes.REVIEW) {
            DailyReviewScreen(
                viewModel = viewModel,
                onBack = { navController.popBackStack() },
                onOpenNote = { id -> navController.navigate(Routes.edit(id)) { launchSingleTop = true } }
            )
        }
        // v12: 系统分享 / 划词分享落地页
        composable(Routes.SHARE) {
            val content = currentSharedContent.value
            if (content != null) {
                ShareReceiveScreen(
                    content = content,
                    viewModel = viewModel,
                    onClose = {
                        onShareConsumed()
                        navController.popBackStack()
                    },
                    onOpenNote = { id ->
                        onShareConsumed()
                        navController.navigate(Routes.edit(id)) {
                            launchSingleTop = true
                            popUpTo(Routes.SHARE) { inclusive = true }
                        }
                    }
                )
            }
        }
    }
}
