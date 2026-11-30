# Multi-stage Dockerfile for D Bhattarai & Co Spring Boot 4.2 Platform
FROM eclipse-temurin:25-jdk AS builder
WORKDIR /workspace

COPY mvnw pom.xml ./
COPY .mvn .mvn
RUN chmod +x mvnw && ./mvnw -B dependency:go-offline

COPY src src
RUN ./mvnw -B -DskipTests package

FROM eclipse-temurin:25-jre
RUN groupadd --system cafirm && useradd --system --gid cafirm cafirm \
    && mkdir -p /app /var/lib/ca-firm/vault \
    && chown -R cafirm:cafirm /app /var/lib/ca-firm

WORKDIR /app
COPY --from=builder /workspace/target/*.jar /app/app.jar
RUN chown cafirm:cafirm /app/app.jar

USER cafirm
VOLUME ["/var/lib/ca-firm/vault"]
EXPOSE 3000

HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=3 \
  CMD java -e 'try { var u = new java.net.URI("http://127.0.0.1:3000/health").toURL(); var c = (java.net.HttpURLConnection) u.openConnection(); System.exit(c.getResponseCode() == 200 ? 0 : 1); } catch (Exception e) { System.exit(1); }' || exit 1

ENTRYPOINT ["java", "-Duser.timezone=Asia/Kolkata", "-jar", "/app/app.jar"]
