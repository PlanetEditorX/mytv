// JNI 桥：把 nodejs-mobile 的 libnode.so 拉起来跑聚合服务。
//
// 参考 nodejs-mobile-cordova 的 native-lib.cpp（MIT, Janea Systems）实现，
// 去掉了 Cordova 通道部分，改成「阻塞式启动 + 工作目录/数据目录可控」。

#include <jni.h>
#include <pthread.h>
#include <unistd.h>
#include <cstdlib>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>
#include <android/log.h>

#include "node.h"

#define LOG_TAG "NodeBridge"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static std::vector<std::string> g_args;
static std::string g_work_dir;
static std::string g_data_dir;
static int g_port = 0;

// ---------------------------------------------------------------- stdout/stderr

static int pipe_stdout[2];
static int pipe_stderr[2];

static void drain(int fd, int level) {
    char buf[2048];
    ssize_t n;
    while ((n = read(fd, buf, sizeof buf - 1)) > 0) {
        if (buf[n - 1] == '\n') --n;
        buf[n] = 0;
        __android_log_write(level, "IPTV-Node", buf);
    }
}

static void* stdout_thread(void*) {
    drain(pipe_stdout[0], ANDROID_LOG_INFO);
    return nullptr;
}

static void* stderr_thread(void*) {
    drain(pipe_stderr[0], ANDROID_LOG_ERROR);
    return nullptr;
}

static void redirect_output() {
    setvbuf(stdout, nullptr, _IONBF, 0);
    if (pipe(pipe_stdout) == 0) {
        dup2(pipe_stdout[1], STDOUT_FILENO);
        pthread_t t;
        if (pthread_create(&t, nullptr, stdout_thread, nullptr) == 0) pthread_detach(t);
    }
    setvbuf(stderr, nullptr, _IONBF, 0);
    if (pipe(pipe_stderr) == 0) {
        dup2(pipe_stderr[1], STDERR_FILENO);
        pthread_t t;
        if (pthread_create(&t, nullptr, stderr_thread, nullptr) == 0) pthread_detach(t);
    }
}

// ---------------------------------------------------------------- node thread

static int g_exit_code = -1;

static void* node_main(void*) {
    std::vector<char*> argv;
    argv.reserve(g_args.size() + 1);
    for (auto& s : g_args) argv.push_back(const_cast<char*>(s.c_str()));
    argv.push_back(nullptr);

    if (!g_work_dir.empty() && chdir(g_work_dir.c_str()) != 0) {
        LOGE("chdir(%s) failed", g_work_dir.c_str());
    }

    setenv("NODE_PATH", (g_work_dir + "/node_modules").c_str(), 1);
    setenv("HOME", g_work_dir.c_str(), 1);
    setenv("TMPDIR", (g_work_dir + "/tmp").c_str(), 1);
    // 聚合服务的数据目录（配置/缓存/生成的 m3u），与代码目录分开，升级源码不丢配置
    if (!g_data_dir.empty()) setenv("mdataDir", g_data_dir.c_str(), 1);
    // 监听端口：同机 1905 被 Docker 版占掉时由 Kotlin 侧仲裁换成其它端口
    if (g_port > 0) {
        char port_buf[16];
        snprintf(port_buf, sizeof port_buf, "%d", g_port);
        setenv("mport", port_buf, 1);
        LOGI("mport=%s", port_buf);
    }

    LOGI("node::Start argc=%d workDir=%s dataDir=%s port=%d",
         (int) argv.size() - 1, g_work_dir.c_str(), g_data_dir.c_str(), g_port);

    redirect_output();
    g_exit_code = node::Start((int) argv.size() - 1, argv.data());
    LOGE("node exited with code %d", g_exit_code);
    return nullptr;
}

extern "C"
JNIEXPORT jint JNICALL
Java_com_mytvnode_node_NodeBridge_nativeStart(JNIEnv* env, jclass /*clazz*/,
                                              jobjectArray args, jstring workDir,
                                              jstring dataDir, jint port) {
    const char* work = env->GetStringUTFChars(workDir, nullptr);
    g_work_dir = work;
    env->ReleaseStringUTFChars(workDir, work);

    g_port = (int) port;

    if (dataDir != nullptr) {
        const char* data = env->GetStringUTFChars(dataDir, nullptr);
        g_data_dir = data;
        env->ReleaseStringUTFChars(dataDir, data);
    }

    jsize count = env->GetArrayLength(args);
    g_args.clear();
    for (jsize i = 0; i < count; ++i) {
        auto js = (jstring) env->GetObjectArrayElement(args, i);
        const char* utf = env->GetStringUTFChars(js, nullptr);
        g_args.emplace_back(utf);
        env->ReleaseStringUTFChars(js, utf);
        env->DeleteLocalRef(js);
    }
    env->DeleteLocalRef(args);

    // Node 需要较大的栈（V8 + 深递归的 JS 处理），pthread 默认只有 1MB
    pthread_attr_t attr;
    pthread_attr_init(&attr);
    pthread_attr_setstacksize(&attr, 16 * 1024 * 1024);

    pthread_t tid;
    int rc = pthread_create(&tid, &attr, node_main, nullptr);
    pthread_attr_destroy(&attr);
    if (rc != 0) {
        LOGE("pthread_create failed: %d", rc);
        return -1;
    }

    // 阻塞直到 node 进程内退出，Kotlin 侧据此做重启退避
    pthread_join(tid, nullptr);
    return g_exit_code;
}
