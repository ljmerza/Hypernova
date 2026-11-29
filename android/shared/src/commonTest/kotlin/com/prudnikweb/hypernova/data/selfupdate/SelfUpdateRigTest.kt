package com.prudnikweb.hypernova.data.selfupdate

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import com.prudnikweb.hypernova.data.Server
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import com.prudnikweb.hypernova.data.AppOffer
import com.prudnikweb.hypernova.data.HttpLane
import com.prudnikweb.hypernova.data.Enrolment
import com.prudnikweb.hypernova.data.LaneKind
import com.prudnikweb.hypernova.data.UpgradeSteps
import com.prudnikweb.hypernova.data.UpgradeState

/**
 * The tests' rig: a [SelfUpdater] on a single-threaded "main" dispatcher, real HTTP on loopback, and fakes of every phone
 * interface. Each test class makes one per test and calls [close] at its end.
 */
class SelfUpdateRigTest {
    companion object {
        const val PKG = "com.prudnikweb.hypernova"
        const val BUILD = 100
        const val MAIN_THREAD = "test-main"

        fun apkBytes(size: Int): ByteArray = ByteArray(size) { (it * 31 + 7).toByte() }

        fun bodyOf(bytes: ByteArray): Buffer = Buffer().write(bytes)
    }

    // ---- the "main" thread ----
    private val mainExecutor = Executors.newSingleThreadExecutor { r -> Thread(r, MAIN_THREAD).apply { isDaemon = true } }
    val main = mainExecutor.asCoroutineDispatcher()
    val scope = CoroutineScope(SupervisorJob() + main)

    // ---- files ----
    val cache: File = Files.createTempDirectory("selfupdate").toFile()
    val updateDir get() = File(cache, "update")
    val apk get() = File(updateDir, "Hypernova.apk")
    fun filesInUpdateDir(): List<String> = updateDir.list()?.toList().orEmpty().sorted()

    // ---- servers ----
    private val started = mutableListOf<MockWebServer>()
    fun server(): MockWebServer = MockWebServer().also { it.start(InetAddress.getByName("127.0.0.1"), 0); started += it }

    /** Calls made by any client the rig built, in order. */
    val calls: MutableList<Call> = Collections.synchronizedList(mutableListOf())

    /** Base URLs routes were asked for, in order. */
    val routesAsked: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** The client a route to [baseUrl] uses: by default one that stamps `X-Route-Client: <baseUrl>` on every request. */
    var clientFor: (String) -> OkHttpClient = { base -> routeClient(base) }

    fun routeClient(base: String, builder: OkHttpClient.Builder = OkHttpClient.Builder()): OkHttpClient =
        builder
            .addInterceptor { chain -> chain.proceed(chain.request().newBuilder().header("X-Route-Client", base).build()) }
            .eventListenerFactory { call -> calls += call; EventListener.NONE }
            .build()

    /** The route base for a pairing's base URL: by default the same URL. */
    var routeBaseFor: (String) -> String = { it }

    var servers: List<Server> = emptyList()
    var onScreenOverride: Enrolment? = null
    var useFirstAsOnScreen = true

    fun pair(id: String, server: MockWebServer, token: String = "secret-token-$id"): Server =
        Server(id, Enrolment(address = server.url("/").toString(), secret = token, computerName = "Mac $id", computerId = null, phoneId = null))

    val paired = object : PairedServers {
        override fun servers(): List<Server> = servers
        override fun onScreen(): Enrolment? = onScreenOverride ?: if (useFirstAsOnScreen) servers.firstOrNull()?.pairing else null
        override fun route(baseUrl: String): HttpLane {
            routesAsked += baseUrl
            return HttpLane(routeBaseFor(baseUrl), LaneKind.Near, clientFor(baseUrl))
        }
    }

    // ---- the phone ----
    @Volatile var canInstall = true
    @Volatile var visible = true
    @Volatile var installed: Long? = BUILD.toLong()
    @Volatile var archive: ArchiveFacts? = ArchiveFacts(PKG, 101)
    @Volatile var archiveThrows: Exception? = null
    /** Run while the archive is read (for holding the update in Verifying). */
    @Volatile var whileReading: () -> Unit = {}
    val archivesRead: MutableList<ByteArray> = Collections.synchronizedList(mutableListOf())

    /** Everything the installer and the mark saw, in order. */
    val log: MutableList<String> = Collections.synchronizedList(mutableListOf())

    inner class FakeInstaller : InstallerSessions {
        val open: MutableSet<Int> = Collections.synchronizedSet(LinkedHashSet())
        val specs: MutableList<SessionSpec> = Collections.synchronizedList(mutableListOf())
        val written: MutableMap<Int, ByteArray> = Collections.synchronizedMap(mutableMapOf())
        @Volatile var nextId = 1
        @Volatile var mineDelayMs = 0L
        @Volatile var createThrows: Exception? = null
        @Volatile var writeThrows: Exception? = null
        @Volatile var commitThrows: Exception? = null

        override fun mine(): List<Int> {
            if (mineDelayMs > 0) Thread.sleep(mineDelayMs)
            return open.toList()
        }

        override fun abandon(id: Int) {
            log += "abandon $id"
            open -= id
        }

        override fun create(spec: SessionSpec): Int {
            createThrows?.let { throw it }
            val id = nextId++
            log += "create $id"
            specs += spec
            open += id
            return id
        }

        override fun write(id: Int, name: String, size: Long, body: (OutputStream) -> Unit) {
            log += "write $id $name $size"
            val out = java.io.ByteArrayOutputStream()
            body(out)
            writeThrows?.let { throw it }
            written[id] = out.toByteArray()
            log += "sync $id"
        }

        override fun commit(id: Int) {
            commitThrows?.let { throw it }
            log += "commit $id"
        }
    }

    val installer = FakeInstaller()

    var stored: Int? = null
    val mark = object : HandOverMark {
        override fun store(versionCode: Int) {
            log += "store $versionCode"
            stored = versionCode
        }

        override fun take(): Int? = stored.also { stored = null }
    }

    inner class FakeConfirmation(@Volatile var throws: Boolean = false) : Confirmation {
        @Volatile var starts = 0
        override fun start() {
            if (throws) throw IllegalStateException("background start blocked")
            starts++
        }
    }

    // ---- what the updater did ----
    val events: MutableList<UpgradeSteps.Signal> = Collections.synchronizedList(mutableListOf())
    val eventThreads: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val logLines: MutableList<String> = Collections.synchronizedList(mutableListOf())

    val updater = SelfUpdater(
        scope = scope,
        io = Dispatchers.IO,
        cacheDir = { cache },
        servers = paired,
        permission = { canInstall },
        app = object : ThisApp {
            override val packageName = PKG
            override fun installedVersion(): Long? = installed
        },
        archives = { file ->
            archivesRead += file.readBytes()
            whileReading()
            archiveThrows?.let { throw it }
            archive
        },
        installer = installer,
        screen = { visible },
        mark = mark,
        buildVersion = BUILD,
        log = { logLines += it },
        onEvent = { e, _ ->
            events += e
            eventThreads += Thread.currentThread().name
        },
    )

    // ---- driving it ----
    fun <T> onMain(block: SelfUpdater.() -> T): T = runBlocking(main) { updater.block() }

    val state: UpgradeState get() = onMain { state }
    val target: AppOffer? get() = onMain { target }

    /** Waits until all the updater's work and chores are done. */
    fun settle() = runBlocking { withTimeout(20_000) { updater.settle() } }

    /** Waits until [pred] holds of the state (checked on main), failing after a while. */
    fun awaitState(what: String = "state", pred: (UpgradeState) -> Boolean): UpgradeState {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (System.nanoTime() < deadline) {
            val s = state
            if (pred(s)) return s
            Thread.sleep(5)
        }
        throw AssertionError("timed out waiting for $what; state is $state")
    }

    fun offer(versionCode: Int = 101, server: String? = null, url: String = "https://example.invalid/Hypernova.apk") =
        AppOffer("1.0.$versionCode", versionCode, url, server)

    /** Serves [bytes] once from [server], with its size said. */
    fun serve(server: MockWebServer, bytes: ByteArray = apkBytes(4096)) {
        server.enqueue(MockResponse().setBody(bodyOf(bytes)))
    }

    /** Pairs one server serving [bytes], starts [u] and waits until it is AskingOwner or Broke. */
    fun downloadToConfirming(u: AppOffer = offer(), bytes: ByteArray = apkBytes(4096)): MockWebServer {
        val s = server()
        serve(s, bytes)
        servers = listOf(pair("a", s))
        onMain { start(u) }
        settle()
        return s
    }

    fun ioError(message: String) = IOException(message)

    fun close() {
        runCatching { onMain { cleanUp() } }
        runCatching { settle() }
        scope.cancel()
        started.forEach { runCatching { it.shutdown() } }
        mainExecutor.shutdownNow()
        cache.deleteRecursively()
    }

    @Test
    fun theRigsApkIsInTheCachesUpdateFolder() {
        try {
            assertEquals(File(File(cache, "update"), "Hypernova.apk"), apk)
            assertEquals(UpgradeState.Quiet, state)
        } finally {
            close()
        }
    }
}
