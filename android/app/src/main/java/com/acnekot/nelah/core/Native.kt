package com.acnekot.nelah.core

/** 原生启动器（src/main/cpp）：fork + exec 内核，把 VPN 的 tun fd 交给子进程的 3 号描述符。 */
object Native {
    private var loaded = runCatching { System.loadLibrary("nelah") }.isSuccess
    val available get() = loaded

    /** 成功返回 pid，失败返回 -errno */
    @JvmStatic external fun spawn(exe: String, args: Array<String>, tunFd: Int, logPath: String): Int
    @JvmStatic external fun alive(pid: Int): Boolean
    @JvmStatic external fun kill(pid: Int)
}
