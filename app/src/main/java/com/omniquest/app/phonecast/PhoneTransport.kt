package com.omniquest.app.phonecast

import android.content.Context
import android.net.Uri
import com.omniquest.core.adb.RemoteAdbClient
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import java.io.*
import java.net.*
import java.security.SecureRandom

internal fun token256() = ByteArray(32).apply { SecureRandom().nextBytes(this) }
    .joinToString("") { "%02x".format(it) }

internal fun validPeer(ip: String?, token: String) =
    ip != null && ip.split('.').let { parts -> parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 && it.all(Char::isDigit) } } &&
        InetAddress.getByName(ip).isSiteLocalAddress &&
        token.matches(Regex("[a-f0-9]{64}"))

internal fun chooseDirect(local: String?, peer: String?, token: String, health: Int): Boolean =
    health == 200 && validPeer(local,token) && validPeer(peer,token)

internal fun Throwable.isNoSpace(): Boolean =
    message?.let { it.contains("ENOSPC", ignoreCase = true) || it.contains("No space", ignoreCase = true) } == true

internal fun quote(value: String) = "'" + value.replace("'", "'\\''") + "'"
internal fun safeRelative(name: String) = name.split('/').all {
    it.isNotEmpty() && it != "." && it != ".." && it.none { c -> c.code < 32 }
}
internal fun storagePath(path: String): String {
    require(path.startsWith("/sdcard/") && safeRelative(path.substring(8)))
    return path
}

internal class PhoneTransport(private val context: Context, private val phone: PhoneCastController) {
    private val adb get() = phone.adbClient
    private val mutex = Mutex()
    private var transport: Any? = null
    private var endpoint: Endpoint? = null
    private var retryAt = 0L
    private var daemon: RemoteAdbClient.AdbStream? = null

    private class Endpoint(val url: String, val token: String) {
        fun request(route: String, method: String = "GET"): HttpURLConnection =
            (URL(url + route).openConnection(Proxy.NO_PROXY) as HttpURLConnection).apply {
                connectTimeout = 1500
                readTimeout = if (route == "health") 2000 else 30000
                instanceFollowRedirects = false
                useCaches = false
                requestMethod = method
                setRequestProperty("Authorization", "Bearer $token")
                setRequestProperty("Accept-Encoding", "identity")
            }
    }

    // Close blocking socket operations on cancellation, including a stalled PUT.
    private suspend fun <T> HttpURLConnection.cancellable(block: suspend () -> T): T = coroutineScope {
        val watcher = launch(Dispatchers.IO, start=CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { disconnect() }
        }
        try { block() } finally { watcher.cancel() }
    }

    private suspend fun direct(): Endpoint? = mutex.withLock {
        val identity = adb.transportIdentity ?: error("手机未连接")
        val now = android.os.SystemClock.elapsedRealtime()
        if (identity === transport && now < retryAt) return endpoint
        if (identity !== transport) endpoint = null
        transport = identity
        retryAt = now + 60000
        try {
            endpoint?.let {
                val health = it.request("health")
                try { if (health.responseCode == 200) return it } catch (_: IOException) {}
                finally { health.disconnect() }
            }
            endpoint = null
            daemon?.close()
            val token = token256()
            val ip = adb.localAddress
            val peer = adb.peerAddress
            if (!validPeer(ip,token) || !validPeer(peer,token)) return null
            val dex = "/data/local/tmp/phone-file-daemon.dex"
            adb.execShell("rm -f $dex").getOrThrow()
            context.assets.open("phone-file-daemon.dex").use { adb.pushFileFromStream(it,dex,292).getOrThrow() }
            val stream = adb.openStream("exec:CLASSPATH=$dex app_process / PhoneFiles $ip")
            daemon = stream
            stream.outputStream.write("$token\n".toByteArray())
            val port = withTimeoutOrNull(6000) {
                runInterruptible {
                    stream.inputStream.bufferedReader().lineSequence().take(32)
                        .firstOrNull { it.startsWith("PORT=") }?.substringAfter("=")?.toInt()
                }
            } ?: return null
            val candidate = Endpoint("http://$peer:$port/",token)
            val health = candidate.request("health")
            try { if (chooseDirect(ip,peer,token,health.responseCode)) endpoint = candidate }
            finally { health.disconnect() }
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            endpoint = null
        }
        endpoint
    }

    suspend fun json(route: String): String? = withContext(Dispatchers.IO) {
        val c = direct()?.request(route) ?: return@withContext null
        try { c.cancellable { c.inputStream.bufferedReader().use { it.readText() } } }
        catch (_: IOException) { null }
    }

    suspend fun shell(cmd: String): String {
        val raw = adb.execShell("($cmd) && echo __OMNI_OK__",120000).getOrThrow().trimEnd()
        check(raw.endsWith("__OMNI_OK__")) { raw.take(180).ifEmpty { "手机文件操作失败" } }
        return raw.removeSuffix("__OMNI_OK__").trimEnd('\r','\n')
    }

    suspend fun measure(path: String, skipCaches: Boolean): Long? {
        storagePath(path)
        val exclude = if (skipCaches) "&exclude=cache,code_cache" else ""
        val meta = json("measure?path="+Uri.encode(path)+exclude)?.let { org.json.JSONObject(it) }
        // The phone daemon can report zero for unreadable directories. Check via ADB
        // before treating those directories as empty or absent.
        if (meta != null && meta.getBoolean("exists") && meta.getLong("size") > 0) return meta.getLong("size")
        val q = quote(path)
        if (shell("if [ -d $q ]; then echo yes; fi").trim()!="yes") return null
        suspend fun sum(dir: String): Long = list(dir).sumOf { entry ->
            when {
                skipCaches && entry.name in setOf("cache","code_cache") -> 0L
                entry.isDirectory -> sum(entry.path)
                else -> entry.sizeBytes
            }
        }
        return sum(path)
    }

    suspend fun list(path: String): List<PhoneCastController.RemoteFileEntry> {
        if (path != "/sdcard") storagePath(path)
        val raw = json("list?path="+Uri.encode(path))
        if (raw != null) {
            val arr = JSONArray(raw)
            return List(arr.length()) {
                val obj = arr.getJSONObject(it)
                val name = obj.getString("name")
                require('/' !in name && safeRelative(name))
                PhoneCastController.RemoteFileEntry(name,"$path/$name",obj.getBoolean("dir"),
                    obj.getLong("size"),obj.getLong("mtime").toString(),obj.getInt("count"))
            }
        }
        val q = quote(path)
        return shell("test -d $q && find $q/ -mindepth 1 -maxdepth 1 ! -type l -exec stat -c '%f|%s|%Y|%n' {} +")
            .lineSequence().filter { it.isNotEmpty() }.map {
                val parts = it.split('|',limit=4)
                val name = File(parts[3]).name
                require(safeRelative(name))
                PhoneCastController.RemoteFileEntry(name,"$path/$name",parts[0].toInt(16) and 61440 == 16384,
                    parts[1].toLong(),(parts[2].toLong()*1000).toString())
            }.toList()
    }

    suspend fun mutate(op: String, path: String, to: String? = null) = withContext(Dispatchers.IO) {
        val src = quote(storagePath(path))
        val dst = to?.let { quote(storagePath(it)) }
        val cmd = when(op) {
            "mkdir" -> "mkdir -p $src"
            "delete" -> "rm -rf $src"
            "rename","move","copy" -> {
                require(dst != null && !to.startsWith("$path/"))
                "test ! -e $dst && " + (if(op=="copy") "cp -R" else "mv") + " $src $dst"
            }
            else -> error("未知操作")
        }
        val c = direct()?.request("$op?path="+Uri.encode(path)+"&to="+Uri.encode(to.orEmpty()),"POST")
        if (c == null) shell(cmd)
        else c.cancellable { check(c.responseCode==200) { "手机文件操作失败，请检查权限和重名文件" } }
        Unit
    }

    suspend fun pull(path: String, file: File, size: Long, progress: (Long)->Unit) = withContext(Dispatchers.IO) {
        require(size >= 0)
        val server = direct()
        val tmp = File.createTempFile(".omni", ".part", file.parentFile)
        try {
            var reported = 0L
            suspend fun sync() {
                var written = 0L
                tmp.outputStream().use { out ->
                    adb.pullFileToStream(path,out) { n ->
                        written += n
                        if (written > reported) {
                            progress(written - reported)
                            reported = written
                        }
                    }.getOrThrow()
                }
            }
            if (server == null || size == 0L) sync()
            else try { coroutineScope {
                val count = if (size > 32L*1024*1024 && phone.runtime.value.activeSessions.isEmpty()) 3 else 1
                val sync = Any()
                repeat(count) { part ->
                    launch {
                        var offset = size*part/count
                        val end = size*(part+1)/count
                        RandomAccessFile(tmp,"rw").use { dest ->
                            dest.seek(offset)
                            val buf = ByteArray(262144)
                            var failures = 0
                            while (offset < end) {
                                ensureActive()
                                val c = server.request("download?path="+Uri.encode(path))
                                c.setRequestProperty("Range","bytes=$offset-${end-1}")
                                try { c.cancellable {
                                    if (c.responseCode != 206) throw IOException("手机拒绝分段下载")
                                    check(c.responseCode==206 && c.getHeaderField("Content-Range")=="bytes $offset-${end-1}/$size")
                                    c.inputStream.use { input ->
                                        while (offset < end) {
                                            ensureActive()
                                            val n = input.read(buf,0,minOf(buf.size.toLong(),end-offset).toInt())
                                            if (n<0) throw EOFException()
                                            dest.write(buf,0,n)
                                            offset += n
                                            synchronized(sync) { reported += n; progress(n.toLong()) }
                                        }
                                    }
                                } } catch (e: IOException) {
                                    if (++failures>2 || e.isNoSpace()) throw e
                                    delay(300L*failures)
                                }
                            }
                        }
                    }
                }
            } } catch (e: IOException) {
                ensureActive()
                if (e.isNoSpace()) throw e
                sync()
            }
            ensureActive()
            check(tmp.length()==size && tmp.renameTo(file)) { "文件大小变化或无法写入目标" }
        } finally { tmp.delete() }
    }

    suspend fun receive(path: String, out: OutputStream, size: Long, progress: (Long)->Unit) {
        val c = direct()?.request("download?path="+Uri.encode(storagePath(path)))
        var bytes=0L
        if (c==null) adb.pullFileToStream(path,out) { bytes+=it; progress(it) }.getOrThrow()
        else c.cancellable {
            c.inputStream.use { input ->
                val buf=ByteArray(262144)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n=input.read(buf)
                    if(n<0) break
                    out.write(buf,0,n)
                    bytes+=n
                    progress(n.toLong())
                }
            }
        }
        check(bytes==size)
    }

    suspend fun push(file: File, path: String, progress: (Long)->Unit) = withContext(Dispatchers.IO) {
        file.inputStream().use { send(it,file.length(),path,progress) }
    }

    suspend fun send(input: InputStream, size: Long, path: String, progress: (Long)->Unit) = withContext(Dispatchers.IO) {
        storagePath(path)
        val c = direct()?.request("upload?path="+Uri.encode(path),"PUT")
        if (c==null) {
            val tmp = "$path.${java.util.UUID.randomUUID()}.part"
            try {
                var sent=0L
                adb.pushFileFromStream(input,tmp,420) { sent+=it; progress(it) }.getOrThrow()
                check(sent==size)
                ensureActive()
                shell("mv ${quote(tmp)} ${quote(path)}")
                adb.execShell("am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d ${quote(Uri.fromFile(File(path)).toString())}")
            } finally { withContext(NonCancellable) { adb.execShell("rm -f ${quote(tmp)}") } }
        } else c.cancellable {
            c.doOutput = true
            c.setFixedLengthStreamingMode(size)
            c.outputStream.use { out ->
                val buf = ByteArray(262144)
                while (true) {
                    ensureActive()
                    val n = input.read(buf)
                    if (n<0) break
                    out.write(buf,0,n)
                    progress(n.toLong())
                }
            }
            check(c.responseCode==200) { "手机写入失败" }
        }
        Unit
    }

    suspend fun tar(path: String, receive: suspend (InputStream)->Unit): Boolean {
        val c = direct()?.request("tar-stream?exclude=cache,code_cache&path="+Uri.encode(storagePath(path))) ?: return false
        c.cancellable { c.inputStream.buffered(262144).use { receive(it) } }
        return true
    }
}
