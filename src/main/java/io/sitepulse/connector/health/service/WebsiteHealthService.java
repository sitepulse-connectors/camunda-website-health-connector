package io.sitepulse.connector.health.service;

import io.sitepulse.connector.health.model.HealthCheckRequest;
import io.sitepulse.connector.health.model.HealthCheckResponse;
import io.sitepulse.connector.health.model.HealthStatus;
import io.sitepulse.connector.health.security.UrlSecurityValidator;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpClient.Redirect;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Core service that performs website reachability, HTTP latency measurement,
 * and HTTPS SSL/TLS certificate expiry inspection using standard Java 21 APIs.
 */
public class WebsiteHealthService {

    private static final Logger LOGGER = LoggerFactory.getLogger(WebsiteHealthService.class);
    private static final String USER_AGENT = "SitePulse-Camunda-HealthConnector/1.0";

    private final UrlSecurityValidator securityValidator;

    public WebsiteHealthService() {
        this(new UrlSecurityValidator());
    }

    public WebsiteHealthService(UrlSecurityValidator securityValidator) {
        this.securityValidator = securityValidator;
    }

    /**
     * Executes the website health check for the given request parameters.
     */
    public HealthCheckResponse checkHealth(HealthCheckRequest request) {
        String targetUrl = request.url() == null ? "" : request.url().trim();

        // 1. Security & syntax validation before any network activity
        Optional<String> validationError = securityValidator.validate(targetUrl);
        if (validationError.isPresent()) {
            LOGGER.warn("Blocked or invalid URL rejected: {} ({})", targetUrl, validationError.get());
            return HealthCheckResponse.invalidUrl(targetUrl, validationError.get());
        }

        URI uri = URI.create(targetUrl);
        int timeoutSec = request.resolvedTimeoutSeconds();
        Duration timeout = Duration.ofSeconds(timeoutSec);

        // 2. Build HttpClient honoring user's redirect & timeout preferences
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .followRedirects(request.resolvedFollowRedirects() ? Redirect.NORMAL : Redirect.NEVER)
                .build();

        HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                .uri(uri)
                .timeout(timeout)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "*/*");

        if ("HEAD".equals(request.resolvedMethod())) {
            reqBuilder.method("HEAD", HttpRequest.BodyPublishers.noBody());
        } else {
            reqBuilder.GET();
        }

        // 3. Execute HTTP request and measure round-trip latency
        long startNanos = System.nanoTime();
        int statusCode;
        try {
            HttpResponse<Void> response = client.send(reqBuilder.build(), HttpResponse.BodyHandlers.discarding());
            statusCode = response.statusCode();
        } catch (HttpTimeoutException e) {
            long elapsedMs = Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
            return new HealthCheckResponse(
                    targetUrl,
                    HealthStatus.DOWN,
                    false,
                    0,
                    elapsedMs,
                    false,
                    false,
                    0L,
                    null,
                    null,
                    List.of(),
                    "Request timed out after " + timeoutSec + " seconds.",
                    Instant.now().toString()
            );
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new HealthCheckResponse(
                    targetUrl,
                    HealthStatus.DOWN,
                    false,
                    0,
                    0L,
                    false,
                    false,
                    0L,
                    null,
                    null,
                    List.of(),
                    "Health check was interrupted.",
                    Instant.now().toString()
            );
        } catch (IOException e) {
            long elapsedMs = Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
            return new HealthCheckResponse(
                    targetUrl,
                    HealthStatus.DOWN,
                    false,
                    0,
                    elapsedMs,
                    false,
                    false,
                    0L,
                    null,
                    null,
                    List.of(),
                    "Connection failed: " + e.getMessage(),
                    Instant.now().toString()
            );
        }

        long responseTimeMs = Duration.ofNanos(System.nanoTime() - startNanos).toMillis();
        List<String> warnings = new ArrayList<>();

        // 4. Verify HTTP status code against expected codes (or default 200-399)
        boolean statusOk = isExpectedHttpStatus(statusCode, request.expectedStatusCodes());
        if (!statusOk) {
            return new HealthCheckResponse(
                    targetUrl,
                    HealthStatus.DOWN,
                    true,
                    statusCode,
                    responseTimeMs,
                    false,
                    false,
                    0L,
                    null,
                    null,
                    warnings,
                    "Unexpected HTTP status code received: " + statusCode,
                    Instant.now().toString()
            );
        }

        // 5. Check latency threshold
        if (responseTimeMs > request.resolvedMaxResponseTimeMs()) {
            warnings.add(
                    "Slow response: " + responseTimeMs + " ms exceeded threshold of "
                            + request.resolvedMaxResponseTimeMs() + " ms."
            );
        }

        // 6. Inspect SSL/TLS certificate if HTTPS
        boolean sslChecked = false;
        boolean sslValid = false;
        long sslDaysRemaining = 0L;
        String sslExpiryDate = null;
        String sslIssuer = null;

        if ("https".equalsIgnoreCase(uri.getScheme())) {
            sslChecked = true;
            SslDetails ssl = inspectSslCertificate(uri, timeoutSec * 1000);
            sslValid = ssl.valid();
            sslDaysRemaining = ssl.daysRemaining();
            sslExpiryDate = ssl.expiryDate();
            sslIssuer = ssl.issuer();

            if (!sslValid) {
                return new HealthCheckResponse(
                        targetUrl,
                        HealthStatus.DOWN,
                        true,
                        statusCode,
                        responseTimeMs,
                        true,
                        false,
                        sslDaysRemaining,
                        sslExpiryDate,
                        sslIssuer,
                        warnings,
                        ssl.error(),
                        Instant.now().toString()
                );
            }

            if (sslDaysRemaining <= request.resolvedSslWarningDays()) {
                warnings.add(
                        "SSL certificate expires soon (" + sslDaysRemaining + " days remaining, threshold is "
                                + request.resolvedSslWarningDays() + " days)."
                );
            }
        }

        HealthStatus finalStatus = warnings.isEmpty() ? HealthStatus.HEALTHY : HealthStatus.DEGRADED;

        return new HealthCheckResponse(
                targetUrl,
                finalStatus,
                true,
                statusCode,
                responseTimeMs,
                sslChecked,
                sslValid,
                sslDaysRemaining,
                sslExpiryDate,
                sslIssuer,
                List.copyOf(warnings),
                null,
                Instant.now().toString()
        );
    }

    private boolean isExpectedHttpStatus(int statusCode, List<Integer> expectedCodes) {
        if (expectedCodes != null && !expectedCodes.isEmpty()) {
            return expectedCodes.contains(statusCode);
        }
        return statusCode >= 200 && statusCode < 400;
    }

    /**
     * Opens a lightweight TLS handshake to read the server's X.509 certificate expiry and issuer.
     */
    private SslDetails inspectSslCertificate(URI uri, int timeoutMs) {
        String host = uri.getHost();
        int port = uri.getPort() == -1 ? 443 : uri.getPort();

        try {
            SSLSocketFactory factory = SSLContext.getDefault().getSocketFactory();
            try (SSLSocket socket = (SSLSocket) factory.createSocket(host, port)) {
                socket.setSoTimeout(timeoutMs);
                socket.startHandshake();

                SSLSession session = socket.getSession();
                Certificate[] certs = session.getPeerCertificates();
                if (certs.length > 0 && certs[0] instanceof X509Certificate x509) {
                    x509.checkValidity();
                    Instant expiry = x509.getNotAfter().toInstant();
                    long daysRemaining = ChronoUnit.DAYS.between(Instant.now(), expiry);
                    String issuer = extractCommonName(x509.getIssuerX500Principal().getName());
                    return new SslDetails(true, daysRemaining, expiry.toString(), issuer, null);
                }
                return new SslDetails(false, 0L, null, null, "No X.509 certificate presented by server.");
            }
        } catch (SSLPeerUnverifiedException e) {
            return new SslDetails(false, 0L, null, null, "SSL peer unverified: " + e.getMessage());
        } catch (Exception e) {
            return new SslDetails(false, 0L, null, null, "SSL certificate validation failed: " + e.getMessage());
        }
    }

    private String extractCommonName(String dn) {
        if (dn == null) {
            return "Unknown";
        }
        for (String part : dn.split(",")) {
            String trimmed = part.trim();
            if (trimmed.toUpperCase(Locale.ROOT).startsWith("CN=")) {
                return trimmed.substring(3);
            }
        }
        return dn;
    }

    private record SslDetails(
            boolean valid,
            long daysRemaining,
            String expiryDate,
            String issuer,
            String error
    ) {}
}
