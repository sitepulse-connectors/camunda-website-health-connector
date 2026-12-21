package io.sitepulse.connector.health;

import io.camunda.connector.api.annotation.OutboundConnector;
import io.camunda.connector.api.outbound.OutboundConnectorContext;
import io.camunda.connector.api.outbound.OutboundConnectorFunction;
import io.camunda.connector.generator.java.annotation.ElementTemplate;
import io.camunda.connector.generator.java.annotation.ElementTemplate.PropertyGroup;
import io.sitepulse.connector.health.model.HealthCheckRequest;
import io.sitepulse.connector.health.model.HealthCheckResponse;
import io.sitepulse.connector.health.service.WebsiteHealthService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Main Camunda 8 Outbound Connector entrypoint.
 * Automatically binds BPMN task properties to HealthCheckRequest, validates inputs,
 * runs the website uptime/latency/SSL check, and returns HealthCheckResponse to Zeebe.
 */
@OutboundConnector(
        name = "Website Uptime & SSL Health Checker",
        inputVariables = {
                "url",
                "httpMethod",
                "timeoutSeconds",
                "maxResponseTimeMs",
                "sslWarningDays",
                "expectedStatusCodes",
                "followRedirects"
        },
        type = WebsiteHealthConnectorFunction.CONNECTOR_TYPE
)
@ElementTemplate(
        id = "io.sitepulse.connector.health.WebsiteHealthConnector.v1",
        name = "Website Uptime & SSL Health Checker",
        version = 1,
        description = "Checks website availability, response time latency, and HTTPS SSL certificate expiry.",
        documentationRef = "https://github.com",
        propertyGroups = {
                @PropertyGroup(id = "target", label = "Target Website"),
                @PropertyGroup(id = "thresholds", label = "Performance & Status Thresholds"),
                @PropertyGroup(id = "ssl", label = "SSL Certificate Monitoring")
        },
        inputDataClass = HealthCheckRequest.class
)
public class WebsiteHealthConnectorFunction implements OutboundConnectorFunction {

    public static final String CONNECTOR_TYPE = "io.sitepulse:website-health:1";

    private static final Logger LOGGER = LoggerFactory.getLogger(WebsiteHealthConnectorFunction.class);

    private final WebsiteHealthService healthService;

    /**
     * Default no-arg constructor required by Java ServiceLoader and Camunda Connector Runtime.
     */
    public WebsiteHealthConnectorFunction() {
        this(new WebsiteHealthService());
    }

    /**
     * Package-private constructor for injecting a test-configured WebsiteHealthService in unit tests.
     */
    WebsiteHealthConnectorFunction(WebsiteHealthService healthService) {
        this.healthService = healthService;
    }

    @Override
    public Object execute(OutboundConnectorContext context) {
        // Binds BPMN variables into HealthCheckRequest and runs Jakarta Bean Validation (@NotBlank, @Min, @Max)
        HealthCheckRequest request = context.bindVariables(HealthCheckRequest.class);

        LOGGER.info("Executing website health check for URL: {}", request.url());
        HealthCheckResponse response = healthService.checkHealth(request);
        LOGGER.info(
                "Health check completed for {} -> status={}, httpCode={}, latencyMs={}",
                response.checkedUrl(),
                response.status(),
                response.httpStatusCode(),
                response.responseTimeMs()
        );

        return response;
    }
}
