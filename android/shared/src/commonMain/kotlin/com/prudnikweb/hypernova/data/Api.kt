// Modified by Leonardo Merza, 2026. See NOTICE.
// The server's REST API and WebSocket: one request and its errors, file downloads, the app's shared HTTP
// clients, and why a request failed in terms a person can be told (SPEC.md, section 1).
package com.prudnikweb.hypernova.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import com.prudnikweb.hypernova.data.files.FetchResult
import com.prudnikweb.hypernova.data.files.OpenedFile
import com.prudnikweb.hypernova.data.files.ResumePoint
import com.prudnikweb.hypernova.data.files.writePlaceFor
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.Buffer
import okio.BufferedSink
import org.json.JSONObject
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.net.UnknownHostException
import java.net.UnknownServiceException
import java.util.IdentityHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private val JSON_TYPE: MediaType = "application/json; charset=utf-8".toMediaType()

/** Why a request failed, in terms a person can be told. */
enum class Issue {
    /** The device itself has no network (set by callers, never by [Http.problemOf]). */
    Offline,
    /** The server's name doesn't resolve. */
    NoName,
    /** Nothing answered: asleep, offline, or not on its network. */
    NoRoute,
    /** The machine answered but nothing listens: the server program isn't running. */
    Stopped,
    /** The secure connection failed. */
    BadTls,
    /** A plain-`http` address where only `https` is allowed. */
    Unencrypted,
    /** The token was refused: this device was unpaired. */
    Unenrolled,
    /** A pairing code expired or was used (set by the pairing code, never here). */
    CodeSpent,
    /** The server answered with an error, or something it sent can't be read. */
    HostFault,
    /** The server speaks a newer protocol than this app: the person must update the app. */
    AppOutdated,
    /** The server speaks an older protocol than this app: the person must update the server. */
    ServerOutdated;

    /**
     * This entry's word from before the Kotlin rename (`NoNetwork`, `Server`…), kept as data: it is
     * [CallerException]'s message when none is given, and a message can reach a person.
     */
    internal val word: String
        get() = when (this) {
            Offline -> "NoNetwork"
            NoName -> "NoName"
            NoRoute -> "Unreachable"
            Stopped -> "NotRunning"
            BadTls -> "Tls"
            Unencrypted -> "Cleartext"
            Unenrolled -> "Unauthorized"
            CodeSpent -> "CodeExpired"
            HostFault -> "Server"
            AppOutdated -> "AppOutdated"
            ServerOutdated -> "ServerOutdated"
        }
}

/**
 * A request that failed: why ([issue]), the HTTP [httpCode] (0 when there was no answer), the server's
 * error [causeWord] and [trouble] object when it sent one. [sentence] is exactly the message given.
 */
class CallerException(
    val issue: Issue,
    val httpCode: Int = 0,
    val causeWord: String? = null,
    message: String? = null,
    cause: Throwable? = null,
    val trouble: JSONObject? = null,
) : IOException(message ?: issue.word, cause) {
    val sentence: String? = message
}

/** The app's shared HTTP clients, and failures in a person's terms. */
object Http {
    /** True on a desktop once it pairs: only `https`/`wss` may go out. Read at each request. */
    @Volatile var httpsOnly: Boolean = false

    /** Refuses a plain-http request while [httpsOnly], before anything is sent. */
    private val cleartextGuard = Interceptor { chain ->
        val request = chain.request()
        if (httpsOnly && !request.url.isHttps) {
            throw UnknownServiceException("CLEARTEXT communication to ${request.url.host} not permitted: https only")
        }
        chain.proceed(request)
    }

    /** One client for the whole app. */
    val plain: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .addInterceptor(cleartextGuard)
        .eventListenerFactory(DebugNet.events)
        .build()

    /** For big or slow transfers: [plain]'s setup, a queue of its own, two-minute read and write timeouts. */
    val transfers: OkHttpClient = plain.newBuilder()
        .dispatcher(Dispatcher())
        .readTimeout(2, TimeUnit.MINUTES)
        .writeTimeout(2, TimeUnit.MINUTES)
        .build()

    /** How many links (causes or suppressed exceptions) [problemOf] follows looking for "refused". */
    private const val MAX_LINKS = 6

    /** Any throwable as an [CallerException] with it as the cause; never throws. */
    fun problemOf(e: Throwable): CallerException {
        if (e is CallerException) return e
        val problem = when (e) {
            is UnknownHostException -> Issue.NoName
            is ConnectException -> if (saysRefused(e)) Issue.Stopped else Issue.NoRoute
            is NoRouteToHostException, is SocketTimeoutException -> Issue.NoRoute
            is SSLException -> Issue.BadTls
            is UnknownServiceException -> Issue.Unencrypted
            else -> Issue.NoRoute
        }
        return CallerException(problem, cause = e)
    }

    /** "refused" in [e]'s message, its causes' or their suppressed exceptions', at most [MAX_LINKS] links away. */
    private fun saysRefused(e: Throwable): Boolean {
        val seen = IdentityHashMap<Throwable, Unit>()
        val queue = ArrayDeque<Pair<Throwable, Int>>()
        queue.addLast(e to 0)
        while (queue.isNotEmpty()) {
            val (t, depth) = queue.removeFirst()
            if (seen.put(t, Unit) != null) continue
            try {
                if (t.message?.contains("refused", ignoreCase = true) == true) return true
                if (depth >= MAX_LINKS) continue
                t.cause?.let { queue.addLast(it to depth + 1) }
                for (s in t.suppressed) queue.addLast(s to depth + 1)
            } catch (x: Exception) {
                // A throwable whose getMessage/getCause misbehaves: nothing more to learn from it.
            }
        }
        return false
    }
}

/**
 * The server paired at [root], authenticated with this device's [token] (null while pairing). Requests go by
 * [lane]: [fixed] when given, else the route [OpenLanes] answers now.
 */
class Caller(val root: String, private val token: String?, private val fixed: HttpLane? = null) {
    init {
        DebugScrub.remember(token)
    }

    fun lane(): HttpLane = fixed ?: OpenLanes.lane(root)

    fun address(path: String): String = lane().root.trimEnd('/') + path

    suspend fun get(path: String, max: Long = 8L * 1024 * 1024): JSONObject =
        json(lane().http, request(address(path)).get().build(), max)

    suspend fun getSlow(path: String): JSONObject =
        json(lane().transfers, request(address(path)).get().build(), MAX_JSON)

    suspend fun send(path: String, body: JSONObject = JSONObject()): JSONObject =
        json(lane().http, request(address(path)).post(body.toString().toRequestBody(JSON_TYPE)).build(), MAX_JSON)

    suspend fun postSlow(path: String, body: JSONObject = JSONObject()): JSONObject =
        json(lane().transfers, request(address(path)).post(body.toString().toRequestBody(JSON_TYPE)).build(), MAX_JSON)

    suspend fun replace(path: String, body: JSONObject): JSONObject =
        json(lane().http, request(address(path)).put(body.toString().toRequestBody(JSON_TYPE)).build(), MAX_JSON)

    suspend fun erase(path: String): JSONObject =
        json(lane().http, request(address(path)).delete().build(), MAX_JSON)

    suspend fun transfer(path: String, file: Transfer): JSONObject =
        json(lane().transfers, request(address(path)).post(StreamBody(file)).build(), MAX_JSON)

    /** A file's raw bytes, at most [max]. */
    suspend fun openFile(path: String, max: Long = 20L * 1024 * 1024): OpenedFile {
        val read = call(lane().http, request(address(path)).get().build(), max)
        if (read.status !in 200..299) throw refusalOf(read.status, read.text())
        return OpenedFile(read.bytes, read.type, read.viewOnly)
    }

    /** Streams a file to [target], resuming from [resume] when given. */
    suspend fun fetch(
        pathOrUrl: String,
        target: File,
        resume: ResumePoint?,
        onStart: (etag: String?) -> Unit = {},
        onProgress: (done: Long, total: Long) -> Unit,
    ): FetchResult {
        val builder = request(if (pathOrUrl.startsWith("http")) pathOrUrl else address(pathOrUrl))
        if (resume != null) {
            builder.header("Range", "bytes=${resume.fromByte}-")
            builder.header("If-Range", resume.tag)
        }
        val call = lane().http.newCall(builder.get().build())
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            val worker = Thread({
                try {
                    val result = fetch(call, target, resume, onStart, onProgress)
                    cont.resume(result)
                } catch (t: Throwable) {
                    // After cancellation the coroutine already ended as cancelled: this resume is ignored.
                    if (call.isCanceled()) cont.resumeWithException(CancellationException("download cancelled"))
                    else cont.resumeWithException(Http.problemOf(t))
                }
            }, "api-download")
            worker.isDaemon = true
            worker.start()
        }
    }

    fun openLive(path: String, listener: WebSocketListener): WebSocket {
        val u = address(path)
        val ws = if (u.startsWith("http")) "ws" + u.substring(4) else u
        val route = lane()
        return route.http.newWebSocket(request(ws).build(), listener)
    }

    // ── Internals ──

    /** Every request: the protocol this app speaks, and the bearer header when there's a token. */
    private fun request(url: String): Request.Builder {
        val b = Request.Builder().url(url).header(PROTOCOL_HEADER, PROTOCOL.toString())
        if (token != null) b.header("Authorization", "Bearer $token")
        return b
    }

    /** A body that streams [file] as OkHttp writes it. */
    private class StreamBody(private val file: Transfer) : RequestBody() {
        override fun contentType(): MediaType? = file.mediaType.toMediaTypeOrNull()
        override fun contentLength(): Long = file.byteCount
        override fun writeTo(sink: BufferedSink) {
            val out = sink.outputStream()
            // The caller's code may close what it's given: the sink stays OkHttp's to close.
            val guarded = object : OutputStream() {
                override fun write(b: Int) = out.write(b)
                override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                override fun flush() = out.flush()
                override fun close() = out.flush()
            }
            file.pour(guarded)
            out.flush()
        }
    }

    /** An answer read whole, at most the asked size. */
    private class Read(val status: Int, val bytes: ByteArray, val type: String?, val viewOnly: Boolean) {
        fun text(): String = String(bytes, Charsets.UTF_8)
    }

    private suspend fun json(client: OkHttpClient, request: Request, max: Long): JSONObject {
        val read = call(client, request, max)
        if (read.status !in 200..299) throw refusalOf(read.status, read.text())
        val text = read.text()
        if (text.isBlank()) {
            if (request.method == "GET") throw CallerException(Issue.HostFault, read.status, "empty_body")
            return JSONObject()
        }
        return withContext(Dispatchers.Default) {
            try {
                JSONObject(text)
            } catch (e: Exception) {
                throw CallerException(Issue.HostFault, read.status, "bad_json")
            }
        }
    }

    /** One call on OkHttp's own threads; cancelling the coroutine cancels it. */
    private suspend fun call(client: OkHttpClient, request: Request, max: Long): Read {
        val call = client.newCall(request)
        return suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    cont.resumeWithException(Http.problemOf(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val read = response.use { readCapped(it, max) }
                        cont.resume(read)
                    } catch (t: Throwable) {
                        cont.resumeWithException(Http.problemOf(t))
                    }
                }
            })
        }
    }

    private fun readCapped(response: Response, max: Long): Read {
        val body = response.body ?: return Read(response.code, ByteArray(0), null, viewOnly(response))
        return Read(response.code, cappedBytes(body, max), body.contentType()?.let { "${it.type}/${it.subtype}" }, viewOnly(response))
    }

    private fun viewOnly(response: Response) = response.header(VIEW_ONLY_HEADER) == "1"

    private fun fetch(
        call: Call,
        target: File,
        resume: ResumePoint?,
        onStart: (String?) -> Unit,
        onProgress: (Long, Long) -> Unit,
    ): FetchResult {
        call.execute().use { response ->
            val status = response.code
            if (status == 416) {
                target.delete()
                throw CallerException(Issue.NoRoute, 416, "range")
            }
            val body = response.body ?: throw EOFException("The connection dropped.")
            if (status !in 200..299) {
                throw refusalOf(status, String(cappedBytes(body, MAX_ERROR_BODY, tooLarge = false), Charsets.UTF_8))
            }
            val place = writePlaceFor(status, resume?.fromByte ?: 0L, response.header("Content-Range"), body.contentLength())
            if (place == null) {
                target.delete()
                throw CallerException(Issue.NoRoute, status, "bad_range")
            }
            val total = if (place.total > 0) place.total else -1L
            val etag = response.header("ETag")
            onStart(etag)
            target.absoluteFile.parentFile?.mkdirs()
            var done = place.startAt
            FileOutputStream(target, place.startAt > 0).use { out ->
                onProgress(done, total)
                var last = System.nanoTime()
                val buf = ByteArray(64 * 1024)
                val input = body.byteStream()
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (n == 0) continue
                    out.write(buf, 0, n)
                    done += n
                    val now = System.nanoTime()
                    if (now - last >= PROGRESS_EVERY_NS) {
                        last = now
                        onProgress(done, total)
                    }
                }
                out.flush()
            }
            onProgress(done, total)
            if (total > 0 && done < total) throw EOFException("The connection dropped.")
            return FetchResult(done, etag)
        }
    }

    companion object {
        /** The protocol this app speaks, sent with every request as [PROTOCOL_HEADER]. */
        const val PROTOCOL = 2
        const val PROTOCOL_HEADER = "Protocol"

        private const val VIEW_ONLY_HEADER = "Watch-Only"
        private const val MAX_JSON = 8L * 1024 * 1024
        private const val MAX_ERROR_BODY = 1L * 1024 * 1024
        private const val PROGRESS_EVERY_NS = 80_000_000L

        /**
         * At most [max] bytes of [body]: over that, by its declared length or as read, a 413 `too_large`
         * (or, without [tooLarge], just the first [max] bytes).
         */
        private fun cappedBytes(body: ResponseBody, max: Long, tooLarge: Boolean = true): ByteArray {
            val declared = body.contentLength()
            if (tooLarge && declared > max) throw CallerException(Issue.HostFault, 413, "too_large")
            val source = body.source()
            val buffer = Buffer()
            while (buffer.size <= max) {
                val n = source.read(buffer, 64L * 1024)
                if (n < 0) break
            }
            if (buffer.size > max) {
                if (tooLarge) throw CallerException(Issue.HostFault, 413, "too_large")
                return buffer.readByteArray(max)
            }
            return buffer.readByteArray()
        }

        /**
         * The server's refusal `{"refusal": {"cause", "sentence"}}` (or none) as an [CallerException]. A 426 is a
         * protocol mismatch: [Issue.ServerOutdated] for the cause `server_too_old`, else [Issue.AppOutdated].
         */
        fun refusalOf(status: Int, body: String): CallerException {
            val refusal = try {
                JSONObject(body).child("refusal")
            } catch (e: Exception) {
                null
            }
            val cause = refusal?.text("cause")
            val problem = when {
                status == 426 -> if (cause == SERVER_TOO_OLD) Issue.ServerOutdated else Issue.AppOutdated
                status == 401 -> Issue.Unenrolled
                status in 502..504 && refusal == null -> Issue.Stopped
                else -> Issue.HostFault
            }
            return CallerException(problem, status, cause, refusal?.text("sentence"), trouble = refusal)
        }

        /** The refusal's cause when the server's protocol is older than this app's. */
        private const val SERVER_TOO_OLD = "server_too_old"

        /** [path] as a query string value (`/a b` → `%2Fa+b`). */
        fun escape(path: String): String = URLEncoder.encode(path, "UTF-8")
    }
}
