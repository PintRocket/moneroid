#pragma once
// What the native wallet needs from the app's :network gateway. Implemented over JNI
// (IRpcTransport) in production and by fakes in tests.
#include <chrono>
#include <cstdint>
#include <string>

namespace moneroid {

struct GatewayReply {
    // Transport-level outcome as RpcCodes (0 = OK). Non-zero: no HTTP exchange happened
    // (no node chosen, consent denied, offline, invalid request, ...).
    int32_t status = -1;
    int32_t httpCode = 0;
    std::string contentType;
    int64_t contentLength = -1;  // must be >= 0 when bodyFd >= 0
    int bodyFd = -1;             // read end of the body pipe; owned by the receiver
};

class GatewayTransport {
public:
    virtual ~GatewayTransport() = default;
    // One request. Never blocks for longer than `timeout` waiting for headers.
    virtual GatewayReply call(const std::string& method, const std::string& path,
                              const std::string& contentType, const std::string& body,
                              std::chrono::milliseconds timeout) = 0;
    // True while the gateway is online and a node is selected. Cheap; no I/O.
    virtual bool online() = 0;
};

}  // namespace moneroid
