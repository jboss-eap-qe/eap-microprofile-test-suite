package org.jboss.eap.qe.observability.containers;

import jakarta.ws.rs.client.Client;
import jakarta.ws.rs.client.ClientBuilder;
import jakarta.ws.rs.client.WebTarget;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import org.jboss.eap.qe.microprofile.tooling.server.configuration.ports.Ports;
import org.jboss.eap.qe.observability.jaeger.model.JaegerTrace;
import org.jboss.eap.qe.observability.prometheus.model.PrometheusMetric;
import org.jboss.eap.qe.ts.common.docker.Docker;

/**
 * Inspired by the similar class in Wildfly, this is an implementation of an OTel collector which uses the TS Docker
 * APIs, instead of the Testcontainers based tooling which is available in WildFly.
 *
 * Both a singleton or a managed instance can be obtained by {@link OpenTelemetryCollectorContainer#getInstance()} or
 * {@link OpenTelemetryCollectorContainer#getNewInstance()} methods respectively, and lifecycle methods (e.g.:
 * {@link OpenTelemetryCollectorContainer#start()}, {@link OpenTelemetryCollectorContainer#stop()},
 * {@link OpenTelemetryCollectorContainer#dispose()} etc. must be used accordingly.
 *
 * Instances cannot be used simultaneously, since the host ports are unique per JVM. The host ports are allocated
 * dynamically (see {@link Ports}) so that several test modules can run their own collector in parallel.
 */
public class OpenTelemetryCollectorContainer {
    private static OpenTelemetryCollectorContainer INSTANCE = null;
    private static JaegerContainer jaegerContainer;

    public static final int DEFAULT_OTLP_GRPC_PORT = 4317;
    public static final int DOCKER_CONTAINER_OTLP_GRPC_PORT = DEFAULT_OTLP_GRPC_PORT;
    public static final int DEFAULT_OTLP_HTTP_PORT = 4318;
    public static final int DOCKER_CONTAINER_OTLP_HTTP_PORT = DEFAULT_OTLP_HTTP_PORT;
    public static final int DOCKER_CONTAINER_PROMETHEUS_PORT = 49152;
    public static final int DOCKER_CONTAINER_HEALTH_CHECK_PORT = 13133;
    private static final String OTEL_CONFIG_DIR_NAME = "otelcol-contrib";
    private static final String OTEL_CONFIG_FILE_NAME = "config.yaml";
    private static final Path OTEL_COLLECTOR_CONFIG_LOCAL_DIR = Paths.get(System.getProperty("user.home"),
            OTEL_CONFIG_DIR_NAME).toAbsolutePath();
    public static final String OTEL_COLLECTOR_CONFIG_CONTAINER_BASE_PATH = Paths.get("/etc",
            OTEL_CONFIG_DIR_NAME).toString();
    public static final String OTEL_COLLECTOR_CONFIG_CONTAINER_FILE_PATH = OTEL_COLLECTOR_CONFIG_CONTAINER_BASE_PATH + "/"
            + OTEL_CONFIG_FILE_NAME;

    private final int hostOtlpGrpcPort;
    private final int hostOtlpHttpPort;
    private final int hostPrometheusPort;
    private final int hostHealthCheckPort;
    private String otlpGrpcEndpoint;
    private String otlpHttpEndpoint;
    private String prometheusUrl;
    private final Docker otelCollectorContainer;

    private String getLocalOtelCollectorConfigYamlAbsolutePath() {
        File tempFile = null;
        Path localPath = null;
        final InputStream resourceAsStream = getClass().getClassLoader().getResourceAsStream("otel-collector-config.yaml");
        if (resourceAsStream == null) {
            throw new IllegalStateException(
                    "Test error, can't find the \"otel-collector-config.yaml\" resource in the classpath");
        }
        try {
            // a private copy per instance, so that collectors started by parallel test runs don't overwrite each other's config
            Files.createDirectories(OTEL_COLLECTOR_CONFIG_LOCAL_DIR);
            localPath = Files.createTempFile(OTEL_COLLECTOR_CONFIG_LOCAL_DIR, "config-", ".yaml");
            tempFile = localPath.toFile();
            tempFile.deleteOnExit();
            Files.copy(
                    resourceAsStream,
                    localPath,
                    StandardCopyOption.REPLACE_EXISTING);
            // the collector runs as a different user inside of the container, the file must be world readable
            tempFile.setReadable(true, false);
        } catch (IOException e) {
            throw new IllegalStateException("Test error, cannot create a copy of the OTel config file: " + e);
        }
        return tempFile.getAbsolutePath();
    }

    private OpenTelemetryCollectorContainer() {
        hostOtlpGrpcPort = Ports.reserve("otel-collector-otlp-grpc");
        hostOtlpHttpPort = Ports.reserve("otel-collector-otlp-http");
        hostPrometheusPort = Ports.reserve("otel-collector-prometheus");
        hostHealthCheckPort = Ports.reserve("otel-collector-health-check");
        otelCollectorContainer = new Docker.Builder("otel-collector",
                "ghcr.io/open-telemetry/opentelemetry-collector-releases/opentelemetry-collector-contrib:0.115.1")
                .setContainerReadyCondition(() -> {
                    try {
                        new Socket("127.0.0.1", hostHealthCheckPort).close();
                        return true;
                    } catch (IOException e) {
                        return false;
                    }
                })
                .setContainerReadyTimeout(3, TimeUnit.MINUTES)
                .withVolumeMount(String.format("%s:%s:Z",
                        getLocalOtelCollectorConfigYamlAbsolutePath(),
                        OTEL_COLLECTOR_CONFIG_CONTAINER_FILE_PATH))
                .withPortMapping(String.format("%s:%s", hostOtlpGrpcPort, DOCKER_CONTAINER_OTLP_GRPC_PORT))
                .withPortMapping(String.format("%s:%s", hostOtlpHttpPort, DOCKER_CONTAINER_OTLP_HTTP_PORT))
                .withPortMapping(String.format("%s:%s", hostHealthCheckPort, DOCKER_CONTAINER_HEALTH_CHECK_PORT))
                .withPortMapping(String.format("%s:%s", hostPrometheusPort, DOCKER_CONTAINER_PROMETHEUS_PORT))
                .build();
    }

    /**
     * Static method to get a unique instance of {@link OpenTelemetryCollectorContainer}.
     *
     * @return A unique instance of {@link OpenTelemetryCollectorContainer}
     */
    public static synchronized OpenTelemetryCollectorContainer getInstance() {
        if (INSTANCE == null) {
            INSTANCE = new OpenTelemetryCollectorContainer();
        }
        return INSTANCE;
    }

    /**
     * Static method to get a unique instance of {@link OpenTelemetryCollectorContainer}.
     *
     * @param jaegerBackendContainer A {@link JaegerContainer} instance that will be used as the Jaeger backend, e.g.:
     *        for storing and retrieving traces.
     * @return A unique instance of {@link OpenTelemetryCollectorContainer}
     */
    public static synchronized OpenTelemetryCollectorContainer getInstance(JaegerContainer jaegerBackendContainer) {
        if (INSTANCE == null) {
            jaegerContainer = jaegerBackendContainer;
            INSTANCE = new OpenTelemetryCollectorContainer();
        }
        return INSTANCE;
    }

    /**
     * Static method to get a new instance of {@link OpenTelemetryCollectorContainer}, which should be managed by
     * external code.
     *
     * @return An instance of {@link OpenTelemetryCollectorContainer}
     */
    public static synchronized OpenTelemetryCollectorContainer getNewInstance() {
        return new OpenTelemetryCollectorContainer();
    }

    /**
     * Static method to get a new instance of {@link OpenTelemetryCollectorContainer}, which should be managed by
     * external code.
     *
     * @param jaegerBackendContainer A {@link JaegerContainer} instance that will be used as the Jaeger backend, e.g.:
     *        for storing and retrieving traces.
     * @return An instance of {@link OpenTelemetryCollectorContainer}
     */
    public static synchronized OpenTelemetryCollectorContainer getNewInstance(JaegerContainer jaegerBackendContainer) {
        OpenTelemetryCollectorContainer newInstance = new OpenTelemetryCollectorContainer();
        jaegerContainer = jaegerBackendContainer;
        return newInstance;
    }

    /**
     * Set the unique instance reference to null.
     */
    public static synchronized void dispose() {
        if (INSTANCE != null) {
            INSTANCE = null;
        }
    }

    public void start() {
        try {
            otelCollectorContainer.start();
        } catch (Exception e) {
            throw new IllegalStateException("Starting the OTel container failed: " + e, e);
        }
        otlpGrpcEndpoint = "http://localhost:" + hostOtlpGrpcPort;
        otlpHttpEndpoint = "http://localhost:" + hostOtlpHttpPort;
        prometheusUrl = "http://localhost:" + hostPrometheusPort + "/metrics";
    }

    public synchronized void stop() {
        try {
            otelCollectorContainer.stop();
        } catch (Exception e) {
            throw new IllegalStateException("Stopping the OTel container failed: " + e);
        }
    }

    public String getOtlpGrpcEndpoint() {
        return otlpGrpcEndpoint;
    }

    public String getOtlpHttpEndpoint() {
        return otlpHttpEndpoint;
    }

    public String getPrometheusUrl() {
        return prometheusUrl;
    }

    public List<PrometheusMetric> fetchMetrics(String nameToMonitor) throws InterruptedException {
        String body = "";
        try (Client client = ClientBuilder.newClient()) {
            WebTarget target = client.target(this.getPrometheusUrl());

            int attemptCount = 0;
            boolean found = false;

            // Request counts can vary. Setting high to help ensure test stability
            while (!found && attemptCount < 30) {
                // Wait to give metrics systems time to export
                Thread.sleep(1000);

                body = target.request().get().readEntity(String.class);
                found = body.contains("\n" + nameToMonitor);
                attemptCount++;
            }
        }

        return body.isEmpty() ? List.of() : buildPrometheusMetrics(body);
    }

    public List<JaegerTrace> getTraces(String serviceName) throws InterruptedException {
        return (jaegerContainer != null ? jaegerContainer.getTraces(serviceName) : Collections.emptyList());
    }

    private List<PrometheusMetric> buildPrometheusMetrics(String body) {
        String[] entries = body.split("\n");
        Map<String, String> help = new HashMap<>();
        Map<String, String> type = new HashMap<>();
        List<PrometheusMetric> metrics = new LinkedList<>();
        Arrays.stream(entries).forEach(e -> {
            if (e.startsWith("# HELP")) {
                extractMetadata(help, e);
            } else if (e.startsWith("# TYPE")) {
                extractMetadata(type, e);
            } else {
                String[] parts = e.split("[{}]");
                String key = parts[0];
                Map<String, String> tags = Arrays.stream(parts[1].split(","))
                        .map(t -> t.split("="))
                        .collect(Collectors.toMap(i -> i[0],
                                i -> i[1]
                                        .replaceAll("^\"", "")
                                        .replaceAll("\"$", "")));
                metrics.add(new PrometheusMetric(key, tags, parts[2].trim(), type.get(key), help.get(key)));
            }
        });

        return metrics;
    }

    private void extractMetadata(Map<String, String> target, String source) {
        String[] parts = source.split(" ");
        target.put(parts[2],
                Arrays.stream(Arrays.copyOfRange(parts, 3, parts.length))
                        .reduce("", (total, element) -> total + " " + element));
    }
}
