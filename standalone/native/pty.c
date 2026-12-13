#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <signal.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>

static char **vector(char *data, int size) {
    int n = 0;
    for (int i = 0; i < size; i++) if (!data[i]) n++;
    char **out = calloc((size_t)n + 1, sizeof(char *));
    if (!out) return NULL;
    int j = 0;
    for (int i = 0; i < size;) { out[j++] = data + i; i += (int)strlen(data + i) + 1; }
    return out;
}

int oc_spawn(const char *file, const char *cwd, char *args, int args_size,
             char *env, int env_size, int cols, int rows, int *master_out) {
    char **argv = vector(args, args_size), **envp = vector(env, env_size);
    if (!argv || !envp) { free(argv); free(envp); return -ENOMEM; }
    int master = posix_openpt(O_RDWR | O_NOCTTY | O_CLOEXEC);
    if (master < 0) { free(argv); free(envp); return -errno; }
    char name[128];
    if (grantpt(master) || unlockpt(master) || ptsname_r(master, name, sizeof(name))) {
        int error = errno; close(master); free(argv); free(envp); return -error;
    }
    int slave = open(name, O_RDWR | O_NOCTTY | O_CLOEXEC);
    if (slave < 0) { int error = errno; close(master); free(argv); free(envp); return -error; }
    struct winsize size = {.ws_row = rows, .ws_col = cols};
    ioctl(slave, TIOCSWINSZ, &size);
    int errors[2];
    if (pipe2(errors, O_CLOEXEC)) { int error = errno; close(master); close(slave); free(argv); free(envp); return -error; }
    pid_t pid = fork();
    if (pid == 0) {
        close(errors[0]); close(master);
        int error = 0;
        if (setsid() < 0 || ioctl(slave, TIOCSCTTY, 0) < 0 || chdir(cwd) < 0) error = errno;
        if (!error) {
            for (int i = 0; i < 3; i++) if (dup2(slave, i) < 0) error = errno;
            if (slave > 2) close(slave);
            signal(SIGINT, SIG_DFL); signal(SIGTERM, SIG_DFL); signal(SIGHUP, SIG_DFL);
            signal(SIGPIPE, SIG_DFL); signal(SIGCHLD, SIG_DFL);
            sigset_t empty; sigemptyset(&empty); sigprocmask(SIG_SETMASK, &empty, NULL);
            if (!error) execve(file, argv, envp);
            error = errno;
        }
        (void)!write(errors[1], &error, sizeof(error)); _exit(127);
    }
    int saved = errno;
    close(slave); close(errors[1]); free(argv); free(envp);
    if (pid < 0) { close(errors[0]); close(master); return -saved; }
    int child_error = 0;
    ssize_t got;
    do { got = read(errors[0], &child_error, sizeof(child_error)); } while (got < 0 && errno == EINTR);
    close(errors[0]);
    if (got != 0) {
        kill(-pid, SIGKILL); waitpid(pid, NULL, 0); close(master);
        return -(child_error ? child_error : EIO);
    }
    fcntl(master, F_SETFL, fcntl(master, F_GETFL) | O_NONBLOCK);
    *master_out = master;
    return pid;
}
int oc_read(int fd, void *buf, int size) { int n = read(fd, buf, size); return n < 0 ? -errno : n; }
int oc_write(int fd, const void *buf, int size) { int n = write(fd, buf, size); return n < 0 ? -errno : n; }
int oc_resize(int fd, int cols, int rows) {
    if (cols < 1 || rows < 1 || cols > 1000 || rows > 1000) return -EINVAL;
    struct winsize size = {.ws_row = rows, .ws_col = cols}; return ioctl(fd, TIOCSWINSZ, &size);
}
int oc_wait(int pid, int *status) { return waitpid(pid, status, WNOHANG); }
int oc_signal(int pid, int sig) { return kill(-pid, sig); }
int oc_signal_foreground(int fd, int sig) {
    pid_t group = tcgetpgrp(fd);
    return group > 0 ? kill(-group, sig) : -1;
}
int oc_close(int fd) { return close(fd); }
