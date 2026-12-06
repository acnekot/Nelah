package com.acnekot.nelah.core

import java.io.File
import java.util.concurrent.TimeUnit

/** root 相关：检测 su、以 root 运行内核、结束 root 进程 */
object Root {
    /** 能拿到 root 吗（会弹出 Magisk / KernelSU 的授权框） */
    fun available(): Boolean = runCatching {
        val p = ProcessBuilder("su", "-c", "id -u").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor(8, TimeUnit.SECONDS) && out.trim().lines().lastOrNull() == "0"
    }.getOrDefault(false)

    private fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /** 以 root 启动内核，pid 写进 pidFile，返回 su 进程 */
    fun start(exe: String, dir: File, cfg: File, log: File, pidFile: File): Process {
        pidFile.delete()
        val cmd = "echo \$\$ > ${q(pidFile.path)}; exec ${q(exe)} -d ${q(dir.path)} -f ${q(cfg.path)} > ${q(log.path)} 2>&1"
        return ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start()
    }

    fun stop(pidFile: File) {
        val pid = runCatching { pidFile.readText().trim().toInt() }.getOrNull() ?: return
        runCatching {
            ProcessBuilder("su", "-c", "kill $pid 2>/dev/null; sleep 1; kill -9 $pid 2>/dev/null; true").start().waitFor(5, TimeUnit.SECONDS)
        }
        pidFile.delete()
    }

    fun alive(pidFile: File): Boolean {
        val pid = runCatching { pidFile.readText().trim().toInt() }.getOrNull() ?: return false
        return File("/proc/$pid").exists()
    }
}
