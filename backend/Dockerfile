# ==============================================================================
# Stage 1: Build Application Artifact with Maven & JDK 21
# ==============================================================================
FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder

WORKDIR /build

# Copy Maven Project Object Models for dependency resolution
COPY pom.xml ./pom.xml
COPY backend/pom.xml ./backend/pom.xml

# Cache dependencies (download plugins and project dependencies)
RUN mvn -B -pl backend -am dependency:go-offline || true

# Copy source code
COPY backend/src ./backend/src

# Package backend application JAR (skip tests during container build; CI/CD verifies tests)
RUN mvn -B -pl backend clean package -DskipTests

# ==============================================================================
# Stage 2: Minimal Hardened Alpine JRE 21 Production Runtime
# ==============================================================================
FROM eclipse-temurin:21-jre-alpine

# Hardening: Create non-root dedicated application group and user (UID/GID 10001)
RUN addgroup -g 10001 -S appgroup && \
    adduser -u 10001 -S appuser -G appgroup

WORKDIR /app

# Ensure application uploads directory exists and is strictly owned by appuser
RUN mkdir -p /app/uploads && \
    chown -R 10001:10001 /app && \
    chmod 750 /app/uploads

# Copy packaged executable JAR from builder stage with non-root ownership
COPY --from=builder --chown=10001:10001 /build/backend/target/certgen-backend-*.jar /app/app.jar

# Run exclusively as unprivileged non-root user
USER 10001:10001

# Expose Spring Boot HTTP port
EXPOSE 8080

# Health check using Spring Boot Actuator /actuator/health endpoint
HEALTHCHECK --interval=10s --timeout=3s --start-period=15s --retries=3 \
    CMD wget -qO- http://localhost:8080/actuator/health | grep -q 'UP' || exit 1

# Container-aware JVM memory configuration and PID 1 execution for graceful SIGTERM shutdown
ENTRYPOINT ["java", \
    "-XX:+UseContainerSupport", \
    "-XX:MaxRAMPercentage=75.0", \
    "-XX:InitialRAMPercentage=50.0", \
    "-XX:+ExitOnOutOfMemoryError", \
    "-Djava.security.egd=file:/dev/./urandom", \
    "-jar", "/app/app.jar"]
