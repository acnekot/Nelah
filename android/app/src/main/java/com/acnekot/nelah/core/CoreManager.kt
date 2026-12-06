package com.acnekot.nelah.core

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.ServerSocket
import java.security.SecureRandom

enum class Phase { Off, Starting, Running, Stopping, Error }

data class CoreState(
    val phase: Phase = Phase.Off,
    /** 当前用的方式："vpn" / "root" */
    val route: String = "vpn",
    val message: String? = null,
    val port: Int = 0,
    val secret: String = "",
    val since: Long = 0,
)

/**
 * 管理 mihomo 进程。VPN 模式由 ProxyService 建好 VPN 后把 fd 传进来；
 * Root 模式直接用 su 启动，内核自己建 TUN。
 */
object CoreManager {
    private lateinit var app: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val flow = MutableStateFlow(CoreState())
    val state: StateFlow<CoreState> get() = flow
    private var pid = 0
    private var rootProc: Process? = null
    private var watch: Job? = null
    @Volatile var controller: Controller? = null
        private set

    fun init(ctx: Context) {
        app = ctx.applicationContext
    }

    val exe: String get() = File(app.applicationInfo.nativeLibraryDir, "libmihomo.so").path
    private fun dir(route: String) = File(app.filesDir, if (route == "root") "core-root" else "core").apply { mkdirs() }
    fun logFile(route: String = flow.value.route) = File(dir(route), "core.log")
    private fun pidFile() = File(dir("root"), "core.pid")

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }
    private fun newSecret(): String = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

    /** 写运行配置，返回文件 */
    fun writeConfig(route: String, port: Int, secret: String): File {
        val yaml = RuntimeConfig.build(Profiles.currentText(), SettingsStore.value, port, secret, route)
        val f = File(dir(route), "config.yaml")
        val tmp = File(f.parentFile, "config.yaml.tmp")
        tmp.writeText(yaml)
        tmp.renameTo(f)
        return f
    }

    /** 启动内核。route=vpn 时必须给 tunFd */
    suspend fun start(route: String, tunFd: Int = -1): Result<Unit> = withContext(Dispatchers.IO) {
        stopProcess()
        val port = freePort()
        val secret = newSecret()
        flow.value = CoreState(Phase.Starting, route, null, port, secret)
        runCatching {
            if (!File(exe).exists()) throw IllegalStateException("安装包里没有内核（libmihomo.so）")
            val cfg = writeConfig(route, port, secret)
            val log = logFile(route)
            if (route == "root") {
                rootProc = Root.start(exe, dir(route), cfg, log, pidFile())
            } else {
                if (!Native.available) throw IllegalStateException("原生启动器没有加载")
                val r = Native.spawn(exe, arrayOf("-d", dir(route).path, "-f", cfg.path), tunFd, log.path)
                if (r <= 0) throw IllegalStateException("启动内核失败（错误码 ${-r}）")
                pid = r
            }
            val c = Controller(port, secret)
            // 等控制接口能用，最多 15 秒
            var ok = false
            for (i in 0 until 75) {
                if (!alive()) break
                if (runCatching { c.version() }.isSuccess) { ok = true; break }
                delay(200)
            }
            if (!ok) {
                val tail = runCatching { log.readLines().takeLast(4).joinToString(" / ") }.getOrDefault("")
                stopProcess()
                throw IllegalStateException(if (route == "root" && !Root.alive(pidFile()) && tail.isBlank()) "没有拿到 root 权限，或者 root 下内核没能启动" else "内核没有启动成功${if (tail.isNotBlank()) "：$tail" else ""}")
            }
            controller = c
            flow.value = CoreState(Phase.Running, route, null, port, secret, System.currentTimeMillis())
            watchProcess()
        }.onFailure { flow.value = CoreState(Phase.Error, route, it.message) }
    }

    fun alive(): Boolean = if (flow.value.route == "root") Root.alive(pidFile()) else pid > 0 && Native.alive(pid)

    private fun watchProcess() {
        watch?.cancel()
        watch = scope.launch {
            while (isActive) {
                delay(2000)
                if (flow.value.phase == Phase.Running && !alive()) {
                    val tail = runCatching { logFile().readLines().takeLast(3).joinToString(" / ") }.getOrDefault("")
                    controller = null
                    flow.value = flow.value.copy(phase = Phase.Error, message = "内核意外退出了${if (tail.isNotBlank()) "：$tail" else ""}")
                    break
                }
            }
        }
    }

    private fun stopProcess() {
        watch?.cancel()
        controller = null
        if (pid > 0) {
            Native.kill(pid)
            for (i in 0 until 20) {
                if (!Native.alive(pid)) break
                Thread.sleep(100)
            }
            pid = 0
        }
        if (rootProc != null || Root.alive(pidFile())) {
            Root.stop(pidFile())
            rootProc?.destroy()
            rootProc = null
        }
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        flow.value = flow.value.copy(phase = Phase.Stopping)
        stopProcess()
        flow.value = CoreState(Phase.Off, flow.value.route)
    }

    /** 订阅或设置变了：重新生成配置让内核热加载 */
    suspend fun reload(): Result<Unit> = withContext(Dispatchers.IO) {
        val s = flow.value
        val c = controller ?: return@withContext Result.success(Unit)
        runCatching { c.reload(writeConfig(s.route, s.port, s.secret).path) }
    }
}
