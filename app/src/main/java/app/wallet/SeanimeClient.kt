package app.wallet

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class Show(
    val id: Int,
    val malId: Int?,
    val title: String,
    val listStatus: String,
    val progress: Int,
    val totalEpisodes: Int?,
)

data class Episode(
    val number: Int,
    val aniDBEpisode: String,
    val progressNumber: Int,
    val title: String,
)

class SeanimeException(message: String) : IOException(message)

/**
 * Talks to a Seanime server. See API_NOTES.md for where each call comes from.
 *
 * Login flow: open the /events websocket (it hands us a signed client ID),
 * then send that ID on every HTTP call so stream URLs are delivered to us.
 */
class SeanimeClient(serverUrl: String, /** sha256(password) as lowercase hex — see [sha256Hex]. */ val token: String) {

    val baseUrl: String = normalizeUrl(serverUrl)

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS) // stream/start searches torrents before answering
        .pingInterval(20, TimeUnit.SECONDS) // keeps the websocket alive through reverse proxies
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    @Volatile var clientId: String? = null
        private set
    @Volatile private var clientIdProof: String? = null
    @Volatile private var webSocket: WebSocket? = null
    @Volatile private var identity: CompletableDeferred<Unit>? = null

    /** Receives every websocket event while a stream is being requested. */
    @Volatile private var eventListener: ((type: String, payload: JsonElement) -> Unit)? = null

    /** Last websocket problem, shown on the test screen. */
    @Volatile var webSocketError: String? = null
        private set

    // ------------------------------------------------------------------ login

    /**
     * Checks the password and prepares the websocket.
     * Returns a short human-readable report of what worked.
     */
    suspend fun connect(): String {
        val report = StringBuilder()
        // 1. Password check (401 = wrong password)
        get("/api/v1/anilist/collection")
        report.append("Password accepted. ")
        // 2. Websocket (needed for streaming only)
        try {
            ensureWebSocket()
            report.append("Live connection OK.")
        } catch (e: Exception) {
            report.append("Live connection FAILED: ${e.message}. Lists will work, streaming will not.")
        }
        return report.toString()
    }

    private suspend fun ensureWebSocket() {
        if (webSocket != null && clientId != null) return
        val waiter = CompletableDeferred<Unit>()
        identity = waiter
        val wsUrl = baseUrl.replaceFirst(Regex("^http"), "ws") + "/events?token=$token"
        val request = Request.Builder().url(wsUrl).build()
        webSocket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) = handleEvent(text)

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val msg = when (response?.code) {
                    401 -> "server said wrong password (401)"
                    429 -> "too many attempts, wait a minute (429)"
                    null -> t.message ?: t.javaClass.simpleName
                    else -> "HTTP ${response.code}"
                }
                webSocketError = msg
                this@SeanimeClient.webSocket = null
                waiter.completeExceptionally(SeanimeException(msg))
                eventListener?.invoke("socket-closed", JsonPrimitive(msg))
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                this@SeanimeClient.webSocket = null
            }
        })
        withTimeout(15_000) { waiter.await() }
    }

    private fun handleEvent(text: String) {
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
        val type = obj["type"].str() ?: return
        val payload = obj["payload"] ?: JsonNull
        if (type == "client-identity") {
            val p = payload as? JsonObject
            clientId = p?.get("clientId").str()
            clientIdProof = p?.get("proof").str()
            identity?.complete(Unit)
            return
        }
        eventListener?.invoke(type, payload)
    }

    fun close() {
        webSocket?.close(1000, "bye")
        webSocket = null
    }

    // ------------------------------------------------------------------ library

    suspend fun getCollection(): List<Show> {
        val data = get("/api/v1/anilist/collection")
        val lists = data.obj("MediaListCollection")?.get("lists") as? JsonArray ?: return emptyList()
        val order = listOf("CURRENT", "REPEATING", "PAUSED", "PLANNING", "COMPLETED", "DROPPED")
        return lists.flatMap { listEl ->
            val list = listEl as? JsonObject ?: return@flatMap emptyList()
            val status = list["status"].str() ?: list["name"].str() ?: "OTHER"
            (list["entries"] as? JsonArray).orEmpty().mapNotNull { entryEl ->
                val entry = entryEl as? JsonObject ?: return@mapNotNull null
                val media = entry.obj("media") ?: return@mapNotNull null
                val title = media.obj("title")
                Show(
                    id = media["id"].int() ?: return@mapNotNull null,
                    malId = media["idMal"].int(),
                    title = title?.get("userPreferred").str()
                        ?: title?.get("english").str()
                        ?: title?.get("romaji").str() ?: "?",
                    listStatus = status,
                    progress = entry["progress"].int() ?: 0,
                    totalEpisodes = media["episodes"].int(),
                )
            }
        }.distinctBy { it.id }
            .sortedWith(compareBy({ order.indexOf(it.listStatus).let { i -> if (i < 0) 99 else i } }, { it.title }))
    }

    suspend fun getEpisodes(mediaId: Int): List<Episode> {
        val data = get("/api/v1/anime/episode-collection/$mediaId")
        return (data["episodes"] as? JsonArray).orEmpty().mapNotNull { el ->
            val e = el as? JsonObject ?: return@mapNotNull null
            val number = e["episodeNumber"].int() ?: return@mapNotNull null
            Episode(
                number = number,
                aniDBEpisode = e["aniDBEpisode"].str() ?: number.toString(),
                progressNumber = e["progressNumber"].int() ?: number,
                title = listOfNotNull(e["displayTitle"].str(), e["episodeTitle"].str()?.takeIf { it.isNotBlank() })
                    .joinToString(" · "),
            )
        }
    }

    // ------------------------------------------------------------------ streaming

    /**
     * Asks Seanime to find a release, send it to Premiumize and give us the link.
     * [onStatus] receives progress messages (called from a background thread).
     */
    suspend fun requestStreamUrl(mediaId: Int, episode: Episode, onStatus: (String) -> Unit): String {
        ensureWebSocket()
        val id = clientId ?: throw SeanimeException("no client ID from server")
        val result = CompletableDeferred<String>()
        eventListener = { type, payload ->
            when (type) {
                "external-player-open-url" -> {
                    val p = payload as? JsonObject
                    val url = p?.get("url").str()
                    val forMedia = p?.get("mediaId").int()
                    if (url != null && (forMedia == null || forMedia == 0 || forMedia == mediaId)) {
                        result.complete(url)
                    }
                }
                "debrid-stream-state" -> {
                    val p = payload as? JsonObject
                    val status = p?.get("status").str().orEmpty()
                    val message = p?.get("message").str().orEmpty()
                    val torrent = p?.get("torrentName").str().orEmpty()
                    onStatus("[$status] $message ${if (torrent.isNotBlank()) "($torrent)" else ""}".trim())
                    if (status == "failed") result.completeExceptionally(SeanimeException(message.ifBlank { "stream failed" }))
                }
                "error-toast", "warning-toast" -> onStatus("Server: ${payload.str() ?: payload}")
                "info-toast", "success-toast" -> onStatus("Server: ${payload.str() ?: payload}")
                "socket-closed" -> result.completeExceptionally(SeanimeException("live connection dropped: ${payload.str()}"))
            }
        }
        try {
            onStatus("Asking Seanime to find a release for episode ${episode.number}…")
            post("/api/v1/debrid/stream/start", buildJsonObject {
                put("mediaId", mediaId)
                put("episodeNumber", episode.number)
                put("aniDBEpisode", episode.aniDBEpisode)
                put("autoSelect", true)
                put("torrent", JsonNull)
                put("fileId", "")
                put("playbackType", "externalPlayerLink")
                put("clientId", id)
            })
            onStatus("Seanime accepted the request. Waiting for the Premiumize link…")
            return withTimeout(10 * 60_000) { result.await() }
        } finally {
            eventListener = null
        }
    }

    suspend fun cancelStream() {
        runCatching {
            post("/api/v1/debrid/stream/cancel", buildJsonObject {
                put("options", buildJsonObject { put("removeTorrent", false) })
            })
        }
    }

    // ------------------------------------------------------------------ progress

    suspend fun updateAniListProgress(mediaId: Int, progressNumber: Int, totalEpisodes: Int?) {
        post("/api/v1/library/anime-entry/update-progress", buildJsonObject {
            put("mediaId", mediaId)
            put("episodeNumber", progressNumber)
            put("totalEpisodes", totalEpisodes ?: 0)
        })
    }

    /** Server-side resume position ("Continuity"). Needs "watch continuity" enabled in Seanime. */
    suspend fun saveContinuity(mediaId: Int, episodeNumber: Int, currentTime: Double, duration: Double) {
        patch("/api/v1/continuity/item", buildJsonObject {
            put("options", buildJsonObject {
                put("mediaId", mediaId)
                put("episodeNumber", episodeNumber)
                put("currentTime", currentTime)
                put("duration", duration)
                put("kind", "external_player")
            })
        })
    }

    /** Returns a short description of what Seanime has stored for this show. */
    suspend fun readContinuity(mediaId: Int): String {
        val data = get("/api/v1/continuity/item/$mediaId")
        if (data["found"].str() != "true") return "nothing stored (or continuity is off / under 5% / over 90%)"
        val item = data.obj("item") ?: return "found, but empty"
        return "episode ${item["episodeNumber"].str()} at ${item["currentTime"].str()}s of ${item["duration"].str()}s"
    }

    /** The client ID the server associates with our HTTP calls (should equal [clientId]). */
    internal suspend fun serverSeenClientId(): String? = withContext(Dispatchers.IO) {
        http.newCall(Request.Builder().url("$baseUrl/api/v1/status").get().auth().build()).execute().use {
            it.header("X-Seanime-Client-Id")
        }
    }

    // ------------------------------------------------------------------ http helpers

    private fun Request.Builder.auth(): Request.Builder = apply {
        header("X-Seanime-Token", token)
        clientId?.let { header("X-Seanime-Client-Id", it) }
        clientIdProof?.let { header("X-Seanime-Client-Id-Proof", it) }
    }

    private suspend fun get(path: String): JsonObject =
        call(Request.Builder().url(baseUrl + path).get().auth().build())

    private suspend fun post(path: String, body: JsonObject): JsonObject =
        call(Request.Builder().url(baseUrl + path).post(body.toString().toRequestBody(JSON)).auth().build())

    private suspend fun patch(path: String, body: JsonObject): JsonObject =
        call(Request.Builder().url(baseUrl + path).patch(body.toString().toRequestBody(JSON)).auth().build())

    /** Runs a request and returns the "data" object (or wraps a non-object value as {"value": …}). */
    private suspend fun call(request: Request): JsonObject = withContext(Dispatchers.IO) {
        http.newCall(request).execute().use { res ->
            val text = res.body.string()
            val parsed = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            val error = parsed?.get("error").str()
            when {
                res.code == 401 -> throw SeanimeException("Wrong password (server answered 401)")
                res.code == 429 -> throw SeanimeException("Too many attempts — wait a minute and try again")
                !res.isSuccessful || error != null ->
                    throw SeanimeException(error ?: "HTTP ${res.code}: ${text.take(200)}")
                parsed == null -> throw SeanimeException("Not a Seanime server? Got: ${text.take(120)}")
            }
            when (val data = parsed!!["data"]) {
                is JsonObject -> data
                null -> JsonObject(emptyMap())
                else -> JsonObject(mapOf("value" to data))
            }
        }
    }

    companion object {
        private val JSON = "application/json".toMediaType()

        fun sha256Hex(s: String): String =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
                .joinToString("") { "%02x".format(it) }

        fun normalizeUrl(input: String): String {
            var u = input.trim().trimEnd('/')
            if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://$u"
            return u
        }
    }
}

// ---------------------------------------------------------------------- JSON helpers

private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull
private fun JsonElement?.int(): Int? = (this as? JsonPrimitive)?.intOrNull
private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
