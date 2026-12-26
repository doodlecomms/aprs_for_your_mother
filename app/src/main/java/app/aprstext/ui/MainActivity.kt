package app.aprstext.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.aprstext.radio.Engine
import app.aprstext.radio.RadioService

class MainActivity : ComponentActivity() {
    private val openPeer = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) openPeer.value = intent.getStringExtra(RadioService.PEER)
        val engine = Engine.get(this)
        setContent {
            val config by engine.settings.config.collectAsStateWithLifecycle()
            val dark = config.dark ?: isSystemInDarkTheme()
            // The clock and battery at the top have to stand out against the app's colours, not the phone's.
            LaunchedEffect(dark) {
                val bar = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark }
                enableEdgeToEdge(bar, bar)
            }
            AppTheme(dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    App(engine, openPeer.value) { openPeer.value = null }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openPeer.value = intent.getStringExtra(RadioService.PEER)
    }
}

@Composable
fun AppTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) darkColorScheme(
            primary = Color(0xFF7CC4FF), onPrimary = Color(0xFF00334F), primaryContainer = Color(0xFF1F4C6B), onPrimaryContainer = Color(0xFFD3EAFF),
            background = Color(0xFF101418), surface = Color(0xFF101418),
            surfaceContainer = Color(0xFF1B2127), surfaceContainerHigh = Color(0xFF262D34), secondaryContainer = Color(0xFF2B4A61), onSecondaryContainer = Color(0xFFD3EAFF),
            tertiaryContainer = Color(0xFF4A3A12), onTertiaryContainer = Color(0xFFFFE9B8), onSurfaceVariant = Color(0xFFBCC6CF),
        ) else lightColorScheme(
            primary = Color(0xFF0B62A8), onPrimary = Color.White, primaryContainer = Color(0xFFD3E6F8), onPrimaryContainer = Color(0xFF00213A),
            background = Color(0xFFFAFBFD), surface = Color(0xFFFAFBFD),
            surfaceContainer = Color(0xFFEDF1F6), surfaceContainerHigh = Color(0xFFE2E8EF), secondaryContainer = Color(0xFFCFE2F5), onSecondaryContainer = Color(0xFF00213A),
            tertiaryContainer = Color(0xFFFFF0CC), onTertiaryContainer = Color(0xFF3A2A00), onSurfaceVariant = Color(0xFF44505B),
        ),
        content = content,
    )
}

/** Screens are kept as a stack of short names: "home", "chat:N0AAA", "route:12,13"… */
@Composable
private fun App(engine: Engine, openPeer: String?, opened: () -> Unit) {
    var stack by rememberSaveable { mutableStateOf(arrayListOf("home")) }
    fun go(s: String) { stack = ArrayList(stack + s) }
    fun back() { if (stack.size > 1) stack = ArrayList(stack.dropLast(1)) }
    LaunchedEffect(openPeer) { if (openPeer != null) { stack = arrayListOf("home", "chat:$openPeer"); opened() } }
    BackHandler(stack.size > 1) { back() }
    val top = stack.last()
    val arg = top.substringAfter(':', "")
    when (top.substringBefore(':')) {
        "chat" -> ChatScreen(engine, arg, ::back, { go("chat:$it") }, { stack = ArrayList(stack.dropLast(1) + "chat:$it") }) { go("route:" + it.joinToString(",")) }
        "new" -> NewChatScreen(engine, ::back) { stack = arrayListOf("home", "chat:$it") }
        "contacts" -> ContactsScreen(engine, ::back) { go("chat:$it") }
        "radio" -> RadioScreen(engine, ::back)
        "settings" -> SettingsScreen(engine, ::back)
        "route" -> RouteScreen(engine, arg.split(',').mapNotNull { it.toLongOrNull() }, ::back)
        else -> HomeScreen(engine, ::go)
    }
}
