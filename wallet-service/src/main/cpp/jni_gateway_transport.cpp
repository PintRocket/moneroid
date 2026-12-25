#include "jni_gateway_transport.h"

#include <unistd.h>

#include <atomic>

namespace moneroid {

namespace {

class ScopedEnv {
public:
    explicit ScopedEnv(JavaVM* vm) : m_vm(vm) {
        if (vm->GetEnv(reinterpret_cast<void**>(&m_env), JNI_VERSION_1_6) == JNI_EDETACHED) {
            if (vm->AttachCurrentThread(&m_env, nullptr) == JNI_OK) m_attached = true;
            else m_env = nullptr;
        }
    }
    ~ScopedEnv() { if (m_attached) m_vm->DetachCurrentThread(); }
    JNIEnv* get() const { return m_env; }
private:
    JavaVM* m_vm;
    JNIEnv* m_env = nullptr;
    bool m_attached = false;
};

jbyteArray toBytes(JNIEnv* env, const std::string& s) {
    jbyteArray a = env->NewByteArray(static_cast<jsize>(s.size()));
    if (a != nullptr && !s.empty())
        env->SetByteArrayRegion(a, 0, static_cast<jsize>(s.size()), reinterpret_cast<const jbyte*>(s.data()));
    return a;
}

class JniGatewayTransport final : public GatewayTransport {
public:
    JniGatewayTransport(JNIEnv* env, jobject obj) {
        env->GetJavaVM(&m_vm);
        m_obj = env->NewGlobalRef(obj);
        jclass cls = env->GetObjectClass(obj);
        m_call = env->GetMethodID(cls, "call", "([B[B[B[B)[J");
        env->DeleteLocalRef(cls);
    }
    ~JniGatewayTransport() override {
        ScopedEnv e(m_vm);
        if (e.get() != nullptr) e.get()->DeleteGlobalRef(m_obj);
    }

    GatewayReply call(const std::string& method, const std::string& path,
                      const std::string& contentType, const std::string& body,
                      std::chrono::milliseconds) override {
        GatewayReply r;
        ScopedEnv e(m_vm);
        JNIEnv* env = e.get();
        if (env == nullptr || m_call == nullptr) return r;
        if (env->PushLocalFrame(8) != 0) { env->ExceptionClear(); return r; }
        jbyteArray jm = toBytes(env, method), jp = toBytes(env, path);
        jbyteArray jc = toBytes(env, contentType), jb = toBytes(env, body);
        jlongArray res = nullptr;
        if (!env->ExceptionCheck())
            res = static_cast<jlongArray>(env->CallObjectMethod(m_obj, m_call, jm, jp, jc, jb));
        if (env->ExceptionCheck()) { env->ExceptionClear(); res = nullptr; }
        // Wipe the request copy in the Java heap: it may contain wallet data (e.g. key images).
        if (jb != nullptr && !body.empty()) {
            const std::string zeros(body.size(), '\0');
            env->SetByteArrayRegion(jb, 0, static_cast<jsize>(zeros.size()), reinterpret_cast<const jbyte*>(zeros.data()));
        }
        if (res != nullptr && env->GetArrayLength(res) == 4) {
            jlong v[4];
            env->GetLongArrayRegion(res, 0, 4, v);
            r.status = static_cast<int32_t>(v[0]);
            r.httpCode = static_cast<int32_t>(v[1]);
            r.contentLength = v[2];
            r.bodyFd = static_cast<int>(v[3]);
            if (r.status != 0 && r.bodyFd >= 0) { ::close(r.bodyFd); r.bodyFd = -1; }
        }
        env->PopLocalFrame(nullptr);
        return r;
    }

    bool online() override { return m_obj != nullptr && m_call != nullptr; }

private:
    JavaVM* m_vm = nullptr;
    jobject m_obj = nullptr;
    jmethodID m_call = nullptr;
};

}  // namespace

std::shared_ptr<GatewayTransport> makeJniGatewayTransport(JNIEnv* env, jobject nativeTransport) {
    return std::make_shared<JniGatewayTransport>(env, nativeTransport);
}

}  // namespace moneroid
