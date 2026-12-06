// 启动内核子进程：把 VPN 的 tun fd 交给子进程（放在固定的 3 号），标准输出写进日志文件。
#pragma once
#include <sys/types.h>
// 成功返回子进程 pid，失败返回 -errno
pid_t nelah_spawn(const char *exe, char *const argv[], int tun_fd, const char *log_path);
// 1 = 还在运行，0 = 已退出（并回收）
int nelah_alive(pid_t pid);
