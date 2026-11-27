/*
 * allaunch: starts a program detached from the AlphaLink app, so it keeps running after the
 * app exits.  Usage: allaunch LOGFILE PROGRAM [ARGS...]
 * Output goes to LOGFILE (appended) for diagnosis.
 */
#include <fcntl.h>
#include <signal.h>
#include <stdio.h>
#include <unistd.h>

int main(int argc, char **argv) {
    if (argc < 3) return 2;
    pid_t pid = fork();
    if (pid < 0) return 1;
    if (pid > 0) return 0;          /* the app gets its answer at once */
    setsid();                        /* own session: not tied to the app's process */
    signal(SIGHUP, SIG_IGN);
    if (fork() > 0) _exit(0);        /* never a session leader again: can't regain a terminal */
    int fd = open(argv[1], O_WRONLY | O_CREAT | O_APPEND, 0644);
    int nul = open("/dev/null", O_RDONLY);
    if (nul >= 0) dup2(nul, 0);
    if (fd >= 0) { dup2(fd, 1); dup2(fd, 2); }
    execv(argv[2], argv + 2);
    perror("allaunch: exec failed");
    return 127;
}
