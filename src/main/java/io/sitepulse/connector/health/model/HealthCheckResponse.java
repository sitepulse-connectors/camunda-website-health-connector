package io.sitepulse.connector.health.model;

import java.time.Instant;
import java.util.List;

/**
 * Structured output returned to Camunda Zeebe process variables.
 * Every field is cleanly named so BPMN developers can write expressions like:
 *   = result.status == "HEALTHY"
 *   = result.sslDaysRemaining < 7
 */
public record HealthCheckResponse(
        String checkedUrl,
        HealthStatus status,
        boolean reachable,
        int httpStatusCode,
        long responseTimeMs,
        boolean sslChecked,
        boolean sslValid,
        long sslDaysRemaining,
        String sslExpiryDate,
        String sslIssuer,
        List<String> warnings,
        String errorMessage,
        String checkedAtUtc
) {

    /**
     * Factory helper used when a URL fails format or SSRF security checks before making a network call.
     */
    public static HealthCheckResponse invalidUrl(String url, String reason) {
        return new HealthCheckResponse(
                url,
                HealthStatus.INVALID_URL,
                false,
                0,
                0L,
                false,
                false,
                0L,
                null,
                null,
                List.of(),
                reason,
                Instant.now().toString()
        );
    }
}
