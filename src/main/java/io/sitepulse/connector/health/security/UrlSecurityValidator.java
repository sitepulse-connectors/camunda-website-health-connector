package io.sitepulse.connector.health.security;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Optional;

/**
 * Validates target URLs before making outbound network calls.
 * Protects Camunda environments against SSRF (Server-Side Request Forgery)
 * by blocking non-HTTP schemes and private/internal network addresses.
 */
public class UrlSecurityValidator {

    private final boolean allowPrivateNetworks;

    /**
     * Default production constructor: strictly blocks localhost, private LAN IPs, and cloud metadata IPs.
     */
    public UrlSecurityValidator() {
        this(false);
    }

    /**
     * Parameterized constructor (used by unit tests with MockWebServer on localhost).
     */
    public UrlSecurityValidator(boolean allowPrivateNetworks) {
        this.allowPrivateNetworks = allowPrivateNetworks;
    }

    /**
     * Validates the supplied URL string.
     *
     * @param rawUrl The URL provided by the Camunda workflow
     * @return Optional.empty() if the URL is safe and valid, or Optional.of(reason) if blocked/invalid
     */
    public Optional<String> validate(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return Optional.of("URL must not be null or blank.");
        }

        URI uri;
        try {
            uri = new URI(rawUrl.trim());
        } catch (URISyntaxException e) {
            return Optional.of("Malformed URL syntax: " + e.getReason());
        }

        // 1. Only allow standard web protocols (http or https)
        String scheme = uri.getScheme();
        if (scheme == null) {
            return Optional.of("URL must start with http:// or https://");
        }
        String lowerScheme = scheme.toLowerCase(Locale.ROOT);
        if (!lowerScheme.equals("http") && !lowerScheme.equals("https")) {
            return Optional.of("Unsupported protocol '" + scheme + "'. Only HTTP and HTTPS are allowed.");
        }

        // 2. Ensure a valid hostname exists
        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            return Optional.of("URL must contain a valid domain name or host.");
        }

        // 3. Block internal/private network targets unless explicitly allowed (e.g., in local tests)
        if (!allowPrivateNetworks) {
            String lowerHost = host.toLowerCase(Locale.ROOT);
            if (lowerHost.equals("localhost") || lowerHost.endsWith(".local") || lowerHost.endsWith(".internal")) {
                return Optional.of("Access to local/internal hostnames is blocked for security: " + host);
            }

            try {
                InetAddress[] addresses = InetAddress.getAllByName(host);
                for (InetAddress address : addresses) {
                    if (isRestrictedAddress(address)) {
                        return Optional.of("Access to private, loopback, or link-local IP addresses is blocked for security.");
                    }
                }
            } catch (UnknownHostException e) {
                return Optional.of("Domain could not be resolved (DNS lookup failed): " + host);
            }
        }

        return Optional.empty();
    }

    /**
     * Checks whether a resolved IP address belongs to a loopback, private LAN, link-local (cloud metadata),
     * or multicast range.
     */
    private boolean isRestrictedAddress(InetAddress address) {
        return address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress();
    }
}
