package com.payops.notification.adapter.output.http;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetAddress;
import java.net.UnknownHostException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class EgressAddressPolicyTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "0.0.0.0", "0.1.2.3", "10.0.0.1", "100.64.0.1", "100.127.255.254", "127.0.0.1", "127.8.8.8",
            "169.254.169.254", "172.16.0.1", "172.31.255.255", "192.0.0.8", "192.0.2.1", "192.168.1.1",
            "198.18.0.1", "198.19.255.1", "198.51.100.7", "203.0.113.9", "224.0.0.1", "239.255.255.250",
            "240.0.0.1", "255.255.255.255",
            "::", "::1", "fc00::1", "fd12:3456::1", "fe80::1", "fec0::1", "ff02::1", "2001:db8::1",
            "2001:0:4136:e378::1", "100::1",
            "::ffff:127.0.0.1", "::ffff:169.254.169.254", "::127.0.0.1", "64:ff9b::a9fe:a9fe",
            "64:ff9b:1::1", "2002:7f00:0001::1", "2002:0a00:0001::1"})
    void blocksNonPublicAddresses(String address) throws UnknownHostException {
        assertThat(EgressAddressPolicy.isForbidden(InetAddress.getByName(address))).as(address).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"8.8.8.8", "1.1.1.1", "100.63.255.255", "100.128.0.1", "172.32.0.1",
            "198.20.0.1", "2606:4700:4700::1111", "2a00:1450:4001::200e", "::ffff:8.8.8.8",
            "64:ff9b::808:808", "2002:0808:0808::1"})
    void allowsPublicAddresses(String address) throws UnknownHostException {
        assertThat(EgressAddressPolicy.isForbidden(InetAddress.getByName(address))).as(address).isFalse();
    }

    @Test
    void resolverRefusesWhenAnyRecordIsInternal() throws UnknownHostException {
        InetAddress publicIp = InetAddress.getByName("8.8.8.8");
        InetAddress metadata = InetAddress.getByName("169.254.169.254");
        VettingDnsResolver resolver = new VettingDnsResolver(new FixedResolver(publicIp, metadata));

        assertThatThrownBy(() -> resolver.resolve("rebind.example"))
                .isInstanceOf(VettingDnsResolver.ForbiddenDestinationException.class);
    }

    @Test
    void resolverReturnsTheVettedAddressesForTheConnection() throws UnknownHostException {
        InetAddress publicIp = InetAddress.getByName("8.8.8.8");
        VettingDnsResolver resolver = new VettingDnsResolver(new FixedResolver(publicIp));

        assertThat(resolver.resolve("hooks.example")).containsExactly(publicIp);
    }

    @Test
    void clientConnectsOnlyThroughTheVettingResolver() {
        // A DNS-rebinding host: the resolver answers with loopback. The request must fail
        // before any socket opens, with the forbidden-destination error.
        VettingDnsResolver resolver = new VettingDnsResolver(new FixedResolver(InetAddress.getLoopbackAddress()));
        try (var client = HttpChannelTransport.httpClient(resolver, java.time.Duration.ofSeconds(2),
                java.time.Duration.ofSeconds(2))) {
            var request = new org.apache.hc.client5.http.classic.methods.HttpPost("https://rebind.example/hook");
            assertThatThrownBy(() -> client.execute(request, response -> null))
                    .isInstanceOf(VettingDnsResolver.ForbiddenDestinationException.class);
        } catch (java.io.IOException e) {
            throw new AssertionError(e);
        }
    }

    private record FixedResolver(InetAddress... addresses) implements org.apache.hc.client5.http.DnsResolver {
        @Override
        public InetAddress[] resolve(String host) {
            return addresses;
        }

        @Override
        public String resolveCanonicalHostname(String host) {
            return host;
        }
    }
}
