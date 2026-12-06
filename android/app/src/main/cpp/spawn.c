#include "spawn.h"
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdlib.h>
#include <sys/wait.h>
#include <unistd.h>

#define TUN_CHILD_FD 3

pid_t nelah_spawn(const char *exe, char *const argv[], int tun_fd, const char *log_path) {
    int logfd = open(log_path, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
    if (logfd < 0) return -errno;
    pid_t pid = fork();
    if (pid < 0) {
        int e = errno;
        close(logfd);
        return -e;
    }
    if (pid == 0) {
        // 子进程：只做 async-signal-safe 的事
        setsid();
        dup2(logfd, STDOUT_FILENO);
        dup2(logfd, STDERR_FILENO);
        int dn = open("/dev/null", O_RDONLY);
        if (dn >= 0) dup2(dn, STDIN_FILENO);
        if (tun_fd >= 0) {
            if (tun_fd == TUN_CHILD_FD) {
                int fl = fcntl(TUN_CHILD_FD, F_GETFD);
                fcntl(TUN_CHILD_FD, F_SETFD, fl & ~FD_CLOEXEC);
            } else if (dup2(tun_fd, TUN_CHILD_FD) < 0) {
                _exit(126);
            }
        }
        // 其余 fd 都关掉，避免把 Binder 等句柄带进内核进程
        for (int fd = TUN_CHILD_FD + (tun_fd >= 0 ? 1 : 0); fd < 1024; fd++) close(fd);
        execv(exe, argv);
        _exit(127);
    }
    close(logfd);
    return pid;
}

int nelah_alive(pid_t pid) {
    if (pid <= 0) return 0;
    int status;
    pid_t r = waitpid(pid, &status, WNOHANG);
    if (r == 0) return 1;
    if (r == pid) return 0;
    // 不是我们的子进程（比如 root 模式）：用 kill 0 探测
    return kill(pid, 0) == 0 ? 1 : 0;
}
