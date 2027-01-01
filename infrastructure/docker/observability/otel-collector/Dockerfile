FROM busybox:1.37.0 AS healthcheck

FROM otel/opentelemetry-collector:0.167.0
COPY --from=healthcheck /bin/busybox /busybox
