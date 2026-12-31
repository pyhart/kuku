// JNI bridge that starts the embedded Node.js runtime (nodejs-mobile) in-process.
// It builds a C argv from the Java String[] and hands it to node_start(), which
// runs the Node event loop on the calling thread until the server stops.
#include <jni.h>
#include <cstring>
#include <cstdlib>
#include <android/log.h>

#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "liwoo-node", __VA_ARGS__)

// nodejs-mobile exposes this C entry point in libnode.so. It is not declared in
// node.h, so we declare it ourselves; the linker resolves it against libnode.so.
extern "C" int node_start(int argc, char *argv[]);

extern "C" jint JNICALL
Java_com_ryanjr_app_NodeService_startNodeWithArguments(JNIEnv *env, jobject /* this */, jobjectArray arguments) {
    jsize count = env->GetArrayLength(arguments);

    // Total bytes needed for all argument strings plus their null terminators.
    int bytes = 0;
    for (jsize i = 0; i < count; i++) {
        auto s = (jstring) env->GetObjectArrayElement(arguments, i);
        const char *c = env->GetStringUTFChars(s, nullptr);
        bytes += (int) strlen(c) + 1;
        env->ReleaseStringUTFChars(s, c);
        env->DeleteLocalRef(s);
    }

    char *buffer = (char *) calloc(bytes > 0 ? bytes : 1, sizeof(char));
    char **argv = (char **) calloc(count > 0 ? count : 1, sizeof(char *));
    char *cursor = buffer;
    for (jsize i = 0; i < count; i++) {
        auto s = (jstring) env->GetObjectArrayElement(arguments, i);
        const char *c = env->GetStringUTFChars(s, nullptr);
        size_t len = strlen(c);
        memcpy(cursor, c, len);
        argv[i] = cursor;
        cursor += len + 1;
        env->ReleaseStringUTFChars(s, c);
        env->DeleteLocalRef(s);
    }

    LOG("starting node with %d args", (int) count);
    int result = node_start((int) count, argv);
    LOG("node exited with %d", result);

    free(argv);
    free(buffer);
    return (jint) result;
}
