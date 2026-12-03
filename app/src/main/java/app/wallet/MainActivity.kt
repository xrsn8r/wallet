package app.wallet

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Phase0App()
                }
            }
        }
    }
}

/** Which screen is showing. */
private sealed interface Screen {
    data object Login : Screen
    data object Shows : Screen
    data class Episodes(val show: Show) : Screen
    data class Player(val show: Show?, val episode: Episode?, val directUrl: String?) : Screen
}

@Composable
private fun Phase0App() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("wallet", Context.MODE_PRIVATE) }
    var client by remember { mutableStateOf<SeanimeClient?>(null) }
    var screen by remember { mutableStateOf<Screen>(Screen.Login) }

    when (val s = screen) {
        Screen.Login -> LoginScreen(
            savedUrl = prefs.getString("url", "") ?: "",
            hasSavedToken = prefs.getString("token", null) != null,
            onConnected = { c ->
                prefs.edit().putString("url", c.baseUrl).putString("token", c.token).apply()
                client = c
                screen = Screen.Shows
            },
            savedToken = { prefs.getString("token", null) },
            onPlayDirect = { url -> screen = Screen.Player(null, null, url) },
        )
        Screen.Shows -> {
            BackHandler { client?.close(); screen = Screen.Login }
            ShowsScreen(client!!) { screen = Screen.Episodes(it) }
        }
        is Screen.Episodes -> {
            BackHandler { screen = Screen.Shows }
            EpisodesScreen(client!!, s.show) { ep -> screen = Screen.Player(s.show, ep, null) }
        }
        is Screen.Player -> {
            val back = { screen = if (s.show != null) Screen.Episodes(s.show) else Screen.Login }
            BackHandler { back() }
            PlayerScreen(client, s.show, s.episode, s.directUrl, onBack = back)
        }
    }
}

// ---------------------------------------------------------------------------- login

@Composable
private fun LoginScreen(
    savedUrl: String,
    hasSavedToken: Boolean,
    savedToken: () -> String?,
    onConnected: (SeanimeClient) -> Unit,
    onPlayDirect: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(savedUrl) }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var directUrl by remember { mutableStateOf("") }

    fun connect(token: String) {
        busy = true
        message = "Connecting…"
        scope.launch {
            val c = SeanimeClient(url, token)
            try {
                message = c.connect()
                onConnected(c)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = "Failed: ${e.message ?: e.javaClass.simpleName}"
                c.close()
            } finally {
                busy = false
            }
        }
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("wallet · Phase 0 test", style = MaterialTheme.typography.headlineSmall)
        Text("Connect to your Seanime server.", color = Color.Gray)
        OutlinedTextField(
            value = url, onValueChange = { url = it },
            label = { Text("Server address") },
            placeholder = { Text("https://your-server.example.org") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        OutlinedTextField(
            value = password, onValueChange = { password = it },
            label = { Text("Server password") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(enabled = !busy && url.isNotBlank() && password.isNotEmpty(),
                onClick = { connect(SeanimeClient.sha256Hex(password)) }) { Text("Connect") }
            if (hasSavedToken) {
                OutlinedButton(enabled = !busy && url.isNotBlank(),
                    onClick = { savedToken()?.let { connect(it) } }) { Text("Use saved login") }
            }
        }
        if (busy) CircularProgressIndicator()
        if (message.isNotBlank()) Text(message)

        Spacer(Modifier.height(24.dp))
        HorizontalDivider()
        Text("Player-only test", style = MaterialTheme.typography.titleMedium)
        Text("Paste any direct video link to check mpv works on this phone, without Seanime.", color = Color.Gray)
        OutlinedTextField(
            value = directUrl, onValueChange = { directUrl = it },
            label = { Text("Video URL") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(enabled = directUrl.isNotBlank(), onClick = { onPlayDirect(directUrl.trim()) }) {
            Text("Play in mpv")
        }
    }
}

// ---------------------------------------------------------------------------- shows

@Composable
private fun ShowsScreen(client: SeanimeClient, onPick: (Show) -> Unit) {
    var shows by remember { mutableStateOf<List<Show>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(client) {
        runCatching { client.getCollection() }
            .onSuccess { shows = it }
            .onFailure { if (it !is CancellationException) error = it.message }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Text("Your AniList shows", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(16.dp))
        client.webSocketError?.let { Text("Live connection: $it", color = Color(0xFFFF8A80), modifier = Modifier.padding(horizontal = 16.dp)) }
        when {
            error != null -> Text("Couldn't load: $error", modifier = Modifier.padding(16.dp))
            shows == null -> CircularProgressIndicator(Modifier.padding(16.dp))
            shows!!.isEmpty() -> Text("Seanime returned no shows.", modifier = Modifier.padding(16.dp))
            else -> LazyColumn {
                var lastStatus: String? = null
                shows!!.forEach { show ->
                    if (show.listStatus != lastStatus) {
                        lastStatus = show.listStatus
                        item(key = "h-${show.listStatus}") {
                            Text(show.listStatus, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp))
                        }
                    }
                    item(key = show.id) {
                        Column(Modifier.fillMaxWidth().clickable { onPick(show) }.padding(horizontal = 16.dp, vertical = 10.dp)) {
                            Text(show.title)
                            Text("watched ${show.progress}/${show.totalEpisodes ?: "?"} · AniList #${show.id}",
                                fontSize = 12.sp, color = Color.Gray)
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------- episodes

@Composable
private fun EpisodesScreen(client: SeanimeClient, show: Show, onPick: (Episode) -> Unit) {
    var episodes by remember { mutableStateOf<List<Episode>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(show.id) {
        runCatching { client.getEpisodes(show.id) }
            .onSuccess { episodes = it }
            .onFailure { if (it !is CancellationException) error = it.message }
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Text(show.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(16.dp))
        when {
            error != null -> Text("Couldn't load episodes: $error", modifier = Modifier.padding(16.dp))
            episodes == null -> CircularProgressIndicator(Modifier.padding(16.dp))
            episodes!!.isEmpty() -> Text("Seanime returned no episodes.", modifier = Modifier.padding(16.dp))
            else -> LazyColumn {
                items(episodes!!, key = { it.number }) { ep ->
                    Column(Modifier.fillMaxWidth().clickable { onPick(ep) }.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(ep.title.ifBlank { "Episode ${ep.number}" })
                        Text(if (ep.number <= show.progress) "watched" else "AniDB ep ${ep.aniDBEpisode}",
                            fontSize = 12.sp, color = Color.Gray)
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------- player

@Composable
private fun PlayerScreen(client: SeanimeClient?, show: Show?, episode: Episode?, directUrl: String?, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    var streamUrl by remember { mutableStateOf(directUrl) }
    var failed by remember { mutableStateOf<String?>(null) }
    val status = remember { mutableStateListOf<String>() }
    val playerState = remember { PlayerState() }
    var view by remember { mutableStateOf<MpvView?>(null) }
    var showControls by remember { mutableStateOf(true) }
    var debugMessage by remember { mutableStateOf("") }
    val main = remember { Handler(Looper.getMainLooper()) }

    // Ask Seanime for a stream when we came from the episode list.
    LaunchedEffect(show?.id, episode?.number) {
        if (streamUrl != null || client == null || show == null || episode == null) return@LaunchedEffect
        try {
            streamUrl = client.requestStreamUrl(show.id, episode) { msg -> main.post { status.add(msg) } }
        } catch (e: CancellationException) {
            // Left the screen while waiting: tell Seanime to stop (must run even though we're cancelled).
            withContext(NonCancellable) { client.cancelStream() }
            throw e
        } catch (e: Exception) {
            failed = e.message ?: e.javaClass.simpleName
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val url = streamUrl
        if (url == null) {
            // Waiting for Seanime / Premiumize
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(listOfNotNull(show?.title, episode?.let { "Episode ${it.number}" }).joinToString(" · "),
                    style = MaterialTheme.typography.titleMedium, color = Color.White)
                if (failed == null) CircularProgressIndicator()
                status.forEach { Text(it, color = Color.LightGray, fontSize = 13.sp) }
                failed?.let {
                    Text("Could not get a stream: $it", color = Color(0xFFFF8A80))
                    TextButton(onClick = onBack) { Text("Back") }
                }
            }
        } else {
            MpvPlayer(url, playerState, Modifier.fillMaxSize()) { view = it }
            // Transparent tap layer above the video surface (native views can swallow touches).
            Box(Modifier.fillMaxSize().clickable { showControls = !showControls })

            if (playerState.buffering) {
                CircularProgressIndicator(Modifier.align(Alignment.Center))
            }

            if (showControls) {
                Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .background(Color(0xAA000000)).safeDrawingPadding().padding(12.dp)) {
                    Text("${fmt(playerState.position)} / ${fmt(playerState.duration)}", color = Color.White)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { view?.seekBy(-10) }) { Text("−10s") }
                        Button(onClick = { view?.togglePause() }) { Text(if (playerState.paused) "Play" else "Pause") }
                        TextButton(onClick = { view?.seekBy(30) }) { Text("+30s") }
                        TextButton(onClick = onBack) { Text("Close") }
                    }
                    // Phase 0 API checks: progress + server-side positions
                    if (client != null && show != null && episode != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                scope.launch {
                                    debugMessage = runCatching {
                                        client.saveContinuity(show.id, episode.number, playerState.position, playerState.duration)
                                        "Saved. Seanime now has: " + client.readContinuity(show.id)
                                    }.getOrElse { "Save position failed: ${it.message}" }
                                }
                            }) { Text("Save position to Seanime", fontSize = 12.sp) }
                            TextButton(onClick = {
                                scope.launch {
                                    debugMessage = runCatching {
                                        client.updateAniListProgress(show.id, episode.progressNumber, show.totalEpisodes)
                                        "AniList progress set to ${episode.progressNumber}."
                                    }.getOrElse { "AniList update failed: ${it.message}" }
                                }
                            }) { Text("Mark watched on AniList", fontSize = 12.sp) }
                        }
                    }
                    if (debugMessage.isNotBlank()) Text(debugMessage, color = Color.LightGray, fontSize = 12.sp)
                    playerState.log.takeLast(3).forEach { Text(it, color = Color(0xFFFFCC80), fontSize = 11.sp) }
                }
            }
        }
    }
}

private fun fmt(seconds: Double): String {
    val s = seconds.toInt().coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}
