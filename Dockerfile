# Multi-stage Dockerfile for D Bhattarai & Co Spring Boot 4.2 Platform
FROM eclipse-temurin:25-jdk AS builder
WORKDIR /workspace

COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN chmod +x mvnw && ./mvnw -B dependency:go-offline

COPY src src
RUN ./mvnw -B -DskipTests package

# Lightweight Java HTTP probe for HEALTHCHECK (no curl/wget needed in minimal runtime image)
RUN cat <<'EOF' > /workspace/HealthCheck.java
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

public final class HealthCheck {
    public static void main(String[] args) {
        String port = System.getenv("PORT");
        if (port == null || port.isBlank()) {
            port = "3000";
        }
        try (HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(3))
                .build()) {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://127.0.0.1:" + port + "/health"))
                    .timeout(Duration.ofSeconds(3))
                    .GET()
                    .build();
            HttpResponse<Void> response = client.send(request, HttpResponse.BodyHandlers.discarding());
            System.exit(response.statusCode() == 200 ? 0 : 1);
        } catch (Exception ex) {
            System.exit(1);
        }
    }
}
EOF
RUN javac /workspace/HealthCheck.java

FROM eclipse-temurin:25-jre
RUN groupadd --system --gid 10001 cafirm \
    && useradd --system --uid 10001 --gid cafirm --no-create-home cafirm \
    && mkdir -p /app /var/lib/ca-firm/vault /tmp \
    && chown -R cafirm:cafirm /app /var/lib/ca-firm \
    && chmod 1777 /tmp

WORKDIR /app
COPY --from=builder --chown=cafirm:cafirm /workspace/target/*.jar /app/app.jar
COPY --from=builder --chown=cafirm:cafirm /workspace/HealthCheck.class /app/HealthCheck.class

USER 10001:10001
VOLUME ["/var/lib/ca-firm/vault", "/tmp"]
EXPOSE 3000

ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -XX:InitialRAMPercentage=50.0 -XX:+ExitOnOutOfMemoryError"

HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=3 \
  CMD ["java", "-cp", "/app", "HealthCheck"]

ENTRYPOINT ["sh", "-c", "exec java ${JAVA_OPTS} -Djava.io.tmpdir=/tmp -Djava.security.egd=file:/dev/./urandom -Duser.timezone=Asia/Kolkata -jar /app/app.jar \"$@\"", "--"]
