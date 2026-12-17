package com.azblog.azblog_backend.security;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;

/**
 * Shared outbound SSRF guard rejecting non-HTTP(S) schemes and private, loopback,
 * link-local, multicast, CGNAT, ULA, or IPv4-mapped internal addresses.
 */
public final class OutboundUrlGuard {

    @FunctionalInterface
    public interface DnsResolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private OutboundUrlGuard() {
    }

    public static void validateUri(URI uri) throws IOException {
        if (!isSafePublicHost(uri, false)) {
            throw new IOException("Blocked outbound URL: " + uri);
        }
    }

    public static boolean isSafePublicHost(URI uri, boolean allowUnresolvable) {
        return isSafePublicHost(uri, allowUnresolvable, InetAddress::getAllByName);
    }

    public static boolean isSafePublicHost(URI uri, boolean allowUnresolvable, DnsResolver resolver) {
        if (uri == null) {
            return false;
        }
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null || host == null || host.isBlank()
                || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))) {
            return false;
        }
        if (isInternalHostname(host)) {
            return false;
        }
        try {
            InetAddress[] addresses = resolver.resolve(host);
            if (addresses == null || addresses.length == 0) {
                return allowUnresolvable;
            }
            for (InetAddress address : addresses) {
                if (isBlockedAddress(address)) {
                    return false;
                }
            }
            return true;
        } catch (UnknownHostException e) {
            return allowUnresolvable;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean isBlockedAddress(InetAddress addr) {
        if (addr == null
                || addr.isAnyLocalAddress()
                || addr.isLoopbackAddress()
                || addr.isSiteLocalAddress()
                || addr.isLinkLocalAddress()
                || addr.isMulticastAddress()) {
            return true;
        }
        byte[] bytes = addr.getAddress();
        if (bytes.length == 4) {
            return isBlockedIpv4(bytes[0] & 0xFF, bytes[1] & 0xFF, bytes[2] & 0xFF);
        }
        if (bytes.length == 16) {
            return isBlockedIpv6(bytes);
        }
        return true;
    }

    private static boolean isInternalHostname(String host) {
        String lower = host.trim().toLowerCase(Locale.ROOT);
        while (lower.endsWith(".")) {
            lower = lower.substring(0, lower.length() - 1);
        }
        return lower.isEmpty()
                || lower.equals("localhost")
                || lower.endsWith(".localhost")
                || lower.endsWith(".local")
                || lower.endsWith(".internal");
    }

    private static boolean isBlockedIpv4(int b0, int b1, int b2) {
        if (b0 == 0) {
            return true; // 0.0.0.0/8 ("this network")
        }
        if (b0 == 10) {
            return true; // 10.0.0.0/8 (RFC1918)
        }
        if (b0 == 100 && (b1 & 0xC0) == 64) {
            return true; // 100.64.0.0/10 (CGNAT / RFC6598)
        }
        if (b0 == 127) {
            return true; // 127.0.0.0/8 (loopback)
        }
        if (b0 == 169 && b1 == 254) {
            return true; // 169.254.0.0/16 (link-local & cloud metadata)
        }
        if (b0 == 172 && (b1 & 0xF0) == 16) {
            return true; // 172.16.0.0/12 (RFC1918)
        }
        if (b0 == 192 && b1 == 0 && b2 == 0) {
            return true; // 192.0.0.0/24 (IETF protocol assignments)
        }
        if (b0 == 192 && b1 == 168) {
            return true; // 192.168.0.0/16 (RFC1918)
        }
        if (b0 == 198 && (b1 == 18 || b1 == 19)) {
            return true; // 198.18.0.0/15 (benchmarking)
        }
        return (b0 & 0xE0) == 0xE0; // 224.0.0.0/4 multicast + 240.0.0.0/4 reserved/broadcast
    }

    private static boolean isBlockedIpv6(byte[] bytes) {
        int b0 = bytes[0] & 0xFF;
        int b1 = bytes[1] & 0xFF;

        if ((b0 & 0xFE) == 0xFC) {
            return true; // fc00::/7 (Unique Local Addresses)
        }
        if (b0 == 0xFE && (b1 & 0xC0) == 0x80) {
            return true; // fe80::/10 (link-local)
        }
        if (b0 == 0xFF) {
            return true; // ff00::/8 (multicast)
        }

        // ::ffff:0:0/96 (IPv4-mapped IPv6)
        if (isZeroRange(bytes, 0, 10) && (bytes[10] & 0xFF) == 0xFF && (bytes[11] & 0xFF) == 0xFF) {
            return isBlockedIpv4(bytes[12] & 0xFF, bytes[13] & 0xFF, bytes[14] & 0xFF);
        }

        // ::/96 (unspecified ::, loopback ::1, and deprecated IPv4-compatible ::w.x.y.z)
        if (isZeroRange(bytes, 0, 12)) {
            return true;
        }

        // 64:ff9b::/96 (NAT64 well-known prefix)
        if (b0 == 0x00 && b1 == 0x64 && (bytes[2] & 0xFF) == 0xFF && (bytes[3] & 0xFF) == 0x9B
                && isZeroRange(bytes, 4, 12)) {
            return isBlockedIpv4(bytes[12] & 0xFF, bytes[13] & 0xFF, bytes[14] & 0xFF);
        }

        // 2002::/16 (6to4 embedding IPv4 in bytes 2..5)
        if (b0 == 0x20 && b1 == 0x02) {
            return isBlockedIpv4(bytes[2] & 0xFF, bytes[3] & 0xFF, bytes[4] & 0xFF);
        }

        return false;
    }

    private static boolean isZeroRange(byte[] bytes, int startInclusive, int endExclusive) {
        for (int i = startInclusive; i < endExclusive; i++) {
            if (bytes[i] != 0) {
                return false;
            }
        }
        return true;
    }
}
