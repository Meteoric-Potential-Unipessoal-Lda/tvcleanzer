package com.tvcleanzer.tvcleanzer

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

import java.security.Principal
import java.security.PrivateKey
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager

/**
 * "tvcleanzer/tls": a TLS 1.3 byte stream with our client certificate and
 * the TLS exporter (EKM) that adb pairing needs (dart:io has no exporter).
 * The pairing protocol itself is in Dart (lib/services/pairing/).
 */
class MainActivity : FlutterActivity() {
    companion object {
        private const val REQ_PERMS = 7301
        private const val REQ_CAPTURE = 7302
        private const val REQ_PICK = 7303
    }

    // 1.3.325: our own file pick for «Установить из файла» / «Отправить файл на ТВ». The picker
    // plugin could not read a file chosen in «Загрузки» of the system Files app (Philips TA1
    // owner, a Xiaomi M2101K6G: «по умолчанию открыта папка Загрузки — не отправляется, зашёл
    // вручную в Телефон/Download — работает»; the plugin said only «unknown_path»). Here the
    // document is opened as a stream (OPENABLE: no virtual files) and copied into the cache.
    private var pickResult: MethodChannel.Result? = null

    private class Unsupported(msg: String) : Exception(msg)

    private val io = Executors.newCachedThreadPool()
    private val main = Handler(Looper.getMainLooper())
    private val sockets = ConcurrentHashMap<Int, SSLSocket>()
    private val nextId = AtomicInteger(1)

    // «Повтор экрана»: the start request waits for the permission prompts and the system's
    // «start recording?» dialog.
    private var mirrorChannel: MethodChannel? = null
    private var mirrorArgs: Map<String, Any?>? = null
    private var mirrorResult: MethodChannel.Result? = null

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        val mc = MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "tvcleanzer/mirror")
        mirrorChannel = mc
        MirrorService.onStopped = { reason -> mirrorChannel?.invokeMethod("stopped", reason) }
        mc.setMethodCallHandler { call, result ->
            when (call.method) {
                "start" -> {
                    if (mirrorResult != null || MirrorService.running) {
                        result.success(MirrorService.running)
                        return@setMethodCallHandler
                    }
                    @Suppress("UNCHECKED_CAST")
                    mirrorArgs = call.arguments as Map<String, Any?>
                    mirrorResult = result
                    askMirrorPermissions()
                }
                "stop" -> {
                    MirrorService.stopNow()
                    result.success(null)
                }
                "running" -> result.success(MirrorService.running)
                else -> result.notImplemented()
            }
        }
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "tvcleanzer/files")
            .setMethodCallHandler { call, result ->
                if (call.method == "installApk") return@setMethodCallHandler installApk(call.argument<String>("path"), result)
                if (call.method != "pick") return@setMethodCallHandler result.notImplemented()
                pickResult?.error("replaced", "a new pick started", null)
                pickResult = result
                try {
                    startActivityForResult(
                        Intent(Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("*/*"),
                        REQ_PICK
                    )
                } catch (e: Exception) {
                    pickResult = null
                    result.error("no_picker", e.toString(), null)
                }
            }
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, "tvcleanzer/tls")
            .setMethodCallHandler { call, result ->
                io.execute {
                    try {
                        val r: Any? = when (call.method) {
                            "open" -> open(
                                call.argument<String>("host")!!,
                                call.argument<Int>("port")!!,
                                call.argument<ByteArray>("cert")!!,
                                call.argument<ByteArray>("pkcs8")!!,
                            )
                            "ekm" -> ekm(sock(call), call.argument<ByteArray>("label")!!, call.argument<Int>("length")!!)
                            "write" -> {
                                val out = sock(call).outputStream
                                out.write(call.argument<ByteArray>("data")!!)
                                out.flush()
                                null
                            }
                            "read" -> {
                                val b = ByteArray(call.argument<Int>("length")!!)
                                DataInputStream(sock(call).inputStream).readFully(b)
                                b
                            }
                            "close" -> {
                                sockets.remove(call.argument<Int>("id")!!)?.close()
                                null
                            }
                            else -> throw UnsupportedOperationException(call.method)
                        }
                        main.post { result.success(r) }
                    } catch (e: Unsupported) {
                        main.post { result.error("unsupported", e.message, null) }
                    } catch (e: Exception) {
                        main.post { result.error("io", e.toString(), null) }
                    }
                }
            }
    }

    private fun picked(resultCode: Int, data: Intent?) {
        val r = pickResult ?: return
        pickResult = null
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null) return r.success(null)
        io.execute {
            try {
                var name: String? = null
                var size = -1L
                contentResolver.query(uri, null, null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val n = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                        val s = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                        if (n >= 0 && !c.isNull(n)) name = c.getString(n)
                        if (s >= 0 && !c.isNull(s)) size = c.getLong(s)
                    }
                }
                val safe = (name ?: uri.lastPathSegment ?: "file").substringAfterLast('/')
                    .replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "file" }
                val dir = java.io.File(cacheDir, "picked").apply { deleteRecursively(); mkdirs() }
                val out = java.io.File(dir, safe)
                val input = contentResolver.openInputStream(uri)
                    ?: throw java.io.IOException("the document cannot be opened: $uri")
                input.use { src -> java.io.FileOutputStream(out).use { dst -> src.copyTo(dst, 256 * 1024) } }
                val res = mapOf("path" to out.path, "name" to safe, "size" to out.length(), "declared" to size)
                main.post { r.success(res) }
            } catch (e: Throwable) {
                main.post { r.error("read", "$e (${uri.authority})", null) }
            }
        }
    }

    private fun askMirrorPermissions() {
        val want = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 29 && mirrorArgs?.get("audio") == true &&
            checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) want += Manifest.permission.RECORD_AUDIO
        // the «stop» notification while another app is on screen
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) want += Manifest.permission.POST_NOTIFICATIONS
        if (want.isEmpty()) askCapture() else requestPermissions(want.toTypedArray(), REQ_PERMS)
    }

    private fun askCapture() {
        val mpm = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        try {
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
        } catch (e: Exception) {
            mirrorDone(false)
        }
    }

    private fun mirrorDone(started: Any) {
        val r = mirrorResult
        mirrorResult = null
        mirrorArgs = null
        r?.success(started)
    }

    /** 1.3.328: the downloaded update put over this one by Android's own installer
     *  (january73: «чтобы программа не только проверяла, но и скачивала новую версию, а не
     *  перекидывала в браузер»). Telegram / GitHub builds only: the store builds do not declare
     *  REQUEST_INSTALL_PACKAGES (android/app/src/side/), and then answer «no_permission» so the
     *  Dart side falls back to the browser. «allow»: the owner was sent to allow installs from
     *  this app, and the call is repeated when they come back. */
    private fun installApk(path: String?, result: MethodChannel.Result) {
        val f = java.io.File(path ?: "")
        if (!f.isFile) return result.error("no_file", path, null)
        val declared = try {
            packageManager.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
                .requestedPermissions?.contains("android.permission.REQUEST_INSTALL_PACKAGES") == true
        } catch (_: Exception) { false }
        if (!declared) return result.success("no_permission")
        if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
            try {
                startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    android.net.Uri.parse("package:$packageName")))
                return result.success("allow")
            } catch (_: Exception) {
                return result.success("no_permission")
            }
        }
        io.execute {
            try {
                val pi = packageManager.packageInstaller
                val params = android.content.pm.PackageInstaller.SessionParams(
                    android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(packageName)
                val id = pi.createSession(params)
                pi.openSession(id).use { session ->
                    session.openWrite("update.apk", 0, f.length()).use { out ->
                        f.inputStream().use { it.copyTo(out, 1 shl 16) }
                        session.fsync(out)
                    }
                    val action = "$packageName.UPDATE_STATUS"
                    registerUpdateReceiver(action)
                    val flags = if (Build.VERSION.SDK_INT >= 31)
                        android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE
                    else android.app.PendingIntent.FLAG_UPDATE_CURRENT
                    val sender = android.app.PendingIntent.getBroadcast(this, id,
                        Intent(action).setPackage(packageName), flags)
                    session.commit(sender.intentSender)
                }
                main.post { result.success("started") }
            } catch (e: Exception) {
                main.post { result.error("install", e.toString(), null) }
            }
        }
    }

    private var updateReceiver: android.content.BroadcastReceiver? = null

    /** The installer asks the owner to confirm: its screen is opened from here. */
    private fun registerUpdateReceiver(action: String) {
        if (updateReceiver != null) return
        val r = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: Intent) {
                val st = i.getIntExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, -999)
                if (st == android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    @Suppress("DEPRECATION")
                    val confirm = if (Build.VERSION.SDK_INT >= 33)
                        i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                    else i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    if (confirm != null) {
                        confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        runCatching { startActivity(confirm) }
                    }
                }
            }
        }
        val filter = android.content.IntentFilter(action)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(r, filter, android.content.Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(r, filter)
        updateReceiver = r
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMS && mirrorResult != null) askCapture() // without sound if refused
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK) return picked(resultCode, data)
        if (requestCode != REQ_CAPTURE) return
        val a = mirrorArgs
        if (resultCode != Activity.RESULT_OK || data == null || a == null) return mirrorDone(false)
        val i = Intent(this, MirrorService::class.java)
            .putExtra("code", resultCode)
            .putExtra("data", data)
            .putExtra("host", a["host"] as String)
            .putExtra("port", (a["port"] as Number).toInt())
            .putExtra("token", a["token"] as String)
            .putExtra("maxSize", (a["maxSize"] as Number).toInt())
            .putExtra("bitrate", (a["bitrate"] as Number).toInt())
            .putExtra("audio", a["audio"] == true)
            .putExtra("relayPort", (a["relayPort"] as? Number)?.toInt() ?: 0)
            .putExtra("title", a["title"] as String?)
            .putExtra("stop", a["stopLabel"] as String?)
        // our own port for the TV to dial, and our address as the TV sees it
        var phoneIp: String? = null
        var phonePort = 0
        try {
            val srv = java.net.ServerSocket()
            srv.reuseAddress = true
            try {
                srv.bind(java.net.InetSocketAddress(7301))
            } catch (_: Exception) {
                srv.bind(java.net.InetSocketAddress(0))
            }
            phonePort = srv.localPort
            MirrorService.phoneServer = srv
            java.net.DatagramSocket().use { d ->
                d.connect(java.net.InetAddress.getByName(a["host"] as String), 9) // no packet is sent
                phoneIp = d.localAddress?.hostAddress
            }
        } catch (_: Exception) {
        }
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            mirrorDone(mapOf("ok" to true, "phone" to phoneIp, "phonePort" to phonePort))
        } catch (e: Exception) {
            runCatching { MirrorService.phoneServer?.close() }
            MirrorService.phoneServer = null
            mirrorDone(false)
        }
    }

    override fun onDestroy() {
        updateReceiver?.let { runCatching { unregisterReceiver(it) } }
        updateReceiver = null
        if (MirrorService.onStopped != null) MirrorService.onStopped = null
        sockets.values.forEach { runCatching { it.close() } }
        sockets.clear()
        super.onDestroy()
    }

    private fun sock(call: MethodCall): SSLSocket =
        sockets[call.argument<Int>("id")!!] ?: throw IllegalStateException("connection closed")

    private fun open(host: String, port: Int, certDer: ByteArray, pkcs8: ByteArray): Int {
        if (Build.VERSION.SDK_INT < 29) {
            throw Unsupported("Подключение по коду работает на телефонах с Android 10 и новее.")
        }
        val key = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkcs8))
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
        // Always present our certificate: adbd may advertise a CA list our
        // self-signed cert does not match, and the default manager would skip it.
        val km = object : X509ExtendedKeyManager() {
            override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = "adb"
            override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = "adb"
            override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
            override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf("adb")
            override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
            override fun getCertificateChain(alias: String?) = arrayOf(cert)
            override fun getPrivateKey(alias: String?): PrivateKey = key
        }
        // The TV's certificate is self-signed; trust comes from the pairing code.
        val trustAll = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
        }
        val ctx = SSLContext.getInstance("TLSv1.3").apply { init(arrayOf(km), arrayOf(trustAll), SecureRandom()) }
        val plain = Socket().apply { connect(InetSocketAddress(host, port), 10_000) }
        val ssl = ctx.socketFactory.createSocket(plain, host, port, true) as SSLSocket
        ssl.enabledProtocols = arrayOf("TLSv1.3")
        ssl.useClientMode = true
        ssl.soTimeout = 30_000
        ssl.startHandshake()
        val id = nextId.getAndIncrement()
        sockets[id] = ssl
        return id
    }

    /** RFC 8446 exporter: public API on Android 12+, Conscrypt before that. */
    private fun ekm(s: SSLSocket, labelBytes: ByteArray, length: Int): ByteArray {
        val label = String(labelBytes, Charsets.ISO_8859_1) // keeps the trailing NUL
        if (Build.VERSION.SDK_INT >= 31) {
            return android.net.ssl.SSLSockets.exportKeyingMaterial(s, label, null, length)
                ?: throw IllegalStateException("no keying material")
        }
        try {
            val c = Class.forName("com.android.org.conscrypt.Conscrypt")
            val m = c.getMethod(
                "exportKeyingMaterial", SSLSocket::class.java, String::class.java,
                ByteArray::class.java, Int::class.javaPrimitiveType,
            )
            return m.invoke(null, s, label, null, length) as ByteArray
        } catch (e: Exception) {
            throw Unsupported("Подключение по коду на этом телефоне работает с Android 12. Обновите телефон или используйте ТВ с «Отладкой по сети».")
        }
    }
}
