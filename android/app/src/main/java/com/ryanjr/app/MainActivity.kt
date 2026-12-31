package com.ryanjr.app

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import kotlinx.coroutines.launch

/** Values shared by the Follow pages. */
object Shared

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val dark = when (Prefs.theme) { "dark" -> true; "light" -> false; else -> androidx.compose.foundation.isSystemInDarkTheme() }
            DisposableEffect(dark) {
                val bar = if (dark) androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT) else androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = bar, navigationBarStyle = bar)
                onDispose {}
            }
            AppTheme { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) { if (Api.signedIn) Root() else Login() } }
        }
    }
}

private data class Tab(val route: String, val label: String, val icon: ImageVector)
private val tabs = listOf(
    Tab("dashboard", "Home", Icons.Rounded.Home),
    Tab("feed", "Moments", Icons.Rounded.DynamicFeed),
    Tab("accounts", "Accounts", Icons.Rounded.Groups), Tab("me", "Mine", Icons.Rounded.Person),
)

@Composable
fun Root() {
    val nav = rememberNavController()
    PostNav.go = { p -> PostNav.cur = p; nav.navigate("post") }
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route ?: "dashboard"
    LaunchedEffect(Unit) { if (Backends.list().isNotEmpty()) Backends.ensureReachable(); Prefs.sync(); Me.refresh() }
    LaunchedEffect(Unit) { Access.refresh() }
    val visibleTabs = tabs.filter { when (it.route) { "dashboard" -> Access.can("views") || Access.can("likes"); "feed" -> Access.can("moments"); "accounts" -> Access.can("accounts"); else -> true } }
    // A tab the admin switched off is never shown; if you are standing on one, move to the first tab you may use.
    LaunchedEffect(Access.perms, Access.admin) {
        if (tabs.any { it.route == route } && visibleTabs.none { it.route == route }) nav.navigate(visibleTabs.first().route) { popUpTo(0) }
    }
    LaunchedEffect(Me.signedIn) {
        // Claim the daily coupons once a day on its own.
        if (Me.signedIn) {
            val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
            if (Api.prefs.getString("daily_day", "") != day) { try { Api.post("/api/daily?regions=${Api.prefs.getString("bonus_regions", "en")}"); Api.prefs.edit().putString("daily_day", day).apply() } catch (_: ApiError) {} }
        }
    }
    UpdatePrompt()
    ViewerHost()
    val isTab = visibleTabs.any { it.route == route } && !ChatState.open
    CompositionLocalProvider(LocalOpenProfile provides { nav.navigate("me") }) {
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        bottomBar = {
            AnimatedVisibility(isTab, enter = slideInVertically(tween(260)) { it } + fadeIn(tween(220)), exit = slideOutVertically(tween(200)) { it } + fadeOut(tween(160))) { Column { Box(Modifier.fillMaxWidth().height(0.6.dp).background(MaterialTheme.colorScheme.outlineVariant)); NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.82f)) {
                visibleTabs.forEach { t ->
                    NavigationBarItem(
                        selected = route == t.route, label = { Text(t.label, maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                        icon = { Icon(t.icon, t.label) },
                        onClick = { nav.navigate(t.route) { popUpTo("dashboard") { saveState = true }; launchSingleTop = true; restoreState = true } },
                    )
                }
            } } }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalBottomInset provides pad.calculateBottomPadding()) { NavHost(
            nav, "dashboard", Modifier,
            enterTransition = { fadeIn(tween(220)) + slideInHorizontally(tween(280)) { it / 14 } },
            exitTransition = { fadeOut(tween(160)) },
            popEnterTransition = { fadeIn(tween(220)) },
            popExitTransition = { fadeOut(tween(180)) + slideOutHorizontally(tween(260)) { it / 14 } },
        ) {
            composable("dashboard") { BooksScreen(open = { id, name -> nav.navigate("profile/${Uri.encode(id)}/${Uri.encode(name)}") }, favs = { nav.navigate("favs") }, comment = { nav.navigate("comment") }) }
            composable("chats") { GroupsPage(openProfile = { id, name -> nav.navigate("profile/${Uri.encode(id)}/${Uri.encode(name)}") }, back = { nav.popBackStack() }) }
            composable("accounts") { AccountsScreen { nav.navigate("create") } }
            composable("create") { CreateScreen { nav.popBackStack() } }
            composable("history") { HistoryScreen { nav.popBackStack() } }
            composable("settings") { SettingsScreen(open = { nav.navigate("set/$it") }, me = { nav.navigate("me") }, back = { nav.popBackStack() }) }
            composable("feed") { FeedScreen(openProfile = { id, name -> nav.navigate("profile/${Uri.encode(id)}/${Uri.encode(name)}") }, search = { nav.navigate("momentsearch") }, write = { nav.navigate("newpost") }) }
            composable("momentsearch") { MomentsSearchScreen(openProfile = { id, name -> nav.navigate("profile/${Uri.encode(id)}/${Uri.encode(name)}") }, back = { nav.popBackStack() }) }
            composable("newpost") { NewPostScreen { nav.popBackStack() } }
            composable("post") { PostDetailScreen({ nav.popBackStack() }) { id, name -> nav.navigate("profile/${Uri.encode(id)}/${Uri.encode(name)}") } }
            composable("library") { LibraryScreen { nav.popBackStack() } }
            composable("search") { SearchScreen { nav.popBackStack() } }
            composable("set/{id}") { b -> SettingsPage(b.arguments?.getString("id").orEmpty()) { nav.popBackStack() } }
            composable("me") { MeScreen(null, { k -> nav.navigate("list/${Uri.encode(Me.uid)}/$k/${Uri.encode(Me.name)}") }, { nav.navigate(it) }) }
            composable("profile") { ProfileScreen(Me.uid, Me.name, { nav.popBackStack() }, { k -> nav.navigate("list/${Uri.encode(Me.uid)}/$k/${Uri.encode(Me.name)}") }, { pid, pn -> nav.navigate("profile/${Uri.encode(pid)}/${Uri.encode(pn)}") }, mine = true, edit = { nav.navigate("edit") }, write = { nav.navigate("newpost") }) }
            composable("edit") { MeScreen({ nav.popBackStack() }, startEdit = true) }
            composable("favs") { FavsScreen({ nav.popBackStack() }) { id, name -> nav.navigate("profile/${Uri.encode(id)}/${Uri.encode(name)}") } }
            composable("blocked") { BlockedScreen({ nav.popBackStack() }) { id, name -> nav.navigate("profile/${Uri.encode(id)}/${Uri.encode(name)}") } }
            composable("comment") { CommentScreen { nav.popBackStack() } }
            composable("profile/{id}/{name}", listOf(navArgument("id") { type = NavType.StringType }, navArgument("name") { type = NavType.StringType })) { b ->
                val id = b.arguments?.getString("id").orEmpty(); val name = b.arguments?.getString("name").orEmpty()
                ProfileScreen(id, name, { nav.popBackStack() }, { k -> nav.navigate("list/${Uri.encode(id)}/$k/${Uri.encode(name)}") }, { pid, pn -> nav.navigate("profile/${Uri.encode(pid)}/${Uri.encode(pn)}") }, mine = id == Me.uid, edit = { nav.navigate("edit") }, write = { nav.navigate("newpost") })
            }
            composable("list/{id}/{kind}/{name}") { b ->
                val id = b.arguments?.getString("id").orEmpty(); val kind = b.arguments?.getString("kind").orEmpty(); val name = b.arguments?.getString("name").orEmpty()
                PeopleListScreen(id, kind, name, { nav.popBackStack() }) { pid, pn -> nav.navigate("profile/${Uri.encode(pid)}/${Uri.encode(pn)}") }
            }
        } }
        if (Me.signedIn) ProcessBubble(pad.calculateBottomPadding())
        }
    }
    }
}

@Composable
fun Login() {
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf(Api.base) }
    var id by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var err by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val saved = remember { Backends.list() }
    LaunchedEffect(Unit) { if (saved.isNotEmpty() && Backends.ensureReachable()) server = Api.base }
    Column(Modifier.fillMaxSize().systemBarsPadding().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Image(painterResource(R.drawable.liwoo_logo), "LIWOO", Modifier.height(150.dp))
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(server, { server = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Server") })
        if (saved.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                saved.forEach { b -> AssistChip({ server = b.optString("url") }, { Text(b.optString("name").ifBlank { b.optString("url") }, maxLines = 1) }) }
            }
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(id, { id = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("User ID") })
        Spacer(Modifier.height(8.dp))
        var showPass by remember { mutableStateOf(false) }
        OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Password") },
            visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = { IconButton({ showPass = !showPass }) { Icon(if (showPass) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (showPass) "Hide password" else "Show password") } })
        ErrorLine(err)
        Spacer(Modifier.height(16.dp))
        Button({
            busy = true; err = ""
            scope.launch { try { Api.changeBase(server); Api.login(id, pass); val n = Backends.probe(Api.base); if (n != null) Backends.add(Api.base, n) } catch (e: ApiError) { err = e.message ?: "Failed" }; busy = false }
        }, Modifier.fillMaxWidth(), enabled = !busy && id.isNotBlank() && pass.isNotBlank()) { Text("Sign in") }
    }
}
