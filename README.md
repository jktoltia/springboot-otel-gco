# Spring Boot -> OpenTelemetry -> Grafana Alloy -> Google Cloud Observability

A runnable sample showing the full pipeline: a Spring Boot app instrumented
with Micrometer's OTLP registry, pushing metrics and traces to Grafana Alloy,
which forwards them on to Prometheus (locally, for testing) or directly to
Google Cloud Observability (in production).

## What's in here

```
spring-app/                        # Spring Boot demo app
  src/main/java/com/example/demo/
    DemoOtelApplication.java
    OrderController.java           # emits custom Micrometer metrics
    LoadGenerator.java             # fires synthetic traffic every 2s
  src/main/resources/application.yml
  pom.xml
  Dockerfile
alloy/config.alloy                 # Alloy pipeline: OTLP in -> Prometheus/GCO out
prometheus.yml                     # local Prometheus, remote-write receiver enabled
grafana/                           # pre-provisioned datasource + dashboard
docker-compose.yml
```

## Run it locally first

```bash
docker compose up -d --build
```

This runs the full pipeline against a **local Prometheus** instead of real
GCO, so you can verify everything works before touching GCP credentials.

**Check it's working:**

1. **Alloy UI** — http://localhost:12345 — click the Graph tab to see the
   pipeline (`otelcol.receiver.otlp` → `otelcol.processor.batch` →
   `otelcol.exporter.prometheus` → `prometheus.remote_write`) all green.
2. **Prometheus** — http://localhost:9090/graph — query `orders_created_total`
   and confirm it's climbing (the `LoadGenerator` fires every 2s automatically).
3. **Grafana** — http://localhost:3000 (admin/admin) — the "Spring Boot →
   OTel → Alloy → GCO" dashboard should show live data within ~30s.

## Switching to real Google Cloud Observability

### 1. Create a service account and key

```bash
gcloud iam service-accounts create alloy-metrics-writer \
    --display-name="Alloy metrics writer" \
    --project=YOUR_PROJECT_ID

gcloud projects add-iam-policy-binding YOUR_PROJECT_ID \
    --member="serviceAccount:alloy-metrics-writer@YOUR_PROJECT_ID.iam.gserviceaccount.com" \
    --role="roles/monitoring.metricWriter"

gcloud iam service-accounts keys create gcp-key.json \
    --iam-account=alloy-metrics-writer@YOUR_PROJECT_ID.iam.gserviceaccount.com
```

Place the downloaded `gcp-key.json` in the project root (it's already
gitignored-worthy — don't commit it).

### 2. Update `docker-compose.yml`

Uncomment these lines in the `alloy` service:
```yaml
volumes:
  - ./gcp-key.json:/etc/alloy/gcp-key.json:ro
environment:
  GOOGLE_APPLICATION_CREDENTIALS: /etc/alloy/gcp-key.json
command:
  - run
  - /etc/alloy/config.alloy
  - --server.http.listen-addr=0.0.0.0:12345
  - --feature.community-components.enabled   # <- uncomment this
```

`otelcol.exporter.googlecloud` is a community-maintained component, so
Alloy needs that feature flag to load it.

### 3. Update `alloy/config.alloy`

Uncomment the `otelcol.exporter.googlecloud` block near the bottom, and add
it to the batch processor's metrics output list:

```river
otelcol.processor.batch "default" {
    timeout         = "10s"
    send_batch_size = 1000

    output {
        metrics = [otelcol.exporter.prometheus.default.input, otelcol.exporter.googlecloud.gco.input]
        traces  = [otelcol.exporter.debug.traces_out.input]
    }
}

otelcol.exporter.googlecloud "gco" {
    project = sys.env("GCP_PROJECT_ID")
}
```

Set `GCP_PROJECT_ID` in `docker-compose.yml`'s `alloy` environment block to
your real project ID.

### 4. Restart and verify

```bash
docker compose up -d --build alloy
```

Metrics should now appear in Cloud Monitoring's Metrics Explorer under the
`workload.googleapis.com/` prefix (this is the namespace the googlecloud
exporter uses for custom OTLP metrics). Query with PromQL directly in
Cloud Monitoring, or point Grafana's second datasource (already stubbed out
in `grafana/provisioning/datasources/datasource.yml`) at Cloud Monitoring
using a `stackdriver` datasource type with the same service account key.

## Extending this

- **Traces**: currently just logged to Alloy's debug output
  (`otelcol.exporter.debug`). Swap that for another `otelcol.exporter.googlecloud`
  traces pipeline to send to Cloud Trace, or point at a local Tempo container.
- **More business metrics**: add more `Counter` / `Timer` / `Gauge` beans in
  `OrderController.java` — Micrometer auto-registers them, no Alloy config
  changes needed.
- **Kubernetes**: if you move this onto GKE, you can drop Alloy's local
  Prometheus path and either keep pushing OTLP to Alloy (running as a
  Deployment) or migrate to native GMP managed collection with a
  `PodMonitoring` resource scraping `/actuator/prometheus` directly.

## Troubleshooting

| Symptom | Likely cause |
|---|---|
| No data in Prometheus | Check Alloy UI graph — is `otelcol.receiver.otlp` receiving anything? Check `demo-app` logs for OTLP export errors. |
| Alloy fails to start with googlecloud exporter | Missing `--feature.community-components.enabled` flag |
| GCO exporter auth errors | Confirm `GOOGLE_APPLICATION_CREDENTIALS` path is correct inside the container and the service account has `roles/monitoring.metricWriter` |
| Metric names look different in GCO vs local Prometheus | The googlecloud exporter prefixes custom metrics with `workload.googleapis.com/` — update PromQL queries accordingly when querying via Cloud Monitoring |
