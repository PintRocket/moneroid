// JNI entry points for com.moneroid.wallet.nativebridge.NativeBridge.
// Rules: every input from Java is validated here too; secrets cross as byte
// arrays only and are wiped after use; nothing is logged.
#include <jni.h>

#include <cstring>
#include <string>

#include "isolation_probe.h"

namespace {
// Bump when the native API changes; the Kotlin side refuses a mismatch.
constexpr jint kNativeApiVersion = 18;
constexpr jsize kMaxPathBytes = 4096;
}  // namespace

extern "C" {

JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeApiVersion(JNIEnv*, jclass) {
    return kNativeApiVersion;
}

// Path arrives as UTF-8 bytes (never a jstring) to keep one convention for all inputs.
JNIEXPORT jint JNICALL
Java_com_moneroid_wallet_nativebridge_NativeBridge_nativeProbeIsolation(JNIEnv* env, jclass,
                                                                        jbyteArray path) {
    if (path == nullptr) return moneroid::probeIsolation(nullptr);
    const jsize len = env->GetArrayLength(path);
    if (len <= 0 || len > kMaxPathBytes) return -1;
    std::string p(static_cast<size_t>(len), '\0');
    env->GetByteArrayRegion(path, 0, len, reinterpret_cast<jbyte*>(&p[0]));
    if (env->ExceptionCheck() || p.find('\0') != std::string::npos) return -1;
    return moneroid::probeIsolation(p.c_str());
}

}  // extern "C"
