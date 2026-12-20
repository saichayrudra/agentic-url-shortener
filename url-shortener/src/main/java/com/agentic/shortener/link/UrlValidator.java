package com.agentic.shortener.link;

import com.agentic.shortener.config.ShortenerProperties;
import java.net.IDN;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Validates destination URLs. Blocks schemes other than http(s), embedded credentials and
 * (by default) hosts that are loopback, private, link-local or otherwise internal, so the
 * shortener cannot be used to bounce users or scanners into internal networks.
 *
 * <p>Only literal IP addresses and well-known internal names are checked; no DNS lookup is
 * done on the request path (see docs/RISKS.md for the trade-off).
 */
@Component
public class UrlValidator {

    private static final Pattern IPV4 = Pattern.compile("^\\d{1,3}(\\.\\d{1,3}){3}$");

    private final ShortenerProperties properties;

    public UrlValidator(ShortenerProperties properties) {
        this.properties = properties;
    }

    /** Returns the normalized URL or throws {@link InvalidUrlException}. */
    public String validate(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new InvalidUrlException("url is required");
        }
        String candidate = raw.strip();
        if (candidate.length() > properties.maxUrlLength()) {
            throw new InvalidUrlException("url is longer than " + properties.maxUrlLength() + " characters");
        }
        URI uri;
        try {
            uri = new URI(candidate);
        } catch (URISyntaxException e) {
            throw new InvalidUrlException("url is not well formed");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            throw new InvalidUrlException("only http and https urls are allowed");
        }
        if (uri.getRawUserInfo() != null) {
            throw new InvalidUrlException("urls with embedded credentials are not allowed");
        }
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new InvalidUrlException("url must have a host");
        }
        if (properties.blockPrivateHosts() && isInternalHost(host)) {
            throw new InvalidUrlException("urls that point to internal or private hosts are not allowed");
        }
        return candidate;
    }

    static boolean isInternalHost(String rawHost) {
        String host = rawHost.toLowerCase(Locale.ROOT);
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        if (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        if (host.equals("localhost") || host.endsWith(".localhost") || host.endsWith(".local")
                || host.endsWith(".internal") || host.equals("metadata.google.internal")) {
            return true;
        }
        boolean literalIp = IPV4.matcher(host).matches() || host.contains(":");
        if (!literalIp) {
            // Only reject decimal/hex-encoded IPv4 tricks such as "2130706433" or "0x7f000001".
            return host.matches("^(0x[0-9a-f]+|\\d+)$");
        }
        try {
            InetAddress address = InetAddress.getByName(IDN.toASCII(host));
            return address.isLoopbackAddress() || address.isAnyLocalAddress() || address.isLinkLocalAddress()
                    || address.isSiteLocalAddress() || address.isMulticastAddress() || isUniqueLocalV6(address)
                    || isCarrierGradeNat(address);
        } catch (UnknownHostException e) {
            return true;
        }
    }

    private static boolean isUniqueLocalV6(InetAddress address) {
        byte[] b = address.getAddress();
        return b.length == 16 && (b[0] & 0xfe) == 0xfc;
    }

    private static boolean isCarrierGradeNat(InetAddress address) {
        byte[] b = address.getAddress();
        return b.length == 4 && (b[0] & 0xff) == 100 && (b[1] & 0xc0) == 64;
    }
}
