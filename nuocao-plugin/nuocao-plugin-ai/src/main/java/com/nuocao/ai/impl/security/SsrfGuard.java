package com.nuocao.ai.impl.security;

import com.nuocao.ai.core.error.AiErrorCode;
import com.nuocao.ai.core.error.AiException;
import org.noear.solon.annotation.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetAddress;
import java.net.URI;
import java.util.List;
import java.util.regex.Pattern;

/**
 * SSRF 防护：BYOK 的 base_url 是用户填的，等于把「服务器请求任意地址」交出去。
 * <p>
 * 五条缺一不可（见 06 §13.2）：
 * 1. 只允许 https（私有化内网可配 allow-http）
 * 2. host 白名单（可空 = 不限制）
 * 3. 解析后校验 IP：拒内网/保留地址
 * 4. 用解析出的 IP 建连（Host 头保留域名）—— 防 DNS rebinding
 * 5. 禁止跟随 30x，禁止 file:// gopher://
 * <p>
 * 这里做 1~3 与 5 的校验；第 4 条由 HTTP 客户端实现（见 AnthropicLlmClient 的构造）。
 */
@Component
public class SsrfGuard {

    private static final Logger log = LoggerFactory.getLogger(SsrfGuard.class);

    /** 禁止的 IP 段（RFC1918 + 回环 + 链路本地 + 云元数据） */
    private static final List<Pattern> BLOCKED_IPV4 = List.of(
            Pattern.compile("^127\\..*"),
            Pattern.compile("^10\\..*"),
            Pattern.compile("^172\\.(1[6-9]|2\\d|3[01])\\..*"),
            Pattern.compile("^192\\.168\\..*"),
            Pattern.compile("^169\\.254\\..*"),      // 云元数据 169.254.169.254
            Pattern.compile("^0\\..*"),
            Pattern.compile("^224\\..*"),
            Pattern.compile("^240\\..*")
    );

    private static final List<Pattern> BLOCKED_IPV6 = List.of(
            Pattern.compile("^(::1|0:0:0:0:0:0:0:1)$"),
            Pattern.compile("^f[cd][0-9a-f]{2}:.*"),   // fc00::/7 唯一本地
            Pattern.compile("^fe80:.*")                // 链路本地
    );

    /**
     * 校验 base_url；不通过抛 AiException(E4006)。
     *
     * @param allowHttp     私有化内网可放开
     * @param allowedHosts  空 = 不限制域名
     */
    public void validate(String baseUrl, boolean allowHttp, List<String> allowedHosts) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new AiException(AiErrorCode.BYOK_MISCONFIGURED, "地址为空");
        }
        URI uri;
        try {
            uri = URI.create(baseUrl.trim());
        } catch (Exception e) {
            throw new AiException(AiErrorCode.BYOK_MISCONFIGURED, "地址格式非法：" + baseUrl);
        }

        String scheme = uri.getScheme();
        if (scheme == null) {
            throw new AiException(AiErrorCode.BYOK_MISCONFIGURED, "缺少协议：" + baseUrl);
        }
        scheme = scheme.toLowerCase();
        // 1. 协议白名单
        if (!"https".equals(scheme) && !("http".equals(scheme) && allowHttp)) {
            throw new AiException(AiErrorCode.BYOK_MISCONFIGURED,
                    "只允许 https 地址" + (allowHttp ? " 或 http" : ""));
        }
        // 5. 禁止危险协议
        if ("file".equals(scheme) || "gopher".equals(scheme) || "ftp".equals(scheme)) {
            throw new AiException(AiErrorCode.BYOK_MISCONFIGURED, "不支持的协议：" + scheme);
        }

        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new AiException(AiErrorCode.BYOK_MISCONFIGURED, "缺少主机名");
        }

        // 2. 域名白名单
        if (allowedHosts != null && !allowedHosts.isEmpty()) {
            boolean matched = allowedHosts.stream()
                    .anyMatch(h -> host.equalsIgnoreCase(h) || host.toLowerCase().endsWith("." + h.toLowerCase()));
            if (!matched) {
                throw new AiException(AiErrorCode.BYOK_MISCONFIGURED,
                        "域名不在允许列表：" + host);
            }
        }

        // 3. 解析后校验 IP（防 169.254.169.254 之类）
        try {
            InetAddress[] addresses = InetAddress.getAllByName(host);
            if (addresses.length == 0) {
                throw new AiException(AiErrorCode.BYOK_MISCONFIGURED, "域名无法解析：" + host);
            }
            for (InetAddress addr : addresses) {
                if (isBlocked(addr)) {
                    throw new AiException(AiErrorCode.BYOK_MISCONFIGURED,
                            "不允许访问内网或保留地址：" + addr.getHostAddress());
                }
            }
        } catch (AiException e) {
            throw e;
        } catch (Exception e) {
            throw new AiException(AiErrorCode.BYOK_MISCONFIGURED,
                    "域名解析失败：" + host + "，" + e.getMessage());
        }
    }

    private boolean isBlocked(InetAddress addr) {
        if (addr.isLoopbackAddress() || addr.isLinkLocalAddress()
                || addr.isSiteLocalAddress() || addr.isAnyLocalAddress()
                || addr.isMulticastAddress()) {
            return true;
        }
        String ip = addr.getHostAddress();
        if (ip.contains(":")) {
            String lower = ip.toLowerCase();
            return BLOCKED_IPV6.stream().anyMatch(p -> p.matcher(lower).matches());
        }
        return BLOCKED_IPV4.stream().anyMatch(p -> p.matcher(ip).matches());
    }
}
