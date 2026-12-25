#include "gateway_http_client.h"

#include <unistd.h>

namespace moneroid {

namespace http = epee::net_utils::http;

GatewayHttpClient::GatewayHttpClient(std::shared_ptr<GatewayTransport> transport, BodyLimits limits)
    : m_transport(std::move(transport)), m_limits(limits) {}

// The gateway picks Tor or a proxy. A non-empty proxy from wallet2 means some
// code path tried to pick its own route: refuse, so the caller fails visibly.
bool GatewayHttpClient::set_proxy(const std::string& address) { return address.empty(); }

// Host, port, login and TLS settings are ignored on purpose: the app sends every request
// to the node the user selected and approved, with credentials it holds itself.
void GatewayHttpClient::set_server(std::string, std::string, boost::optional<http::login> user,
                                   epee::net_utils::ssl_options_t) {
    if (user) user->password.wipe();  // never kept here
    m_connected = false;
}

bool GatewayHttpClient::connect(std::chrono::milliseconds) {
    m_abort = false;
    m_connected = m_transport->online();
    return m_connected;
}

bool GatewayHttpClient::disconnect() { m_connected = false; return true; }

bool GatewayHttpClient::shutdown() {  // any thread; interrupts a body read within ~250 ms
    m_abort = true;
    m_connected = false;
    return true;
}

bool GatewayHttpClient::is_connected(bool* ssl) {
    if (ssl) *ssl = false;  // TLS (if any) is the gateway's; wallet2 must not rely on it
    return m_connected && m_transport->online();
}

bool GatewayHttpClient::invoke(const boost::string_ref uri, const boost::string_ref method,
                               const boost::string_ref body, std::chrono::milliseconds timeout,
                               const http::http_response_info** ppresponse_info,
                               const http::fields_list& additional_params) {
    std::lock_guard<std::mutex> lock(m_mutex);
    if (ppresponse_info) *ppresponse_info = nullptr;
    m_response.wipe();
    m_response.clear();
    if (m_abort || body.size() > kMaxRequestBody) return false;
    if (!m_connected && !connect(timeout)) return false;

    std::string contentType;
    for (const auto& f : additional_params)
        if (f.first == "Content-Type") contentType = f.second;  // all other headers dropped

    const std::string bodyStr(body.data(), body.size());
    GatewayReply r = m_transport->call(std::string(method), std::string(uri), contentType,
                                       bodyStr, timeout);
    m_sent += body.size();
    if (r.status != 0) {
        if (r.bodyFd >= 0) ::close(r.bodyFd);
        m_connected = false;
        return false;
    }
    m_response.m_response_code = r.httpCode;
    m_response.m_mime_tipe = r.contentType;
    m_response.m_header_info.m_content_type = r.contentType;
    m_response.m_http_ver_hi = 1;
    m_response.m_http_ver_lo = 1;
    if (r.bodyFd >= 0) {
        const BodyStatus s = readBody(r.bodyFd, r.contentLength, m_limits, m_response.m_body, &m_abort);
        if (s != BodyStatus::kOk) {
            m_response.clear();
            m_connected = false;
            return false;
        }
        m_received += m_response.m_body.size();
    }
    if (ppresponse_info) *ppresponse_info = &m_response;
    return true;
}

bool GatewayHttpClient::invoke_get(const boost::string_ref uri, std::chrono::milliseconds timeout,
                                   const std::string& body,
                                   const http::http_response_info** ppresponse_info,
                                   const http::fields_list& additional_params) {
    return invoke(uri, "GET", body, timeout, ppresponse_info, additional_params);
}

bool GatewayHttpClient::invoke_post(const boost::string_ref uri, const std::string& body,
                                    std::chrono::milliseconds timeout,
                                    const http::http_response_info** ppresponse_info,
                                    const http::fields_list& additional_params) {
    return invoke(uri, "POST", body, timeout, ppresponse_info, additional_params);
}

}  // namespace moneroid
