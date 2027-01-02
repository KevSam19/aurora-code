package com.androidcode.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.lifecycleScope
import com.androidcode.app.Brain
import com.androidcode.app.termux.TerminalSessions
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val brain: Brain by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) take(intent)
        if (brain.termux.externalInstalled && !brain.termux.permitted) {
            runCatching { requestPermissions(arrayOf(com.androidcode.app.shell.Termux.PERMISSION), 7) }
        }
        lifecycleScope.launch {
            for (request in TerminalSessions.openRequests) {
                TerminalSessions.pending = request
                if (brain.screens.lastOrNull() != "terminal") brain.screens.add("terminal")
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            val asked = getSharedPreferences("aurora", MODE_PRIVATE).getBoolean("asked_notifications", false)
            if (!asked) {
                getSharedPreferences("aurora", MODE_PRIVATE).edit().putBoolean("asked_notifications", true).apply()
                runCatching { requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 8) }
            }
        }
        setContent {
            AppTheme(brain.prefs) {
                val p = brain.prefs
                val wallpaperOn = p.wallpaper && brain.wallpaperFile.exists()
                val showAurora = p.auroraBg && !wallpaperOn
                Box(Modifier.fillMaxSize()) {
                    if (showAurora) AuroraBackdrop(animate = p.animations)
                    Surface(
                        Modifier.fillMaxSize(),
                        color = if (showAurora) Color.Transparent else MaterialTheme.colorScheme.surface,
                    ) {
                        AppReveal(p.animations) { Root(brain) }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        brain.checkFiles()
        brain.adbAutoConnect()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        take(intent)
    }

    private fun take(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) {
            intent?.getStringExtra("screen")?.let { target ->
                if (brain.screens.lastOrNull() != target) brain.screens.add(target)
            }
            return
        }
        val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        val uri = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
        lifecycleScope.launch {
            val pictures = listOfNotNull(uri?.let { brain.importPicture(it) })
            brain.openSession(null)
            brain.screens.clear()
            brain.shared = text to pictures
        }
    }
}

@Composable
private fun AppReveal(enabled: Boolean, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(!enabled) }
    LaunchedEffect(enabled) {
        if (enabled) {
            delay(30)
            shown = true
        }
    }
    val alpha by animateFloatAsState(if (shown) 1f else 0f, tween(560), label = "appAlpha")
    val scale by animateFloatAsState(if (shown) 1f else 0.96f, tween(680, easing = FastOutSlowInEasing), label = "appScale")
    val offset by animateFloatAsState(if (shown) 0f else 32f, tween(620, easing = FastOutSlowInEasing), label = "appOffset")
    Box(Modifier.fillMaxSize().graphicsLayer {
        this.alpha = alpha
        scaleX = scale
        scaleY = scale
        translationY = offset
    }) {
        content()
    }
}

@Composable
private fun Root(brain: Brain) {
    VpnAsk(brain)
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val top = brain.screens.lastOrNull()
    BackHandler(top != null) { brain.screens.removeAt(brain.screens.lastIndex) }
    BackHandler(top == null && drawer.isOpen) { scope.launch { drawer.close() } }
    val smooth = brain.prefs.animations
    AnimatedContent(
        top,
        transitionSpec = {
            if (!smooth) fadeIn(tween(120)) togetherWith fadeOut(tween(90))
            else {
                val forward = targetState != null
                (slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { if (forward) it / 5 else -it / 5 } +
                    fadeIn(tween(230))) togetherWith
                    (slideOutHorizontally(tween(200)) { if (forward) -it / 8 else it / 8 } + fadeOut(tween(170)))
            }
        },
        label = "screen",
    ) { screen ->
        val back = { if (brain.screens.isNotEmpty()) brain.screens.removeAt(brain.screens.lastIndex) }
        when {
            screen == null -> ModalNavigationDrawer(
                drawerState = drawer,
                drawerContent = { Drawer(brain) { scope.launch { drawer.close() } } },
            ) {
                ChatScreen(brain, openDrawer = { scope.launch { drawer.open() } })
            }
            screen == "providers" -> ProvidersScreen(brain, back)
            screen.startsWith("provider:") -> ProviderScreen(brain, screen.removePrefix("provider:"), back)
            screen == "config" -> ConfigScreen(brain, back)
            screen == "settings" -> SettingsScreen(brain, back)
            screen.startsWith("settings:") -> SettingsPage(brain, screen.removePrefix("settings:"), back)
            screen == "limits" -> LimitsScreen(brain, back)
            screen == "tools" -> ToolsScreen(brain, back)
            screen == "network" -> NetworkScreen(brain, back)
            screen == "terminal" -> com.androidcode.app.termux.TerminalScreen(brain, back)
            screen == "packages" -> com.androidcode.app.termux.PackagesScreen(brain, back)
            screen == "android" -> AndroidScreen(brain, back)
            screen == "autojb" -> ProfilesScreen(brain, back)
            screen == "engine" -> EngineScreen(brain, back)
            screen == "prompts" -> PromptsScreen(brain, back)
        }
    }
}
