# ── build: compile the Spring Boot jar with the "docker" profile ──
FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /src
# Dependencies first, so code changes don't re-download them.
COPY pom.xml .
COPY libs ./libs
RUN mvn -B -q -P docker dependency:go-offline -DskipTests || true
COPY src ./src
RUN mvn -B -q -P docker package -DskipTests && cp target/*.jar /app.jar

# ── run: slim Java 17 runtime ──
FROM eclipse-temurin:17-jre-jammy
LABEL org.opencontainers.image.title="ecom-excel backend" \
      org.opencontainers.image.description="Stock, purchases, orders and reorder API (Spring Boot)"
RUN useradd --system --uid 1001 app
WORKDIR /app
COPY --from=build /app.jar /app/app.jar
USER app
EXPOSE 8080
# Keep memory modest on a laptop; the container limit decides the real ceiling.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=70 -XX:+ExitOnOutOfMemoryError"
HEALTHCHECK --interval=15s --timeout=5s --start-period=60s --retries=5 \
  CMD bash -c 'exec 3<>/dev/tcp/127.0.0.1/8080 && printf "GET /ecom/api/v1/order/statuses HTTP/1.0\r\nzone: health\r\n\r\n" >&3 && grep -q "200" <&3' || exit 1
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/app.jar"]
