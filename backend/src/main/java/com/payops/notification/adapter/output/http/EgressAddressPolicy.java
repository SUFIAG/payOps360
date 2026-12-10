package com.payops.notification.adapter.output.http;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;

/**
 * Deny-list for outbound webhook destinations (SSRF guard).
 * <p>
 * Blocks every address range that is not globally routable on the public internet,
 * following the IANA IPv4 and IPv6 special-purpose registries. IPv6 addresses that embed
 * an IPv4 address (IPv4-mapped, IPv4-compatible, NAT64, 6to4) are checked against the
 * IPv4 list too, so {@code ::ffff:127.0.0.1} or {@code 64:ff9b::a9fe:a9fe} cannot slip through.
 */
final class EgressAddressPolicy {

    private record Cidr(byte[] network, int prefix) {

        static Cidr of(String address, int prefix) {
            try {
                return new Cidr(InetAddress.getByName(address).getAddress(), prefix);
            } catch (UnknownHostException e) {
                throw new IllegalArgumentException(address, e);
            }
        }

        boolean contains(byte[] candidate) {
            if (candidate.length != network.length) {
                return false;
            }
            int fullBytes = prefix / 8;
            for (int i = 0; i < fullBytes; i++) {
                if (candidate[i] != network[i]) {
                    return false;
                }
            }
            int remainingBits = prefix % 8;
            if (remainingBits == 0) {
                return true;
            }
            int mask = (0xFF << (8 - remainingBits)) & 0xFF;
            return (candidate[fullBytes] & mask) == (network[fullBytes] & mask);
        }
    }

    private static final List<Cidr> IPV4_DENY = List.of(
            Cidr.of("0.0.0.0", 8),          // "this network", includes 0.0.0.0
            Cidr.of("10.0.0.0", 8),         // private
            Cidr.of("100.64.0.0", 10),      // carrier-grade NAT (RFC 6598)
            Cidr.of("127.0.0.0", 8),        // loopback
            Cidr.of("169.254.0.0", 16),     // link-local, cloud metadata (169.254.169.254)
            Cidr.of("172.16.0.0", 12),      // private
            Cidr.of("192.0.0.0", 24),       // IETF protocol assignments
            Cidr.of("192.0.2.0", 24),       // TEST-NET-1
            Cidr.of("192.88.99.0", 24),     // 6to4 relay anycast (deprecated)
            Cidr.of("192.168.0.0", 16),     // private
            Cidr.of("198.18.0.0", 15),      // benchmarking
            Cidr.of("198.51.100.0", 24),    // TEST-NET-2
            Cidr.of("203.0.113.0", 24),     // TEST-NET-3
            Cidr.of("224.0.0.0", 4),        // multicast
            Cidr.of("240.0.0.0", 4));       // reserved, includes 255.255.255.255

    private static final List<Cidr> IPV6_DENY = List.of(
            Cidr.of("::", 128),             // unspecified
            Cidr.of("::1", 128),            // loopback
            Cidr.of("100::", 64),           // discard-only
            Cidr.of("2001::", 23),          // IETF protocol assignments, includes Teredo 2001::/32
            Cidr.of("2001:db8::", 32),      // documentation
            Cidr.of("3fff::", 20),          // documentation (RFC 9637)
            Cidr.of("5f00::", 16),          // segment routing SIDs
            Cidr.of("fc00::", 7),           // unique local (ULA)
            Cidr.of("fe80::", 10),          // link-local
            Cidr.of("fec0::", 10),          // site-local (deprecated)
            Cidr.of("ff00::", 8));          // multicast

    private static final Cidr IPV4_MAPPED = Cidr.of("::ffff:0:0", 96);
    private static final Cidr IPV4_COMPATIBLE = Cidr.of("::", 96);
    private static final Cidr NAT64 = Cidr.of("64:ff9b::", 96);
    private static final Cidr NAT64_LOCAL = Cidr.of("64:ff9b:1::", 48);
    private static final Cidr SIX_TO_FOUR = Cidr.of("2002::", 16);

    private EgressAddressPolicy() {
    }

    /** True when a webhook must not connect to {@code address}. */
    static boolean isForbidden(InetAddress address) {
        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address) {
            return matches(IPV4_DENY, bytes);
        }
        if (address instanceof Inet6Address) {
            if (matches(IPV6_DENY, bytes) || NAT64_LOCAL.contains(bytes)) {
                return true;
            }
            if (IPV4_MAPPED.contains(bytes) || IPV4_COMPATIBLE.contains(bytes) || NAT64.contains(bytes)) {
                return matches(IPV4_DENY, slice(bytes, 12));
            }
            if (SIX_TO_FOUR.contains(bytes)) {
                return matches(IPV4_DENY, slice(bytes, 2));
            }
            return false;
        }
        return true;
    }

    private static boolean matches(List<Cidr> ranges, byte[] bytes) {
        for (Cidr range : ranges) {
            if (range.contains(bytes)) {
                return true;
            }
        }
        return false;
    }

    private static byte[] slice(byte[] bytes, int from) {
        byte[] ipv4 = new byte[4];
        System.arraycopy(bytes, from, ipv4, 0, 4);
        return ipv4;
    }
}
