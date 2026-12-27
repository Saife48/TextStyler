// TextStyler Zygisk loader. It loads classes.dex into the keyboard process only.
#include <android/log.h>
#include <android/looper.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/eventfd.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>

#include "zygisk.hpp"

#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "TextStyler", __VA_ARGS__)

#ifdef TS_DEBUG
static constexpr jboolean kDebug = JNI_TRUE;
#else
static constexpr jboolean kDebug = JNI_FALSE;
#endif

namespace {

constexpr char kConfig[] = "/data/adb/textstyler/config.ini";
constexpr char kDefaultConfig[] = "/data/adb/modules/textstyler/config.default.ini";
constexpr char kDex[] = "/data/adb/modules/textstyler/classes.dex";
constexpr char kGboard[] = "com.google.android.inputmethod.latin";
constexpr uint32_t kMaxBlob = 4u << 20;

struct Blob {
    uint8_t *data;
    uint32_t size;
};

Blob g_config;
Blob g_dex;
JavaVM *g_vm;

bool receive(int fd, void *buffer, size_t size) {
    auto *p = static_cast<uint8_t *>(buffer);
    while (size > 0) {
        ssize_t n = read(fd, p, size);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return false;
        p += n;
        size -= n;
    }
    return true;
}

bool deliver(int fd, const void *buffer, size_t size) {
    auto *p = static_cast<const uint8_t *>(buffer);
    while (size > 0) {
        ssize_t n = send(fd, p, size, MSG_NOSIGNAL);
        if (n < 0 && errno == EINTR) continue;
        if (n <= 0) return false;
        p += n;
        size -= n;
    }
    return true;
}

bool receive_blob(int fd, Blob &blob) {
    if (!receive(fd, &blob.size, 4) || blob.size == 0 || blob.size > kMaxBlob) return false;
    blob.data = static_cast<uint8_t *>(malloc(blob.size));
    return blob.data != nullptr && receive(fd, blob.data, blob.size);
}

bool deliver_blob(int fd, const Blob &blob) {
    return deliver(fd, &blob.size, 4) && deliver(fd, blob.data, blob.size);
}

// ---- root companion ----

bool read_file(const char *path, Blob &blob) {
    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return false;
    struct stat info {};
    bool ok = fstat(fd, &info) == 0 && info.st_size > 0 && info.st_size <= kMaxBlob;
    if (ok) {
        blob.size = static_cast<uint32_t>(info.st_size);
        blob.data = static_cast<uint8_t *>(malloc(blob.size));
        ok = blob.data != nullptr && receive(fd, blob.data, blob.size);
    }
    close(fd);
    return ok;
}

bool is_space(char c) { return c == ' ' || c == '\t' || c == '\r'; }

bool in_list(const char *p, const char *end, const char *name) {
    size_t length = strlen(name);
    while (p < end) {
        const char *comma = static_cast<const char *>(memchr(p, ',', end - p));
        if (comma == nullptr) comma = end;
        const char *a = p, *b = comma;
        while (a < b && is_space(*a)) a++;
        while (b > a && is_space(b[-1])) b--;
        if (static_cast<size_t>(b - a) == length && memcmp(a, name, length) == 0) return true;
        p = comma + 1;
    }
    return false;
}

// Reads the "keyboards=" line. Without one, only Gboard is a target.
bool is_keyboard(const Blob &config, const char *process) {
    const char *p = reinterpret_cast<const char *>(config.data);
    const char *end = p + config.size;
    if (config.size >= 3 && memcmp(p, "\xEF\xBB\xBF", 3) == 0) p += 3;
    bool found = false, listed = false;
    while (p < end) {
        const char *eol = static_cast<const char *>(memchr(p, '\n', end - p));
        if (eol == nullptr) eol = end;
        const char *s = p;
        while (s < eol && is_space(*s)) s++;
        if (eol - s > 9 && memcmp(s, "keyboards", 9) == 0) {
            s += 9;
            while (s < eol && is_space(*s)) s++;
            if (s < eol && *s == '=') {
                found = true;
                listed = in_list(s + 1, eol, process);
            }
        }
        p = eol + 1;
    }
    return found ? listed : strcmp(process, kGboard) == 0;
}

// Safety net: a keyboard that keeps restarting stops being injected until reboot,
// so a bug here cannot leave the phone without a working keyboard.
bool crash_looping() {
    static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
    static time_t starts[6];
    static int next;
    static bool tripped;
    pthread_mutex_lock(&lock);
    timespec now {};
    clock_gettime(CLOCK_BOOTTIME, &now);
    if (starts[next] != 0 && now.tv_sec - starts[next] < 60) tripped = true;
    starts[next] = now.tv_sec;
    next = (next + 1) % 6;
    bool result = tripped;
    pthread_mutex_unlock(&lock);
    return result;
}

void companion(int client) {
    char process[256];
    uint32_t length = 0;
    if (!receive(client, &length, 4) || length == 0 || length >= sizeof(process)) return;
    if (!receive(client, process, length)) return;
    process[length] = 0;

    Blob config {}, dex {};
    uint8_t go = 0;
    if ((read_file(kConfig, config) || read_file(kDefaultConfig, config)) && is_keyboard(config, process)) {
        if (crash_looping()) LOG("keyboard restarted too often; not loading until reboot");
        else if (read_file(kDex, dex)) go = 1;
    }
    if (deliver(client, &go, 1) && go) {
        deliver_blob(client, config);
        deliver_blob(client, dex);
    }
    free(config.data);
    free(dex.data);
}

// ---- inside the keyboard process ----

bool failed(JNIEnv *env, const void *value) {
    if (env->ExceptionCheck()) {
        env->ExceptionDescribe();
        env->ExceptionClear();
        return true;
    }
    return value == nullptr;
}

void run_agent(JNIEnv *env) {
    // Let the agent reflect on the two framework classes it needs.
    jclass runtime = env->FindClass("dalvik/system/VMRuntime");
    if (failed(env, runtime)) return;
    jmethodID get = env->GetStaticMethodID(runtime, "getRuntime", "()Ldalvik/system/VMRuntime;");
    if (failed(env, get)) return;
    jmethodID exempt = env->GetMethodID(runtime, "setHiddenApiExemptions", "([Ljava/lang/String;)V");
    if (failed(env, exempt)) return;
    jobject vm_runtime = env->CallStaticObjectMethod(runtime, get);
    if (failed(env, vm_runtime)) return;
    jclass string_class = env->FindClass("java/lang/String");
    if (failed(env, string_class)) return;
    jobjectArray allowed = env->NewObjectArray(2, string_class, nullptr);
    if (failed(env, allowed)) return;
    env->SetObjectArrayElement(allowed, 0, env->NewStringUTF("Landroid/app/ActivityThread;"));
    env->SetObjectArrayElement(allowed, 1, env->NewStringUTF("Landroid/os/Handler;"));
    env->CallVoidMethod(vm_runtime, exempt, allowed);
    if (failed(env, allowed)) return;

    // Load classes.dex from memory.
    jclass loader_class = env->FindClass("java/lang/ClassLoader");
    if (failed(env, loader_class)) return;
    jmethodID system = env->GetStaticMethodID(loader_class, "getSystemClassLoader", "()Ljava/lang/ClassLoader;");
    jmethodID load = env->GetMethodID(loader_class, "loadClass", "(Ljava/lang/String;)Ljava/lang/Class;");
    jclass memory_loader = env->FindClass("dalvik/system/InMemoryDexClassLoader");
    if (failed(env, memory_loader)) return;
    jmethodID create = env->GetMethodID(memory_loader, "<init>", "(Ljava/nio/ByteBuffer;Ljava/lang/ClassLoader;)V");
    if (failed(env, create)) return;
    jobject buffer = env->NewDirectByteBuffer(g_dex.data, g_dex.size);
    if (failed(env, buffer)) return;
    jobject parent = env->CallStaticObjectMethod(loader_class, system);
    if (failed(env, parent)) return;
    jobject loader = env->NewObject(memory_loader, create, buffer, parent);
    if (failed(env, loader)) return;
    jobject agent = env->CallObjectMethod(loader, load, env->NewStringUTF("dev.textstyler.Agent"));
    if (failed(env, agent)) return;
    jmethodID start = env->GetStaticMethodID(static_cast<jclass>(agent), "start", "([BZ)V");
    if (failed(env, start)) return;
    jbyteArray config = env->NewByteArray(g_config.size);
    if (failed(env, config)) return;
    env->SetByteArrayRegion(config, 0, g_config.size, reinterpret_cast<const jbyte *>(g_config.data));
    env->CallStaticVoidMethod(static_cast<jclass>(agent), start, config, kDebug);
    failed(env, config);
}

int on_main_loop(int fd, int, void *) {
    ALooper_removeFd(ALooper_forThread(), fd);
    close(fd);
    JNIEnv *env = nullptr;
    if (g_vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) == JNI_OK
            && env->PushLocalFrame(32) == JNI_OK) {
        run_agent(env);
        env->PopLocalFrame(nullptr);
    }
    return 1;
}

// The Java main loop does not exist yet. Android reuses this thread's native looper,
// so an already-signalled event fires as soon as that loop starts. No threads, no polling.
void schedule(JNIEnv *env) {
    if (env->GetJavaVM(&g_vm) != JNI_OK) return;
    ALooper *looper = ALooper_prepare(0);
    int fd = eventfd(1, EFD_CLOEXEC | EFD_NONBLOCK);
    if (looper == nullptr || fd < 0) return;
    ALooper_addFd(looper, fd, ALOOPER_POLL_CALLBACK, ALOOPER_EVENT_INPUT, on_main_loop, nullptr);
}

class TextStyler : public zygisk::ModuleBase {
public:
    void onLoad(zygisk::Api *api, JNIEnv *env) override {
        api_ = api;
        env_ = env;
    }

    void preAppSpecialize(zygisk::AppSpecializeArgs *args) override {
        inject_ = false;
        const char *name = args->nice_name ? env_->GetStringUTFChars(args->nice_name, nullptr) : nullptr;
        if (name != nullptr) {
            inject_ = fetch(name);
            env_->ReleaseStringUTFChars(args->nice_name, name);
        }
        // Every other app: unload completely.
        if (!inject_) api_->setOption(zygisk::DLCLOSE_MODULE_LIBRARY);
    }

    void postAppSpecialize(const zygisk::AppSpecializeArgs *) override {
        if (inject_) {
            LOG("loading into the keyboard");
            schedule(env_);
        }
    }

    void preServerSpecialize(zygisk::ServerSpecializeArgs *) override {
        api_->setOption(zygisk::DLCLOSE_MODULE_LIBRARY);
    }

private:
    bool fetch(const char *name) {
        uint32_t length = static_cast<uint32_t>(strlen(name));
        if (length == 0 || length >= 256) return false;
        int fd = api_->connectCompanion();
        if (fd < 0) return false;
        uint8_t go = 0;
        bool ok = deliver(fd, &length, 4) && deliver(fd, name, length) && receive(fd, &go, 1) && go
                && receive_blob(fd, g_config) && receive_blob(fd, g_dex);
        close(fd);
        return ok;
    }

    zygisk::Api *api_;
    JNIEnv *env_;
    bool inject_;
};

}  // namespace

REGISTER_ZYGISK_MODULE(TextStyler)
REGISTER_ZYGISK_COMPANION(companion)
