#pragma once
#include <jni.h>

#include <memory>

#include "gateway_transport.h"

namespace moneroid {

// GatewayTransport implemented by calling NativeTransport.call() over JNI. Holds a global
// ref to the Kotlin object; usable from any thread (attaches as needed).
std::shared_ptr<GatewayTransport> makeJniGatewayTransport(JNIEnv* env, jobject nativeTransport);

}  // namespace moneroid
