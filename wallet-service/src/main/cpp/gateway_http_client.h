#pragma once
// wallet2's only HTTP client: every request goes to the app's :network gateway.
// wallet2 cannot choose the host, the proxy or the credentials; the app does.
#include <atomic>
#include <memory>
#include <mutex>

#include "net/abstract_http_client.h"
#include "gateway_transport.h"
#include "pipe_body.h"

namespace moneroid {

class GatewayHttpClient final : public epee::net_utils::http::abstract_http_client {
public:
    explicit GatewayHttpClient(std::shared_ptr<GatewayTransport> transport,
                               BodyLimits limits = BodyLimits{});

    bool set_proxy(const std::string& address) override;
    void set_server(std::string host, std::string port,
                    boost::optional<epee::net_utils::http::login> user,
                    epee::net_utils::ssl_options_t ssl_options) override;
    void set_auto_connect(bool) override {}
    bool connect(std::chrono::milliseconds timeout) override;
    bool disconnect() override;
    bool shutdown() override;
    bool is_connected(bool* ssl = nullptr) override;
    bool invoke(const boost::string_ref uri, const boost::string_ref method,
                const boost::string_ref body, std::chrono::milliseconds timeout,
                const epee::net_utils::http::http_response_info** ppresponse_info = nullptr,
                const epee::net_utils::http::fields_list& additional_params = {}) override;
    bool invoke_get(const boost::string_ref uri, std::chrono::milliseconds timeout,
                    const std::string& body = std::string(),
                    const epee::net_utils::http::http_response_info** ppresponse_info = nullptr,
                    const epee::net_utils::http::fields_list& additional_params = {}) override;
    bool invoke_post(const boost::string_ref uri, const std::string& body,
                     std::chrono::milliseconds timeout,
                     const epee::net_utils::http::http_response_info** ppresponse_info = nullptr,
                     const epee::net_utils::http::fields_list& additional_params = {}) override;
    uint64_t get_bytes_sent() const override { return m_sent.load(); }
    uint64_t get_bytes_received() const override { return m_received.load(); }

    static constexpr size_t kMaxRequestBody = 256 * 1024;  // mirrors RpcCodes

private:
    std::shared_ptr<GatewayTransport> m_transport;
    BodyLimits m_limits;
    std::mutex m_mutex;  // one request at a time; wallet2 also serializes
    epee::net_utils::http::http_response_info m_response;
    std::atomic<bool> m_connected{false};
    volatile bool m_abort = false;
    std::atomic<uint64_t> m_sent{0}, m_received{0};
};

class GatewayHttpClientFactory final : public epee::net_utils::http::http_client_factory {
public:
    explicit GatewayHttpClientFactory(std::shared_ptr<GatewayTransport> t) : m_t(std::move(t)) {}
    std::unique_ptr<epee::net_utils::http::abstract_http_client> create() override {
        return std::unique_ptr<epee::net_utils::http::abstract_http_client>(new GatewayHttpClient(m_t));
    }
private:
    std::shared_ptr<GatewayTransport> m_t;
};

}  // namespace moneroid
