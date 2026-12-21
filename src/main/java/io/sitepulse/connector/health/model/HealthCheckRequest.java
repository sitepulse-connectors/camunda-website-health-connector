package io.sitepulse.connector.health.model;

import io.camunda.connector.generator.java.annotation.TemplateProperty;
import io.camunda.connector.generator.dsl.Property.FeelMode;
import io.camunda.connector.generator.java.annotation.TemplateProperty.DropdownPropertyChoice;
import io.camunda.connector.generator.java.annotation.TemplateProperty.PropertyType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import java.util.List;

/**
 * Input configuration entered by the user in Camunda Modeler.
 * Uses Java 21 'record' for clean immutability and zero boilerplate.
 */
public record HealthCheckRequest(

        // @NotBlank ensures Camunda's validation engine rejects empty URLs automatically
        @NotBlank(message = "Target website URL must not be blank")
        @TemplateProperty(
                id = "url",
                label = "Website URL",
                group = "target",
                description = "Full public HTTP or HTTPS URL to check (e.g., https://example.com)",
                feel = FeelMode.optional
        )
        String url,

        // Dropdown in Camunda Modeler letting the user pick GET (full page) or HEAD (headers only)
        @TemplateProperty(
                id = "httpMethod",
                label = "HTTP Method",
                group = "target",
                type = PropertyType.Dropdown,
                defaultValue = "GET",
                description = "GET fetches the page; HEAD checks headers only for faster lightweight pings.",
                choices = {
                        @DropdownPropertyChoice(label = "GET", value = "GET"),
                        @DropdownPropertyChoice(label = "HEAD", value = "HEAD")
                }
        )
        String httpMethod,

        // @Min and @Max prevent users from setting 0s or 10-minute hangs
        @Min(value = 1, message = "Timeout must be at least 1 second")
        @Max(value = 60, message = "Timeout cannot exceed 60 seconds")
        @TemplateProperty(
                id = "timeoutSeconds",
                label = "Timeout (Seconds)",
                group = "thresholds",
                defaultValue = "10",
                optional = true,
                description = "Maximum wait time in seconds before marking the website as DOWN (1-60s)."
        )
        Integer timeoutSeconds,

        // Speed threshold: if a site takes longer than this, we flag it as DEGRADED
        @Min(value = 100, message = "Max response threshold must be at least 100 ms")
        @TemplateProperty(
                id = "maxResponseTimeMs",
                label = "Slow Response Threshold (ms)",
                group = "thresholds",
                defaultValue = "3000",
                optional = true,
                description = "If the site loads slower than this (in milliseconds), status becomes DEGRADED."
        )
        Long maxResponseTimeMs,

        // SSL warning threshold: warns before the HTTPS security certificate expires
        @Min(value = 1, message = "SSL warning days must be at least 1")
        @TemplateProperty(
                id = "sslWarningDays",
                label = "SSL Expiry Warning (Days)",
                group = "ssl",
                defaultValue = "14",
                optional = true,
                description = "Mark status as DEGRADED if the HTTPS SSL certificate expires within this many days."
        )
        Integer sslWarningDays,

        // Optional list of valid status codes (e.g., [200, 201]); defaults to any 200-399 code
        @TemplateProperty(
                id = "expectedStatusCodes",
                label = "Expected HTTP Status Codes",
                group = "thresholds",
                optional = true,
                description = "Optional FEEL list of valid HTTP codes (e.g., =[200, 201, 204]). Defaults to any 2xx/3xx."
        )
        List<Integer> expectedStatusCodes,

        // Controls whether 301/302 redirects are followed automatically
        @TemplateProperty(
                id = "followRedirects",
                label = "Follow Redirects",
                group = "target",
                type = PropertyType.Boolean,
                defaultValue = "true",
                optional = true,
                description = "Automatically follow HTTP 301/302 redirects to the final destination."
        )
        Boolean followRedirects
) {

    // Helper methods below apply safe defaults whenever optional fields are left blank in Modeler

    public String resolvedMethod() {
        return (httpMethod == null || httpMethod.isBlank()) ? "GET" : httpMethod.trim().toUpperCase();
    }

    public int resolvedTimeoutSeconds() {
        return (timeoutSeconds == null || timeoutSeconds < 1) ? 10 : Math.min(timeoutSeconds, 60);
    }

    public long resolvedMaxResponseTimeMs() {
        return (maxResponseTimeMs == null || maxResponseTimeMs < 100) ? 3000L : maxResponseTimeMs;
    }

    public int resolvedSslWarningDays() {
        return (sslWarningDays == null || sslWarningDays < 1) ? 14 : sslWarningDays;
    }

    public boolean resolvedFollowRedirects() {
        return followRedirects == null || followRedirects;
    }
}
