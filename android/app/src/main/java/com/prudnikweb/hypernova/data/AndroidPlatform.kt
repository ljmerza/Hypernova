package com.prudnikweb.hypernova.data

import android.app.AlarmManager
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Resources
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.text.format.DateFormat
import androidx.core.content.ContextCompat
import com.prudnikweb.hypernova.BuildConfig
import com.prudnikweb.hypernova.ConnectionService
import com.prudnikweb.hypernova.widget.WidgetSync
import com.prudnikweb.hypernova.data.phone.AlarmRules
import com.prudnikweb.hypernova.data.phone.DeviceKeyLookup
import com.prudnikweb.hypernova.data.phone.DeviceKeyRules
import com.prudnikweb.hypernova.data.phone.KeyShelf
import com.prudnikweb.hypernova.data.phone.DeviceWords
import com.prudnikweb.hypernova.data.phone.LatestFire
import com.prudnikweb.hypernova.data.phone.LinkNews
import com.prudnikweb.hypernova.data.phone.LogLevel
import com.prudnikweb.hypernova.data.phone.LogOutlet
import com.prudnikweb.hypernova.data.phone.LogRouting
import com.prudnikweb.hypernova.data.phone.NetFacts
import com.prudnikweb.hypernova.data.phone.NetRules
import com.prudnikweb.hypernova.data.phone.RouteNews
import com.prudnikweb.hypernova.data.phone.TimeSkeleton
import java.io.File
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.ECGenParameterSpec
import java.util.Locale
import android.util.Log as SystemLog

// ---- Strings ----

class AndroidStrings(private val context: Context?, private val res: Resources) : Strings {
    override fun text(key: Str): String = res.getString(key.id)

    override fun quantityText(key: Plural, quantity: Int): String = res.getQuantityString(key.id, quantity)

    override val locale: Locale get() = res.configuration.locales[0]

    override val plain: Strings by lazy {
        val plainRes = ComputerResources.plain(res)
        if (plainRes === res) this else AndroidStrings(context, plainRes)
    }

    override fun timePattern(withDay: Boolean): String {
        val skeleton = TimeSkeleton.of(context?.let { DateFormat.is24HourFormat(it) }, withDay)
        return DateFormat.getBestDateTimePattern(Locale.getDefault(), skeleton)
    }
}

val Context.strings: Strings get() = AndroidStrings(this, resources)

val Resources.strings: Strings get() = AndroidStrings(null, this)

// ---- Small settings and storage ----

class AndroidPrefs(private val prefs: SharedPreferences) : Prefs {
    override fun getString(key: String, default: String?): String? = prefs.getString(key, default)
    override fun getInt(key: String, default: Int): Int = prefs.getInt(key, default)
    override fun getLong(key: String, default: Long): Long = prefs.getLong(key, default)
    override fun getBoolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)
    override fun contains(key: String): Boolean = prefs.contains(key)
    override val all: Map<String, *> get() = prefs.all
    override fun edit(): PrefsEditor = PrefsEditing(prefs.edit())
}

private class PrefsEditing(private val editor: SharedPreferences.Editor) : PrefsEditor {
    override fun putString(key: String, value: String?): PrefsEditor = apply { editor.putString(key, value) }
    override fun putInt(key: String, value: Int): PrefsEditor = apply { editor.putInt(key, value) }
    override fun putLong(key: String, value: Long): PrefsEditor = apply { editor.putLong(key, value) }
    override fun putBoolean(key: String, value: Boolean): PrefsEditor = apply { editor.putBoolean(key, value) }
    override fun remove(key: String): PrefsEditor = apply { editor.remove(key) }
    override fun clear(): PrefsEditor = apply { editor.clear() }
    override fun apply() = editor.apply()
}

private fun Context.app(): Context = applicationContext ?: this

class AndroidStorage(context: Context) : Storage {
    private val app = context.app()

    override fun prefs(name: String): Prefs = AndroidPrefs(app.getSharedPreferences(name, Context.MODE_PRIVATE))

    override val filesDir: File get() = app.filesDir
}

val Context.storage: Storage get() = AndroidStorage(this)

// ---- Main thread, log, build, device ----

object AndroidMainThread : MainThread {
    private val handler by lazy { Handler(Looper.getMainLooper()) }

    override fun post(block: () -> Unit) {
        handler.post { block() }
    }
}

object AndroidLog : Log {
    private val routing = LogRouting(BuildConfig.DEBUG, LogOutlet { level, tag, message, t ->
        when (level) {
            LogLevel.D -> SystemLog.d(tag, message)
            LogLevel.I -> SystemLog.i(tag, message)
            LogLevel.W -> SystemLog.w(tag, message)
            LogLevel.E -> SystemLog.e(tag, message, t)
        }
    })

    override fun d(tag: String, message: String) = routing.route(LogLevel.D, tag, message)
    override fun i(tag: String, message: String) = routing.route(LogLevel.I, tag, message)
    override fun w(tag: String, message: String) = routing.route(LogLevel.W, tag, message)
    override fun e(tag: String, message: String, t: Throwable?) = routing.route(LogLevel.E, tag, message, t)
}

object AndroidAppInfo : AppInfo {
    override val versionCode: Int get() = BuildConfig.VERSION_CODE
    override val versionName: String get() = BuildConfig.VERSION_NAME
    override val build: String get() = DeviceWords.build(BuildConfig.BUILD_TYPE)
}

class AndroidDevice(context: Context) : DeviceInfo {
    private val resolver = context.app().contentResolver

    override val name: String
        get() {
            val set = try {
                Settings.Global.getString(resolver, Settings.Global.DEVICE_NAME)
            } catch (e: Exception) {
                null
            }
            return DeviceWords.name(set, Build.MANUFACTURER, Build.MODEL)
        }

    override val model: String get() = DeviceWords.model(Build.MANUFACTURER, Build.MODEL)

    override val os: String get() = DeviceWords.os(Build.VERSION.RELEASE, Build.VERSION.SDK_INT)
}

// ---- The network ----

private fun NetworkCapabilities.facts() = NetFacts(
    wifi = hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
    ethernet = hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
    mobile = hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
    vpn = hasTransport(NetworkCapabilities.TRANSPORT_VPN),
    internet = hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
    validated = hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
)

private fun ConnectivityManager.quietlyUnregister(callback: ConnectivityManager.NetworkCallback) {
    try {
        unregisterNetworkCallback(callback)
    } catch (e: Exception) {
    }
}

class AndroidNetwork(context: Context) : NetworkWatcher {
    private val cm: ConnectivityManager? = context.app().getSystemService(ConnectivityManager::class.java)

    private fun facts(): NetFacts? {
        val cm = cm ?: return null
        return try {
            cm.getNetworkCapabilities(cm.activeNetwork)?.facts()
        } catch (e: Exception) {
            null
        }
    }

    override fun hasNetwork(): Boolean = NetRules.hasNetwork(facts(), managed = cm != null)

    override fun kind(): NetKind = NetRules.kind(facts())

    override fun words(): String = NetRules.words(facts())

    override fun active(): Any? = try {
        cm?.activeNetwork
    } catch (e: Exception) {
        null
    }

    override fun watchLink(onChange: () -> Unit): Watch {
        val cm = cm ?: return Watch {}
        val registered = ArrayList<ConnectivityManager.NetworkCallback>(2)
        val default = linkCallback(onChange)
        try {
            cm.registerDefaultNetworkCallback(default)
            registered += default
        } catch (e: Exception) {
        }
        val vpn = linkCallback(onChange)
        try {
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            cm.registerNetworkCallback(request, vpn)
            registered += vpn
        } catch (e: Exception) {
        }
        return Watch { registered.forEach { cm.quietlyUnregister(it) } }
    }

    private fun linkCallback(onChange: () -> Unit): ConnectivityManager.NetworkCallback {
        val news = LinkNews()
        return object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                if (news.capabilities(network, caps.facts())) onChange()
            }

            override fun onBlockedStatusChanged(network: Network, blocked: Boolean) {
                if (news.blocked(blocked)) onChange()
            }
        }
    }

    override fun watchRoute(changed: (why: String) -> Unit): Watch? {
        val cm = cm ?: return null
        val news = RouteNews()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                news.lost(network)?.let(changed)
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                news.capabilities(network, caps.facts())?.let(changed)
            }

            override fun onLinkPropertiesChanged(network: Network, link: LinkProperties) {
                news.addresses(network, link.linkAddresses.map { it.toString() })?.let(changed)
            }
        }
        try {
            cm.registerDefaultNetworkCallback(callback)
        } catch (e: Exception) {
            return null
        }
        return Watch { cm.quietlyUnregister(callback) }
    }
}

// ---- Screen, alarm, keys, background ----

class AndroidScreen(context: Context) : ScreenWatcher {
    private val app = context.app()

    override fun watch(onScreenOn: () -> Unit): Watch {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) = onScreenOn()
        }
        try {
            ContextCompat.registerReceiver(app, receiver, IntentFilter(Intent.ACTION_SCREEN_ON), ContextCompat.RECEIVER_NOT_EXPORTED)
        } catch (e: Exception) {
        }
        return Watch {
            try {
                app.unregisterReceiver(receiver)
            } catch (e: Exception) {
            }
        }
    }
}

class AndroidRetryAlarm(context: Context) : RetryAlarm {
    private val alarms: AlarmManager? = context.app().getSystemService(AlarmManager::class.java)
    private val latest = LatestFire()
    private val listener = AlarmManager.OnAlarmListener { latest.fire() }

    override fun set(waitMs: Long, fire: () -> Unit) {
        latest.set(fire)
        try {
            // The same listener again replaces this instance's alarm.
            alarms?.set(AlarmManager.ELAPSED_REALTIME, AlarmRules.at(SystemClock.elapsedRealtime(), waitMs), AlarmRules.TAG, listener, null)
        } catch (e: Exception) {
        }
    }

    override fun cancel() {
        latest.clear()
        try {
            alarms?.cancel(listener)
        } catch (e: Exception) {
        }
    }
}

object AndroidDeviceKeys : DeviceKeys {
    private fun store(): KeyStore = KeyStore.getInstance(DeviceKeyRules.STORE).apply { load(null) }

    private fun entry(): KeyStore.PrivateKeyEntry? = try {
        store().getEntry(DeviceIdentity.ALIAS, null) as? KeyStore.PrivateKeyEntry
    } catch (e: Exception) {
        null
    }

    /** Change 2: a new key only when the keystore clearly holds nothing under the alias; a failed read throws. */
    @Synchronized
    override fun ensure(): Pair<PublicKey, PrivateKey> = DeviceKeyLookup.ensure(
        object : KeyShelf<Pair<PublicKey, PrivateKey>> {
            private var loaded: KeyStore? = null

            override fun holdsAlias(): Boolean {
                val store = store()
                loaded = store
                return store.containsAlias(DeviceIdentity.ALIAS)
            }

            override fun read(): Pair<PublicKey, PrivateKey>? {
                val entry = (loaded ?: store()).getEntry(DeviceIdentity.ALIAS, null) as? KeyStore.PrivateKeyEntry
                    ?: return null
                val publicKey = entry.certificate?.publicKey ?: return null
                return publicKey to entry.privateKey
            }

            override fun make(): Pair<PublicKey, PrivateKey> = generate()
        },
    )

    private fun generate(): Pair<PublicKey, PrivateKey> {
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, DeviceKeyRules.STORE)
        generator.initialize(
            KeyGenParameterSpec.Builder(DeviceIdentity.ALIAS, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec(DeviceKeyRules.CURVE))
                .setDigests(
                    KeyProperties.DIGEST_NONE,
                    KeyProperties.DIGEST_SHA256,
                    KeyProperties.DIGEST_SHA384,
                    KeyProperties.DIGEST_SHA512,
                )
                .build(),
        )
        val pair = generator.generateKeyPair()
        return pair.public to pair.private
    }

    override fun privateKey(): PrivateKey? = entry()?.privateKey

    @Synchronized
    override fun delete() {
        store().deleteEntry(DeviceIdentity.ALIAS)
    }
}

class AndroidBackgroundLink(private val context: Context) : BackgroundLink {
    override val running: Boolean get() = ConnectionService.running
    override fun start() = ConnectionService.start(context)
    override fun stop() = ConnectionService.stop(context)
}

// ---- The platform ----

class AndroidPlatform(context: Context) : Platform {
    private val app: Context = context.app()

    override val strings: Strings get() = app.strings
    override val storage: Storage = AndroidStorage(app)
    override val ticks: Ticks = Ticks { SystemClock.elapsedRealtime() }
    override val main: MainThread = AndroidMainThread
    override val log: Log = AndroidLog
    override val appInfo: AppInfo = AndroidAppInfo
    override val device: DeviceInfo by lazy { AndroidDevice(app) }
    override val network: NetworkWatcher by lazy { AndroidNetwork(app) }
    override val screen: ScreenWatcher by lazy { AndroidScreen(app) }
    override val deviceKeys: DeviceKeys = AndroidDeviceKeys
    override val background: BackgroundLink by lazy { AndroidBackgroundLink(app) }

    override fun retryAlarm(): RetryAlarm = AndroidRetryAlarm(app)
    override fun notes(server: String?): NoteNotifier = NoteNotifications(app, server)
    override fun notifier(): Notifier = AndroidNotifier(app)
    override fun thumbOf(path: String): Any? = Thumbs.get(path)
    override fun started() = WidgetSync.start(app as Application)
}

fun openLink(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: Exception) {
        // Nothing can open it (ActivityNotFoundException) or the system refused: nothing happens.
    }
}
