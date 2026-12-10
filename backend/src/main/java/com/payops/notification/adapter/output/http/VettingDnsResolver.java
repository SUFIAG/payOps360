package com.payops.notification.adapter.output.http;

import org.apache.hc.client5.http.DnsResolver;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;

import java.net.InetAddress;
import java.net.UnknownHostException;

/**
 * DNS resolver used by the webhook HTTP client. It resolves the host once, refuses the
 * request when any resolved address is on the {@link EgressAddressPolicy} deny-list, and
 * hands exactly those vetted addresses to the connection operator. The socket therefore
 * connects to the IP that was checked: a DNS-rebinding attacker cannot swap in an internal
 * address between the check and the connect. TLS still verifies the certificate against
 * the original host name (SNI), so pinning does not weaken HTTPS.
 */
final class VettingDnsResolver implements DnsResolver {

    /** Raised when a host resolves to a forbidden address. */
    static final class ForbiddenDestinationException extends UnknownHostException {
        ForbiddenDestinationException(String host) {
            super("Target " + host + " resolves to a private, local or reserved address");
        }
    }

    private final DnsResolver delegate;

    VettingDnsResolver() {
        this(SystemDefaultDnsResolver.INSTANCE);
    }

    VettingDnsResolver(DnsResolver delegate) {
        this.delegate = delegate;
    }

    @Override
    public InetAddress[] resolve(String host) throws UnknownHostException {
        InetAddress[] addresses = delegate.resolve(host);
        if (addresses == null || addresses.length == 0) {
            throw new UnknownHostException(host);
        }
        // Refuse when ANY record is internal: otherwise the client could fall back to it.
        for (InetAddress address : addresses) {
            if (EgressAddressPolicy.isForbidden(address)) {
                throw new ForbiddenDestinationException(host);
            }
        }
        return addresses;
    }

    @Override
    public String resolveCanonicalHostname(String host) throws UnknownHostException {
        return delegate.resolveCanonicalHostname(host);
    }
}
