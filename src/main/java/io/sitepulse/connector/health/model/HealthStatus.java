package io.sitepulse.connector.health.model;

/**
 * Standardized website health outcomes for easy FEEL gateway routing in Camunda.
 * - HEALTHY: Website is reachable, returned an expected HTTP status, responded fast, and SSL is valid.
 * - DEGRADED: Website is reachable, but response time exceeded threshold or SSL expires soon.
 * - DOWN: Website returned an error status (e.g., 500/404), timed out, or could not be reached.
 * - INVALID_URL: The supplied URL was malformed or blocked by security rules (e.g., localhost/private IP).
 */
public enum HealthStatus {
    HEALTHY,
    DEGRADED,
    DOWN,
    INVALID_URL
}