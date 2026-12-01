/*
 * alroot: lets the AlphaLink camera app run one command with the camera's own privileges, by
 * handing it to a Sony system process over the camera's internal message bus (the same route
 * OpenMemories Tweak uses).  No shell is opened on the network, and nothing here runs unless the
 * app asks for it.  The command is fire-and-forget, so to see its result have it write to a file.
 *
 * Freestanding on purpose: it calls only the four bus functions (already on the camera) and the
 * JNI function table, so it needs no C library and loads cleanly under the camera's old linker.
 */
#include <jni.h>

/* Provided by the camera's libosal_uipc.so at run time (dummy stubs only for linking). */
extern int osal_valloc_msg_wait(int type, void **addr, int len, int flag);
extern int osal_snd_msg(int type, void *addr);

#define MSG_BOOTIN 0x94020A   /* the bus endpoint that starts things at boot, runs as the system */
#define CMD_RUN    0x940005   /* "run this shell command" */
#define MAX_CMD    255

static int c_len(const char *s) {
    int n = 0;
    while (s[n]) n++;
    return n;
}

/* Returns 0 when the command was handed over, or a negative/bus error code otherwise. */
JNIEXPORT jint JNICALL Java_com_instanttransfer_RootExec_nativeExec(JNIEnv *env, jclass cls, jstring command) {
    const char *cmd = (*env)->GetStringUTFChars(env, command, 0);
    if (!cmd) return -2;
    int len = c_len(cmd);
    if (len > MAX_CMD) { (*env)->ReleaseStringUTFChars(env, command, cmd); return -3; }

    char *msg = 0;
    int err = osal_valloc_msg_wait(MSG_BOOTIN, (void **) &msg, (int) sizeof(int) + len + 1, 1);
    if (err || !msg) { (*env)->ReleaseStringUTFChars(env, command, cmd); return err ? err : -4; }

    ((int *) msg)[0] = CMD_RUN;
    char *dst = msg + sizeof(int);
    for (int i = 0; i < len; i++) dst[i] = cmd[i];
    dst[len] = 0;

    err = osal_snd_msg(MSG_BOOTIN, msg);   /* async: the buffer is owned by the bus now */
    (*env)->ReleaseStringUTFChars(env, command, cmd);
    return err;
}
