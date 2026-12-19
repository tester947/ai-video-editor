package com.toonmaker.studio.ui.screens

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Help
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.toonmaker.studio.Studio
import com.toonmaker.studio.data.ProjectEntity
import com.toonmaker.studio.engine.audio.Synth
import com.toonmaker.studio.engine.render.Catalog
import com.toonmaker.studio.engine.render.Looks
import com.toonmaker.studio.ui.components.*
import com.toonmaker.studio.ui.nav.LocalNav
import com.toonmaker.studio.ui.nav.LocalStudio
import com.toonmaker.studio.ui.nav.R
import com.toonmaker.studio.ui.theme.Tm
import kotlinx.coroutines.launch
import java.io.File

/** Starts a creation flow: ai | manual | template | short. */
fun startFlow(studio: Studio, nav: androidx.navigation.NavHostController, flow: String, template: String? = null) {
    studio.pendingFlow = flow
    studio.pendingTemplate = template
    studio.pendingTrim = null
    studio.pendingAspect = null
    nav.navigate(R.IMPORT)
}

@Composable
fun MainTabs(tab: Int) {
    val nav = LocalNav.current
    Column(Modifier.fillMaxSize().background(Tm.Bg)) {
        Box(Modifier.weight(1f)) {
            when (tab) { 0 -> HomeScreen(); 1 -> ProjectsScreen(); 2 -> AssetsScreen(); else -> ProfileScreen() }
        }
        NavigationBar(containerColor = Tm.Surface, modifier = Modifier.navigationBarsPadding().height(64.dp), windowInsets = WindowInsets(0)) {
            val items = listOf(Triple("Home", Icons.Filled.Home, R.HOME), Triple("Projects", Icons.Filled.VideoLibrary, R.PROJECTS), Triple("Assets", Icons.Filled.Layers, R.ASSETS), Triple("Profile", Icons.Filled.Person, R.PROFILE))
            items.forEachIndexed { i, (label, icon, route) ->
                NavigationBarItem(
                    selected = tab == i,
                    onClick = { if (tab != i) nav.navigate(route) { popUpTo(R.HOME) { inclusive = route == R.HOME }; launchSingleTop = true } },
                    icon = { Icon(icon, label) }, label = { Text(label, fontSize = 11.sp) },
                    colors = NavigationBarItemDefaults.colors(selectedIconColor = Color.White, selectedTextColor = Tm.Accent, indicatorColor = Tm.Primary, unselectedIconColor = Tm.Muted, unselectedTextColor = Tm.Muted),
                )
            }
        }
    }
}

/** 6. Home dashboard */
@Composable
fun HomeScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val ctx = LocalContext.current
    val projects by studio.projects.collectAsState(initial = emptyList())
    var captureFile by remember { mutableStateOf<File?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.CaptureVideo()) { ok ->
        val f = captureFile
        if (ok && f != null && f.length() > 0) {
            studio.pendingFlow = "ai"; studio.pendingImport.value = listOf(Uri.fromFile(f)); nav.navigate(R.TRIM)
        }
    }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(30)) { uris ->
        if (uris.isNotEmpty()) { studio.pendingFlow = "manual"; studio.pendingImport.value = uris; nav.navigate(R.ASPECT) }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            BrandMark(36); Spacer(Modifier.width(10.dp))
            Text("ToonMaker AI Studio", color = Tm.Text, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
            IconButton(onClick = { nav.navigate(R.PROFILE) }) { Icon(Icons.Filled.WorkspacePremium, "Free plan", tint = Tm.Premium) }
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            HeroCard("AI Edit", "Describe & let AI edit", Icons.Filled.AutoAwesome, Tm.Gradient, Modifier.weight(1f)) { startFlow(studio, nav, "ai") }
            HeroCard("New Project", "Manual edit", Icons.Filled.Add, Tm.tile(1), Modifier.weight(1f)) { nav.navigate(R.TYPE) }
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuickTile("AI Short", Icons.Filled.ContentCut, Modifier.weight(1f)) { startFlow(studio, nav, "short") }
            QuickTile("Templates", Icons.Filled.Dashboard, Modifier.weight(1f)) { nav.navigate(R.TEMPLATES) }
            QuickTile("Camera", Icons.Filled.Videocam, Modifier.weight(1f)) {
                val f = File(ctx.filesDir, "captures/cam_${System.currentTimeMillis()}.mp4").also { it.parentFile?.mkdirs() }
                captureFile = f
                runCatching { camera.launch(FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)) }
                    .onFailure { Toast.makeText(ctx, "No camera app found", Toast.LENGTH_SHORT).show() }
            }
            QuickTile("Slideshow", Icons.Filled.PhotoLibrary, Modifier.weight(1f)) {
                photos.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            QuickTile("Record", Icons.Filled.ScreenshotMonitor, Modifier.weight(1f)) { nav.navigate(R.SCREEN_RECORD) }
        }
        SectionTitle("Recent Projects", "See All") { nav.navigate(R.PROJECTS) }
        if (projects.isEmpty()) {
            Card(Modifier.padding(horizontal = 16.dp).fillMaxWidth(), brush = Tm.GradientSoft) {
                Text("No projects yet", color = Tm.Text, fontWeight = FontWeight.Bold)
                Text("Tap AI Edit, pick a video and tell the AI what you want. Try: \"Make a 30-second short with captions and music\".", color = Tm.Muted, fontSize = 13.sp)
            }
        }
        projects.take(5).forEach { p -> ProjectRow(p) }
        Spacer(Modifier.height(16.dp))
        Card(Modifier.padding(16.dp).fillMaxWidth(), onClick = { nav.navigate(R.HELP) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconCircle(Icons.Filled.Lightbulb, Tm.tile(4), 36.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Tip: talk to the AI like a director", color = Tm.Text, fontWeight = FontWeight.SemiBold)
                    Text("\"Make it funny, 20 seconds, add emojis and a whoosh on every cut\"", color = Tm.Muted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun HeroCard(title: String, sub: String, icon: ImageVector, brush: androidx.compose.ui.graphics.Brush, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.height(130.dp).clip(RoundedCornerShape(18.dp)).background(brush).clickable(onClick = onClick).padding(16.dp)) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) { Icon(icon, null, tint = Color.White) }
        Spacer(Modifier.weight(1f))
        Text(title, color = Color.White, fontWeight = FontWeight.ExtraBold, fontSize = 18.sp)
        Text(sub, color = Color.White.copy(alpha = 0.85f), fontSize = 12.sp)
    }
}

@Composable
private fun QuickTile(label: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(Tm.Surface).clickable(onClick = onClick).padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, label, tint = Tm.Ai)
        Spacer(Modifier.height(6.dp))
        Text(label, color = Tm.Text, fontSize = 11.sp, maxLines = 1)
    }
}

@Composable
fun ProjectRow(p: ProjectEntity) {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(14.dp)).background(Tm.Surface)
            .clickable { scope.launch { if (studio.openProject(p.id)) nav.navigate(R.EDITOR) } }.padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MediaThumb(p.sourceUri, Modifier.size(width = 84.dp, height = 56.dp).clip(RoundedCornerShape(10.dp)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name, color = Tm.Text, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${fmtTime(p.durationMs)} • ${minOf(p.width, p.height)}p", color = Tm.Muted, fontSize = 12.sp)
        }
        if (p.favorite) Icon(Icons.Filled.Favorite, null, tint = Tm.Accent, modifier = Modifier.size(16.dp))
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "More", tint = Tm.Muted) }
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; rename = true })
                DropdownMenuItem(text = { Text("Duplicate") }, onClick = { menu = false; studio.duplicateProject(p.id) })
                DropdownMenuItem(text = { Text(if (p.favorite) "Unfavourite" else "Favourite") }, onClick = { menu = false; studio.toggleFavorite(p.id) })
                DropdownMenuItem(text = { Text("Delete", color = Tm.Error) }, onClick = { menu = false; confirmDelete = true })
            }
        }
    }
    if (rename) {
        var name by remember { mutableStateOf(p.name) }
        AlertDialog(onDismissRequest = { rename = false },
            confirmButton = { TextButton(onClick = { studio.renameProject(p.id, name.trim().ifBlank { p.name }); rename = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { rename = false }) { Text("Cancel") } },
            title = { Text("Rename project") }, text = { OutlinedTextField(name, { name = it }, singleLine = true) })
    }
    if (confirmDelete) {
        AlertDialog(onDismissRequest = { confirmDelete = false },
            confirmButton = { TextButton(onClick = { studio.deleteProject(p.id); confirmDelete = false }) { Text("Delete", color = Tm.Error) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
            title = { Text("Delete \"${p.name}\"?") }, text = { Text("The project and its edits are removed. Your original video stays in your gallery.") })
    }
}

/** 31. Projects list */
@Composable
fun ProjectsScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val projects by studio.projects.collectAsState(initial = emptyList())
    var q by remember { mutableStateOf("") }
    var filter by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Projects", color = Tm.Text, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
            IconButton(onClick = { nav.navigate(R.TYPE) }) { Icon(Icons.Filled.AddCircle, "New project", tint = Tm.Primary, modifier = Modifier.size(32.dp)) }
        }
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), placeholder = { Text("Search projects") },
            leadingIcon = { Icon(Icons.Filled.Search, null) }, singleLine = true, shape = RoundedCornerShape(14.dp))
        PillTabs(listOf("All", "Favourites"), filter, { filter = it })
        val shown = projects.filter { (filter == 0 || it.favorite) && it.name.contains(q, ignoreCase = true) }
        if (shown.isEmpty()) Hint(if (projects.isEmpty()) "Your projects will show here." else "No matching projects.")
        LazyColumn(Modifier.fillMaxSize()) { items(shown, key = { it.id }) { ProjectRow(it) } }
    }
}

/** 36. Assets (built-in packs) */
@Composable
fun AssetsScreen() {
    val nav = LocalNav.current
    val packs = listOf(
        Triple("Sound effects", "${Catalog.SFX.size} sounds • generated on device", Icons.Filled.GraphicEq) to R.SFX,
        Triple("Music library", "${Synth.MOODS.size} moods • any length • royalty free", Icons.Filled.MusicNote) to R.MUSIC,
        Triple("Emojis & stickers", "${Catalog.EMOJIS.size + Catalog.STICKERS.size + Catalog.GIFS.size} items", Icons.Filled.EmojiEmotions) to R.STICKERS,
        Triple("Effects", "${Catalog.EFFECTS.size} effects", Icons.Filled.AutoFixHigh) to R.EFFECTS,
        Triple("Filters & LUTs", "${Looks.ALL.size} looks", Icons.Filled.Tune) to R.FILTERS,
        Triple("Transitions", "${Catalog.TRANSITIONS.size} transitions", Icons.Filled.SwapHoriz) to R.TRANSITIONS,
        Triple("Text styles", "${Catalog.TEXT_STYLES.size} styles", Icons.Filled.TextFields) to R.TEXT,
        Triple("Templates", "10 AI templates", Icons.Filled.Dashboard) to R.TEMPLATES,
    )
    val studio = LocalStudio.current
    val open by studio.open.collectAsState()
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Text("Assets", color = Tm.Text, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(16.dp))
        Hint("Everything is built in, free and works offline. Open a project to add assets to it.")
        LazyVerticalGrid(GridCells.Fixed(2), contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(packs) { (t, route) ->
                Card(onClick = { nav.navigate(route) }, padding = 14.dp) {
                    IconCircle(t.third, Tm.tile(packs.indexOfFirst { it.first == t }), 40.dp)
                    Spacer(Modifier.height(10.dp))
                    Text(t.first, color = Tm.Text, fontWeight = FontWeight.Bold)
                    Text(t.second, color = Tm.Muted, fontSize = 12.sp)
                    Spacer(Modifier.height(6.dp))
                    Text(if (open != null || route == R.TEMPLATES) "Installed ✓" else "Installed ✓ • open a project to use", color = Tm.Success, fontSize = 11.sp)
                }
            }
        }
    }
}

/** 37. Profile */
@Composable
fun ProfileScreen() {
    val studio = LocalStudio.current
    val nav = LocalNav.current
    val s by studio.settings.state.collectAsState()
    val projects by studio.projects.collectAsState(initial = emptyList())
    var edit by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(88.dp).clip(CircleShape).background(Tm.Gradient), contentAlignment = Alignment.Center) {
                Text(s.userName.take(1).uppercase(), color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.ExtraBold)
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.userName, color = Tm.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                IconButton(onClick = { edit = true }) { Icon(Icons.Filled.Edit, "Edit name", tint = Tm.Muted, modifier = Modifier.size(18.dp)) }
            }
            Row(Modifier.clip(RoundedCornerShape(50)).background(Tm.Premium.copy(alpha = 0.15f)).padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.WorkspacePremium, null, tint = Tm.Premium, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                Text("Free forever • open source • offline", color = Tm.Premium, fontSize = 12.sp)
            }
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Stat("Projects", projects.size.toString(), Modifier.weight(1f))
            Stat("Minutes edited", (projects.sumOf { it.durationMs } / 60000).toString(), Modifier.weight(1f))
            Stat("Exports", projects.count { it.lastExportUri != null }.toString(), Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        val account by studio.account.profile.collectAsState()
        MenuRow(Icons.Filled.CloudUpload, "Google Drive backup", account?.email ?: "Not signed in") { nav.navigate(R.BACKUP) }
        MenuRow(Icons.Filled.Settings, "Settings") { nav.navigate(R.SETTINGS) }
        MenuRow(Icons.Filled.Memory, "AI models") { nav.navigate(R.MODELS) }
        MenuRow(Icons.Filled.Layers, "Asset packs") { nav.navigate(R.ASSETS) }
        MenuRow(Icons.AutoMirrored.Filled.Help, "Help & tips") { nav.navigate(R.HELP) }
    }
    if (edit) {
        var name by remember { mutableStateOf(s.userName) }
        AlertDialog(onDismissRequest = { edit = false },
            confirmButton = { TextButton(onClick = { studio.settings.update { it.copy(userName = name.trim().ifBlank { "Creator" }) }; edit = false }) { Text("Save") } },
            title = { Text("Your name") }, text = { OutlinedTextField(name, { name = it }, singleLine = true) })
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(Tm.Surface).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = Tm.Text, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
        Text(label, color = Tm.Muted, fontSize = 11.sp)
    }
}

@Composable
fun MenuRow(icon: ImageVector, label: String, sub: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Tm.Ai)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) { Text(label, color = Tm.Text, fontSize = 15.sp); if (sub != null) Text(sub, color = Tm.Muted, fontSize = 12.sp) }
        Icon(Icons.Filled.ChevronRight, null, tint = Tm.Muted)
    }
}

@Suppress("unused") private val unusedFav = Icons.Outlined.FavoriteBorder
@Suppress("unused") private fun Modifier.outline() = this.border(1.dp, Tm.Line, RoundedCornerShape(12.dp))
