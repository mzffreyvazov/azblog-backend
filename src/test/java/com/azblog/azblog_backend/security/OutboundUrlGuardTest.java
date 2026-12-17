package com.azblog.azblog_backend.security;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;

class OutboundUrlGuardTest {

    @Test
    void blocksPrivateLoopbackLinkLocalCgnatMulticastAndUlaAddresses() throws Exception {
        String[] blockedIps = {
                "0.0.0.0",
                "10.0.0.1",
                "100.64.0.1",
                "100.127.255.254",
                "127.0.0.1",
                "169.254.169.254",
                "172.16.0.1",
                "172.31.255.254",
                "192.0.0.1",
                "192.168.1.10",
                "198.18.0.1",
                "224.0.0.1",
                "255.255.255.255",
                "::",
                "::1",
                "fc00::1",
                "fd12:3456::1",
                "fe80::1",
                "ff02::1",
                "::ffff:127.0.0.1",
                "::ffff:10.0.0.1",
                "::ffff:169.254.169.254",
                "::ffff:100.64.0.1"
        };

        for (String ip : blockedIps) {
            InetAddress addr = InetAddress.getByName(ip);
            assertThat(OutboundUrlGuard.isBlockedAddress(addr))
                    .as("Expected %s to be blocked", ip)
                    .isTrue();
        }
    }

    @Test
    void allowsPublicIpv4AndIpv6Addresses() throws Exception {
        String[] publicIps = {
                "93.184.216.34",
                "1.1.1.1",
                "100.63.255.254",
                "100.128.0.1",
                "172.15.255.254",
                "172.32.0.1",
                "2606:2800:220:1:248:1893:25c8:1946"
        };

        for (String ip : publicIps) {
            InetAddress addr = InetAddress.getByName(ip);
            assertThat(OutboundUrlGuard.isBlockedAddress(addr))
                    .as("Expected %s to be allowed", ip)
                    .isFalse();
        }
    }

    @Test
    void validatesSchemesInternalHostnamesAndDnsResolution() throws Exception {
        OutboundUrlGuard.DnsResolver publicDns = host -> new InetAddress[]{InetAddress.getByName("93.184.216.34")};
        OutboundUrlGuard.DnsResolver internalDns = host -> new InetAddress[]{InetAddress.getByName("10.0.0.5")};

        assertThat(OutboundUrlGuard.isSafePublicHost(URI.create("https://example.com/post"), false, publicDns)).isTrue();
        assertThat(OutboundUrlGuard.isSafePublicHost(URI.create("http://example.com/post"), false, publicDns)).isTrue();

        assertThat(OutboundUrlGuard.isSafePublicHost(URI.create("file:///etc/passwd"), false, publicDns)).isFalse();
        assertThat(OutboundUrlGuard.isSafePublicHost(URI.create("ftp://example.com/a"), false, publicDns)).isFalse();
        assertThat(OutboundUrlGuard.isSafePublicHost(URI.create("javascript:alert(1)"), false, publicDns)).isFalse();
        assertThat(OutboundUrlGuard.isSafePublicHost(URI.create("http://localhost/admin"), false, publicDns)).isFalse();
        assertThat(OutboundUrlGuard.isSafePublicHost(URI.create("http://postgres.internal:5432/"), false, publicDns)).isFalse();
        assertThat(OutboundUrlGuard.isSafePublicHost(URI.create("https://rebind.example/"), false, internalDns)).isFalse();
    }
}
