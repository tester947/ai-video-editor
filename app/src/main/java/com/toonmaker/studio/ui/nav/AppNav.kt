package com.toonmaker.studio.ui.nav

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.toonmaker.studio.Studio
import com.toonmaker.studio.ui.screens.*

val LocalStudio = staticCompositionLocalOf<Studio> { error("no studio") }
val LocalNav = staticCompositionLocalOf<NavHostController> { error("no nav") }

object R {
    const val SPLASH = "splash"; const val ONBOARD = "onboard"; const val LOGIN = "login"
    const val HOME = "home"; const val PROJECTS = "projects"; const val ASSETS = "assets"; const val PROFILE = "profile"
    const val TYPE = "type"; const val IMPORT = "import"; const val TRIM = "trim"; const val ASPECT = "aspect"
    const val PROMPT = "ai_prompt"; const val ANALYZE = "ai_analyze"; const val PLAN = "ai_plan"; const val AI_PREVIEW = "ai_preview"; const val AI_REVIEW = "ai_review"
    const val EDITOR = "editor"; const val TOOLS = "tools"; const val ZOOM = "zoom"; const val CAPTIONS = "captions"; const val TEXT = "text"
    const val STICKERS = "stickers"; const val EFFECTS = "effects"; const val FILTERS = "filters"; const val TRANSITIONS = "transitions"
    const val SFX = "sfx"; const val MUSIC = "music"; const val VOICE = "voice"; const val AI_TOOLS = "ai_tools"; const val TEMPLATES = "templates"
    const val EXPORT = "export"; const val EXPORTING = "exporting"; const val DONE = "export_done"
    const val SETTINGS = "settings"; const val MODELS = "ai_models"; const val HELP = "help"; const val CROP = "crop"; const val SPEED = "speed"
    const val CLIP_TOOL = "clip_tool"; const val SCREEN_RECORD = "screen_record"; const val BACKUP = "backup"
    fun clipTool(kind: String) = "$CLIP_TOOL/$kind"
}

@Composable
fun AppNav(studio: Studio) {
    val nav = rememberNavController()
    CompositionLocalProvider(LocalStudio provides studio, LocalNav provides nav) {
        NavHost(
            nav, startDestination = R.SPLASH,
            enterTransition = { slideInHorizontally(tween(220)) { it / 6 } + fadeIn(tween(220)) },
            exitTransition = { fadeOut(tween(150)) },
            popEnterTransition = { fadeIn(tween(200)) },
            popExitTransition = { slideOutHorizontally(tween(200)) { it / 6 } + fadeOut(tween(200)) },
        ) {
            composable(R.SPLASH) { SplashScreen() }
            composable(R.ONBOARD) { OnboardingScreen() }
            composable(R.LOGIN) { LoginScreen() }
            composable(R.HOME) { MainTabs(0) }
            composable(R.PROJECTS) { MainTabs(1) }
            composable(R.ASSETS) { MainTabs(2) }
            composable(R.PROFILE) { MainTabs(3) }
            composable(R.TYPE) { ProjectTypeScreen() }
            composable(R.IMPORT) { ImportScreen() }
            composable(R.TRIM) { TrimScreen() }
            composable(R.ASPECT) { AspectScreen() }
            composable(R.PROMPT) { AiPromptScreen() }
            composable(R.ANALYZE) { AnalyzingScreen() }
            composable(R.PLAN) { PlanScreen() }
            composable(R.AI_PREVIEW) { AiPreviewScreen() }
            composable(R.AI_REVIEW) { AiReviewScreen() }
            composable(R.EDITOR) { EditorScreen() }
            composable(R.TOOLS) { EditToolsScreen() }
            composable(R.CROP) { CropScreen() }
            composable(R.SPEED) { SpeedScreen() }
            composable(R.ZOOM) { ZoomScreen() }
            composable(R.CAPTIONS) { CaptionsScreen() }
            composable(R.TEXT) { TextScreen() }
            composable(R.STICKERS) { StickersScreen() }
            composable(R.EFFECTS) { EffectsScreen() }
            composable(R.FILTERS) { FiltersScreen() }
            composable(R.TRANSITIONS) { TransitionsScreen() }
            composable(R.SFX) { SoundFxScreen() }
            composable(R.MUSIC) { MusicScreen() }
            composable(R.VOICE) { VoiceScreen() }
            composable(R.AI_TOOLS) { AiToolsScreen() }
            composable(R.TEMPLATES) { TemplatesScreen() }
            composable(R.EXPORT) { ExportScreen() }
            composable(R.EXPORTING) { ExportingScreen() }
            composable(R.DONE) { ExportDoneScreen() }
            composable(R.SETTINGS) { SettingsScreen() }
            composable(R.MODELS) { AiModelsScreen() }
            composable(R.HELP) { HelpScreen() }
            composable(R.SCREEN_RECORD) { ScreenRecordScreen() }
            composable(R.BACKUP) { BackupScreen() }
            composable("${R.CLIP_TOOL}/{kind}") { e -> ClipToolScreen(e.arguments?.getString("kind") ?: ClipToolKind.REVERSE) }
        }
    }
}

fun NavHostController.goHome() = navigate(R.HOME) { popUpTo(0) { inclusive = true }; launchSingleTop = true }
