package io.sitepulse.connector.health;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.camunda.connector.api.document.Document;
import io.camunda.connector.api.document.DocumentCreationRequest;
import io.camunda.connector.api.document.DocumentReference;
import io.camunda.connector.api.outbound.JobContext;
import io.camunda.connector.api.outbound.OutboundConnectorContext;
import io.sitepulse.connector.health.model.HealthCheckRequest;
import io.sitepulse.connector.health.model.HealthCheckResponse;
import io.sitepulse.connector.health.model.HealthStatus;
import io.sitepulse.connector.health.security.UrlSecurityValidator;
import io.sitepulse.connector.health.service.WebsiteHealthService;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WebsiteHealthConnectorTest {

    private MockWebServer mockWebServer;
    private WebsiteHealthConnectorFunction connectorFunction;

    @BeforeEach
    void setUp() throws IOException {
        mockWebServer = new MockWebServer();
        mockWebServer.start();

        // Allow localhost in unit tests so MockWebServer can be reached
        WebsiteHealthService testService = new WebsiteHealthService(new UrlSecurityValidator(true));
        connectorFunction = new WebsiteHealthConnectorFunction(testService);
    }

    @AfterEach
    void tearDown() throws IOException {
        mockWebServer.shutdown();
    }

    /**
     * Lightweight test stub for OutboundConnectorContext (zero external mocking libraries required).
     */
    private OutboundConnectorContext contextWith(HealthCheckRequest request) {
        return new OutboundConnectorContext() {
            @Override
            public Document resolve(DocumentReference reference) {
                return null;
            }

            @Override
            public Document create(DocumentCreationRequest request) {
                return null;
            }

            @Override
            public <T> T bindVariables(Class<T> cls) {
                return cls.cast(request);
            }

            @Override
            public JobContext getJobContext() {
                return null;
            }
        };
    }

    @Test
    @DisplayName("1. Returns HEALTHY when website responds with 200 OK within latency threshold")
    void shouldReturnHealthyForFast200Response() {
        mockWebServer.enqueue(new MockResponse().setResponseCode(200).setBody("OK"));

        String url = mockWebServer.url("/home").toString();
        var context = contextWith(new HealthCheckRequest(url, "GET", 5, 3000L, 14, null, true));

        HealthCheckResponse response = (HealthCheckResponse) connectorFunction.execute(context);

        assertEquals(HealthStatus.HEALTHY, response.status());
        assertTrue(response.reachable());
        assertEquals(200, response.httpStatusCode());
        assertTrue(response.warnings().isEmpty());
        assertNull(response.errorMessage());
    }

    @Test
    @DisplayName("2. Supports lightweight HEAD HTTP requests")
    void shouldSupportHeadMethod() throws Exception {
        mockWebServer.enqueue(new MockResponse().setResponseCode(200));

        String url = mockWebServer.url("/ping").toString();
        var context = contextWith(new HealthCheckRequest(url, "HEAD", 5, 3000L, 14, null, true));

        HealthCheckResponse response = (HealthCheckResponse) connectorFunction.execute(context);

        assertEquals(HealthStatus.HEALTHY, response.status());
        assertEquals("HEAD", mockWebServer.takeRequest().getMethod());
    }

    @Test
    @DisplayName("3. Returns DEGRADED with warning when response time exceeds threshold")
    void shouldReturnDegradedWhenResponseIsSlow() {
        mockWebServer.enqueue(
                new MockResponse()
                        .setResponseCode(200)
                        .setBody("Slow page")
                        .setBodyDelay(250, TimeUnit.MILLISECONDS)
        );

        String url = mockWebServer.url("/slow").toString();
        var context = contextWith(new HealthCheckRequest(url, "GET", 5, 100L, 14, null, true));

        HealthCheckResponse response = (HealthCheckResponse) connectorFunction.execute(context);

        assertEquals(HealthStatus.DEGRADED, response.status());
        assertTrue(response.reachable());
        assertEquals(200, response.httpStatusCode());
        assertFalse(response.warnings().isEmpty());
        assertTrue(response.warnings().getFirst().contains("Slow response"));
    }

    @Test
    @DisplayName("4. Returns DOWN when website returns HTTP 500 error")
    void shouldReturnDownFor500ServerError() {
        mockWebServer.enqueue(new MockResponse().setResponseCode(500).setBody("Internal Server Error"));

        String url = mockWebServer.url("/error").toString();
        var context = contextWith(new HealthCheckRequest(url, "GET", 5, 3000L, 14, null, true));

        HealthCheckResponse response = (HealthCheckResponse) connectorFunction.execute(context);

        assertEquals(HealthStatus.DOWN, response.status());
        assertTrue(response.reachable());
        assertEquals(500, response.httpStatusCode());
        assertNotNull(response.errorMessage());
    }

    @Test
    @DisplayName("5. Honors custom expected HTTP status codes list")
    void shouldHonorCustomExpectedStatusCodes() {
        mockWebServer.enqueue(new MockResponse().setResponseCode(202));

        String url = mockWebServer.url("/accepted").toString();
        var context = contextWith(new HealthCheckRequest(url, "GET", 5, 3000L, 14, List.of(200, 202), true));

        HealthCheckResponse response = (HealthCheckResponse) connectorFunction.execute(context);

        assertEquals(HealthStatus.HEALTHY, response.status());
        assertEquals(202, response.httpStatusCode());
    }

    @Test
    @DisplayName("6. Returns DOWN cleanly when website times out")
    void shouldReturnDownOnTimeout() {
        mockWebServer.enqueue(
                new MockResponse()
                        .setResponseCode(200)
                        .setHeadersDelay(2, TimeUnit.SECONDS)
        );

        String url = mockWebServer.url("/hang").toString();
        var context = contextWith(new HealthCheckRequest(url, "GET", 1, 3000L, 14, null, true));

        HealthCheckResponse response = (HealthCheckResponse) connectorFunction.execute(context);

        assertEquals(HealthStatus.DOWN, response.status());
        assertFalse(response.reachable());
        assertTrue(response.errorMessage().contains("timed out"));
    }

    @Test
    @DisplayName("7. Production SSRF security blocks localhost, private LAN IPs, cloud metadata, and file URIs")
    void shouldBlockPrivateAndMaliciousUrlsInProductionMode() {
        WebsiteHealthConnectorFunction prodConnector = new WebsiteHealthConnectorFunction();

        List<String> blockedUrls = List.of(
                "http://localhost:8080/health",
                "http://127.0.0.1:9090",
                "http://192.168.1.1",
                "http://10.0.0.1",
                "http://169.254.169.254",
                "file:///etc/passwd",
                "ftp://files.example.org"
        );

        for (String badUrl : blockedUrls) {
            var context = contextWith(new HealthCheckRequest(badUrl, "GET", 5, 3000L, 14, null, true));

            HealthCheckResponse response = (HealthCheckResponse) prodConnector.execute(context);

            assertEquals(HealthStatus.INVALID_URL, response.status(), "Expected INVALID_URL for: " + badUrl);
            assertFalse(response.reachable());
            assertNotNull(response.errorMessage());
        }
    }
}
