# Website Uptime & SSL Health Checker Connector

[![License](https://shields.io)](LICENSE.md)
[![Camunda 8](https://shields.io)](https://camunda.com)
[![Java](https://shields.io)](https://openjdk.org)

An **Outbound Connector for Camunda 8** that verifies whether public websites or HTTP/HTTPS endpoints are reachable, measures round-trip response latency, and inspects HTTPS SSL/TLS certificate expiration before workflows execute downstream tasks or notify end-users.

Developed and maintained by **SitePulse Labs**.

---

## Contents

- [Features](#features)
- [Versions and Compatibility](#versions-and-compatibility)
- [Element Template Properties](#element-template-properties)
- [Output Payload & Gateway Routing](#output-payload--gateway-routing)
- [Workflow Integration Patterns](#workflow-integration-patterns)
- [Build and Installation](#build-and-installation)
- [Testing](#testing)
- [Security Considerations](#security-considerations)
- [Support and License](#support-and-license)

---

## Features

- **Reachability & HTTP Status Checks:** Executes configurable `GET` or lightweight `HEAD` requests and validates responses against expected HTTP status codes (defaults to `200–399`).
- **Response Latency Monitoring:** Measures exact round-trip response time in milliseconds and flags slow endpoints as `DEGRADED` when exceeding your threshold.
- **SSL/TLS Certificate Expiry Inspection:** Performs a TLS handshake on `https://` URLs to report certificate validity, remaining days until expiry, expiration timestamp (UTC), and Certificate Authority issuer.
- **Anti-SSRF Security Guardrails:** Enforces `http://` and `https://` schemes only and blocks loopback (`localhost`, `127.0.0.1`), private LAN (`10.x.x.x`, `172.16–31.x.x`, `192.168.x.x`), and cloud link-local metadata (`169.254.x.x`) addresses.
- **Zero External Dependencies:** Built purely on standard Java 21 `HttpClient` and `SSLContext`—no paid APIs or third-party subscriptions required.

---

## Versions and Compatibility

| Component | Supported Version |
| :--- | :--- |
| **Camunda Platform** | 8.8+ (Self-Managed & SaaS with custom Connector Runtime) |
| **Java Runtime** | Java 21 |
| **Connector Type** | `io.sitepulse:website-health:1` |
| **Element Template ID** | `io.sitepulse.connector.health.WebsiteHealthConnector.v1` |

---

## Element Template Properties

| Group | Property | Type | Default | Description |
| :--- | :--- | :--- | :--- | :--- |
| **Target Website** | `Website URL` | String (FEEL optional) | *Required* | Full public `http://` or `https://` URL to inspect (e.g., `https://example.com`). |
| **Target Website** | `HTTP Method` | Dropdown (`GET`, `HEAD`) | `GET` | `GET` fetches the page; `HEAD` checks response headers only for lightweight pings. |
| **Target Website** | `Follow Redirects` | Boolean | `true` | Automatically follows HTTP `301`/`302` redirects. |
| **Performance & Status Thresholds** | `Timeout (Seconds)` | Number (`1–60`) | `10` | Maximum wait time before marking the endpoint as `DOWN`. |
| **Performance & Status Thresholds** | `Slow Response Threshold (ms)` | Number | `3000` | Marks status as `DEGRADED` if response time exceeds this threshold. |
| **Performance & Status Thresholds** | `Expected HTTP Status Codes` | FEEL List | `200–399` | Optional FEEL list of valid HTTP codes (e.g., `=[200, 201, 204]`). |
| **SSL Certificate Monitoring** | `SSL Expiry Warning (Days)` | Number | `14` | Marks status as `DEGRADED` if the SSL certificate expires within this many days. |
| **Output Mapping** | `Result Variable` | String | `healthResult` | Process variable storing the structured JSON response object. |
| **Output Mapping** | `Result Expression` | FEEL Text | *Optional* | Optional FEEL mapping to extract specific fields into separate process variables. |

---

## Output Payload & Gateway Routing

The connector returns a structured JSON object stored in `healthResult` (or your configured Result Variable):

```json
{
  "checkedUrl": "https://example.com",
  "status": "HEALTHY",
  "reachable": true,
  "httpStatusCode": 200,
  "responseTimeMs": 185,
  "sslChecked": true,
  "sslValid": true,
  "sslDaysRemaining": 66,
  "sslExpiryDate": "2027-02-22T23:53:08Z",
  "sslIssuer": "Cloudflare TLS Issuing ECC CA 3",
  "warnings": [],
  "errorMessage": null,
  "checkedAtUtc": "2026-12-18T07:25:00.729423108Z"
}
```

### Status Enum Values
- `HEALTHY` — Reachable, expected HTTP status code, within latency threshold, and valid SSL certificate.
- `DEGRADED` — Reachable with valid HTTP status, but latency exceeded `maxResponseTimeMs` or SSL certificate expires within `sslWarningDays`.
- `DOWN` — Unreachable, timed out, returned an unexpected HTTP error status, or failed SSL validation.
- `INVALID_URL` — Malformed URL syntax or blocked by Anti-SSRF security rules.

### Recommended FEEL Gateway Conditions
- **Healthy / Degraded Branch (Proceed):**
  ```feel
  healthResult.status = "HEALTHY" or healthResult.status = "DEGRADED"
  ```
- **Down / Blocked Branch (Alert or Fallback):**
  ```feel
  healthResult.status != "HEALTHY" and healthResult.status != "DEGRADED"
  ```

---

## Workflow Integration Patterns

1. **Scheduled Website & SSL Monitoring (Timer Start Event):**
   Start a BPMN process with a **Timer Start Event** (e.g., `R/PT15M`) connected directly to this connector to monitor public portals and alert operations teams before SSL certificates expire or outages impact users.
2. **Pre-Flight Dependency Check Before Service Tasks:**
   Place this connector immediately before an external REST/Service Task or user notification step to verify endpoint health and route cleanly to a fallback path during outages.
3. **Bulk Multi-Endpoint Monitoring (Parallel Multi-Instance):**
   Apply BPMN **Parallel Multi-Instance (`|||`)** to the connector task, supply a list of URLs as the Input Collection (e.g., `= ["https://example.com", "https://google.com"]`), set the Input Element to `targetUrl`, and bind **Website URL** to `= targetUrl`.

---

## Build and Installation

### 1. Build from Source
```bash
git clone https://github.com/sitepulse-connectors/camunda-website-health-connector.git
cd camunda-website-health-connector
mvn clean package
```
This compiles the project, runs all JUnit 5 & MockWebServer tests, and outputs `target/camunda-website-health-connector-1.0.0.jar`.

### 2. Deploy to Camunda 8 Self-Managed (Docker Compose)
Mount the connector JAR into your `connectors` container and set `LOADER_PATH`:

```yaml
services:
  connectors:
    image: camunda/connectors-bundle:8.8.0
    environment:
      LOADER_PATH: /opt/custom
    volumes:
      - ./target/camunda-website-health-connector-1.0.0.jar:/opt/custom/camunda-website-health-connector-1.0.0.jar
```

Recreate the `connectors` container and verify worker registration (`io.sitepulse:website-health:1`):
```bash
docker compose up -d --force-recreate connectors
docker logs connectors 2>&1 | grep sitepulse
```

### 3. Import the Element Template into Modeler
- **Web Modeler (Self-Managed / SaaS):** Upload `element-templates/website-health-connector.json` to your project and click **Publish**.
- **Desktop Modeler:** Copy `element-templates/website-health-connector.json` into `resources/element-templates/` and reload Modeler.

---

## Testing

The test suite uses **JUnit 5** and **OkHttp MockWebServer** to verify HTTP `GET`/`HEAD` checks, latency degradation thresholds, custom expected status codes, timeout handling, and SSRF security blocking without external network dependencies:

```bash
mvn test
```

---

## Security Considerations

- **SSRF Protection:** By default, `UrlSecurityValidator` denies non-HTTP(S) schemes (`file://`, `ftp://`, etc.) and blocks resolution to loopback, private RFC 1918 LAN, link-local (`169.254.0.0/16`), and multicast IP ranges.
- **Stateless Execution:** No URLs, headers, or responses are persisted outside the Camunda Zeebe process variables configured by the workflow owner.

---

## Support and License

For questions, bug reports, or support regarding **Website Uptime & SSL Health Checker**, please open an issue in this repository or contact **SitePulse Labs** (`sitepulse.connectors@gmail.com`).

Licensed under the [Apache License 2.0](LICENSE.md).
