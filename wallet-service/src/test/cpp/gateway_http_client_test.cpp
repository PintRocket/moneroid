// GatewayHttpClient against a fake gateway: routing, refusal paths, pipe bodies, fd hygiene.
#include "gateway_http_client.h"

#include <dirent.h>
#include <csignal>
#include <fcntl.h>
#include <unistd.h>

#include <cstdio>
#include <thread>
#include <vector>

#include "storages/http_abstract_invoke.h"

using namespace moneroid;
namespace http = epee::net_utils::http;

static int failures = 0;
#define EXPECT(c) do { if (!(c)) { std::fprintf(stderr, "FAIL %s:%d %s\n", __FILE__, __LINE__, #c); ++failures; } } while (0)

static int openFds() {
    int n = 0;
    if (DIR* d = opendir("/proc/self/fd")) { while (readdir(d)) ++n; closedir(d); }
    return n;
}

struct HeightReq { BEGIN_KV_SERIALIZE_MAP() END_KV_SERIALIZE_MAP() };
struct HeightRes {
    uint64_t height = 0;
    BEGIN_KV_SERIALIZE_MAP() KV_SERIALIZE(height) END_KV_SERIALIZE_MAP()
};

struct Seen { std::string method, path, contentType, body; };

class FakeGateway : public GatewayTransport {
public:
    bool isOnline = true;
    int32_t status = 0;
    int32_t httpCode = 200;
    std::string payload = "{}";
    int64_t declared = -2;  // -2: use payload size
    std::vector<Seen> seen;
    std::vector<std::thread> writers;

    ~FakeGateway() override { for (auto& t : writers) t.join(); }

    GatewayReply call(const std::string& m, const std::string& p, const std::string& ct,
                      const std::string& b, std::chrono::milliseconds) override {
        seen.push_back({m, p, ct, b});
        GatewayReply r;
        r.status = status;
        if (status != 0) return r;
        r.httpCode = httpCode;
        r.contentType = "application/json";
        r.contentLength = declared == -2 ? static_cast<int64_t>(payload.size()) : declared;
        int fds[2];
        if (pipe2(fds, O_CLOEXEC) != 0) std::abort();
        r.bodyFd = fds[0];
        writers.emplace_back([data = payload, w = fds[1]] {
            size_t off = 0;
            while (off < data.size()) {
                ssize_t n = write(w, data.data() + off, data.size() - off);
                if (n <= 0) break;
                off += static_cast<size_t>(n);
            }
            close(w);
        });
        return r;
    }
    bool online() override { return isOnline; }
};

int main() {
    signal(SIGPIPE, SIG_IGN);
    const int fdsBefore = openFds();
    {
        auto gw = std::make_shared<FakeGateway>();
        GatewayHttpClient c(gw);

        // wallet2 picks a host, a proxy and a login: none of them may take effect.
        c.set_server("evil.example", "18081", http::login("u", "p"), epee::net_utils::ssl_support_t::e_ssl_support_disabled);
        EXPECT(!c.set_proxy("127.0.0.1:9050"));
        EXPECT(c.set_proxy(""));

        EXPECT(c.connect(std::chrono::seconds(1)));
        const http::http_response_info* info = nullptr;
        EXPECT(c.invoke_post("/json_rpc", "{\"a\":1}", std::chrono::seconds(1), &info,
                             {{"Content-Type", "application/json"}, {"Authorization", "x"}}));
        EXPECT(info && info->m_response_code == 200 && info->m_body == "{}");
        EXPECT(gw->seen.back().path == "/json_rpc" && gw->seen.back().method == "POST");
        EXPECT(gw->seen.back().contentType == "application/json");

        // Real epee helper path, as wallet2 uses it.
        HeightReq req;
        HeightRes res;
        gw->payload = "{\"height\":3141592}";
        EXPECT(epee::net_utils::invoke_http_json("/get_height", req, res, c));
        EXPECT(res.height == 3141592);

        // Gateway says no (consent denied / offline / no node): no response, disconnected.
        gw->status = 3;
        EXPECT(!c.invoke_post("/json_rpc", "{}", std::chrono::seconds(1), &info));
        EXPECT(info == nullptr && !c.is_connected());
        gw->status = 0;

        // Offline gateway: connect fails and nothing is sent.
        gw->isOnline = false;
        const size_t before = gw->seen.size();
        EXPECT(!c.connect(std::chrono::seconds(1)));
        EXPECT(!c.invoke_post("/json_rpc", "{}", std::chrono::seconds(1), &info));
        EXPECT(gw->seen.size() == before);
        gw->isOnline = true;

        // Oversized request body is refused before reaching the gateway.
        EXPECT(!c.invoke_post("/json_rpc", std::string(GatewayHttpClient::kMaxRequestBody + 1, 'x'),
                              std::chrono::seconds(1), &info));
        EXPECT(gw->seen.size() == before);

        // Body that doesn't match Content-Length fails the call.
        c.connect(std::chrono::seconds(1));
        gw->payload = "short"; gw->declared = 10;
        EXPECT(!c.invoke_post("/json_rpc", "{}", std::chrono::seconds(1), &info));
        gw->declared = -2;

        // Cap: a 2 KiB-capped client refuses a 4 KiB body.
        GatewayHttpClient small(gw, BodyLimits{2048});
        small.connect(std::chrono::seconds(1));
        gw->payload = std::string(4096, 'b');
        EXPECT(!small.invoke_post("/getblocks.bin", "x", std::chrono::seconds(1), &info));

        // After shutdown() nothing more goes out.
        c.shutdown();
        const size_t n = gw->seen.size();
        EXPECT(!c.invoke_post("/json_rpc", "{}", std::chrono::seconds(1), &info));
        EXPECT(gw->seen.size() == n);
    }
    EXPECT(openFds() == fdsBefore);
    std::printf("%s (%d failures)\n", failures ? "FAILED" : "OK", failures);
    return failures ? 1 : 0;
}
