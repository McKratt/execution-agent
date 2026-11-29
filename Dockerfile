# syntax=docker/dockerfile:1
#
# Container image of the monitoring agent (multi-stage build).
#   1. build:   compiles the Spring Boot jar with the Maven wrapper (tests run in CI, not here)
#   2. extract: splits the jar into layers (Spring Boot "tools" jar mode)
#   3. runtime: JRE only, non-root user, layered copy for efficient image updates
#
# No secret is baked into the image: AWS credentials come from EKS Pod Identity / IRSA at runtime,
# SMTP and target credentials from a Kubernetes Secret (environment variables).

# ---------------------------------------------------------------------------------------------
# 1. Build stage
# ---------------------------------------------------------------------------------------------
FROM eclipse-temurin:25-jdk AS build
WORKDIR /build

# Maven wrapper and POM first, so that the dependency layer is cached while only sources change.
COPY --chmod=0755 mvnw ./
COPY .mvn/ .mvn/
COPY pom.xml ./
# The cache mount keeps ~/.m2 (wrapper distribution + local repository) between builds.
# dependency:go-offline does not resolve every plugin, the package step downloads the rest.
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q dependency:go-offline

COPY src/ src/
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q -DskipTests package \
    && cp target/*.jar application.jar

# ---------------------------------------------------------------------------------------------
# 2. Extract stage (Spring Boot 4.2 reference, "Dockerfiles" page)
# ---------------------------------------------------------------------------------------------
FROM eclipse-temurin:25-jre AS extract
WORKDIR /extract
COPY --from=build /build/application.jar application.jar
# Creates extracted/{dependencies,spring-boot-loader,snapshot-dependencies,application}/ (every
# layer directory is created, even when empty). Without --launcher the application layer holds a
# thin application.jar whose manifest references the extracted libraries.
RUN java -Djarmode=tools -jar application.jar extract --layers --destination extracted

# ---------------------------------------------------------------------------------------------
# 3. Runtime stage
# ---------------------------------------------------------------------------------------------
FROM eclipse-temurin:25-jre AS runtime

LABEL org.opencontainers.image.title="agent-monitoring" \
      org.opencontainers.image.description="AI monitoring agent POC (Spring AI + Amazon Bedrock)"

# Dedicated non-root user (UID/GID 10001, matching runAsUser/runAsGroup in k8s/deployment.yaml).
RUN groupadd --gid 10001 app \
    && useradd --uid 10001 --gid 10001 --no-create-home --home-dir /nonexistent \
       --shell /usr/sbin/nologin app

WORKDIR /application

# One Docker layer per Spring Boot layer, least frequently changed first. Files stay owned by
# root and are read-only for the application user.
COPY --from=extract /extract/extracted/dependencies/ ./
COPY --from=extract /extract/extracted/spring-boot-loader/ ./
COPY --from=extract /extract/extracted/snapshot-dependencies/ ./
COPY --from=extract /extract/extracted/application/ ./

# Container-aware JVM defaults; overridden by JAVA_TOOL_OPTIONS from the Kubernetes ConfigMap.
# The only writable location needed at runtime is /tmp (Tomcat work directory, JDK temp files):
# Kubernetes mounts an emptyDir there, so the root filesystem can be read-only.
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -Djava.io.tmpdir=/tmp"

USER 10001:10001
EXPOSE 8080

ENTRYPOINT ["java", "-jar", "application.jar"]
