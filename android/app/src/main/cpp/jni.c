#include <jni.h>
#include <signal.h>
#include <stdlib.h>
#include <string.h>
#include "spawn.h"

JNIEXPORT jint JNICALL Java_com_acnekot_nelah_core_Native_spawn(JNIEnv *env, jclass cls, jstring jexe, jobjectArray jargs, jint tunFd, jstring jlog) {
    const char *exe = (*env)->GetStringUTFChars(env, jexe, NULL);
    const char *log = (*env)->GetStringUTFChars(env, jlog, NULL);
    jsize n = (*env)->GetArrayLength(env, jargs);
    char **argv = calloc((size_t)n + 2, sizeof(char *));
    argv[0] = strdup(exe);
    for (jsize i = 0; i < n; i++) {
        jstring s = (jstring)(*env)->GetObjectArrayElement(env, jargs, i);
        const char *c = (*env)->GetStringUTFChars(env, s, NULL);
        argv[i + 1] = strdup(c);
        (*env)->ReleaseStringUTFChars(env, s, c);
        (*env)->DeleteLocalRef(env, s);
    }
    pid_t pid = nelah_spawn(exe, argv, tunFd, log);
    for (jsize i = 0; i <= n; i++) free(argv[i]);
    free(argv);
    (*env)->ReleaseStringUTFChars(env, jexe, exe);
    (*env)->ReleaseStringUTFChars(env, jlog, log);
    return (jint)pid;
}

JNIEXPORT jboolean JNICALL Java_com_acnekot_nelah_core_Native_alive(JNIEnv *env, jclass cls, jint pid) {
    return nelah_alive((pid_t)pid) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL Java_com_acnekot_nelah_core_Native_kill(JNIEnv *env, jclass cls, jint pid) {
    if (pid > 0) {
        kill((pid_t)pid, SIGTERM);
    }
}
