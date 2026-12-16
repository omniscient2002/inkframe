# Multi-stage minimal Alpine JRE 17 container for Render / Fly / Docker (~65 MB)
FROM eclipse-temurin:17-jdk-alpine AS builder
WORKDIR /build
COPY community/dev-server/InkframeDevServer.java .
RUN javac -encoding UTF-8 InkframeDevServer.java

FROM eclipse-temurin:17-jre-alpine
RUN addgroup -S inkframe && adduser -S inkframe -G inkframe
WORKDIR /app
COPY --from=builder /build/*.class /app/
COPY web /app/web
RUN chown -R inkframe:inkframe /app
USER inkframe

ENV INKFRAME_HOST=0.0.0.0 \
    INKFRAME_WEB_DIR=/app/web \
    INKFRAME_CORS_ORIGINS=* \
    INKFRAME_RATE_LIMIT_PER_MIN=600 \
    JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -Djava.awt.headless=true"

EXPOSE 18766
HEALTHCHECK --interval=30s --timeout=3s --start-period=10s --retries=3 \
  CMD wget -qO- http://127.0.0.1:${PORT:-18766}/health || exit 1

CMD ["sh", "-c", "exec java $JAVA_OPTS -cp /app InkframeDevServer"]
