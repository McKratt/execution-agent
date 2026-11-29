# syntax=docker/dockerfile:1
#
# Container image of the remediation MCP server (multi-stage build, same layout as ../Dockerfile).
#   1. build:   compiles the Spring Boot jar with the Maven wrapper (tests run in CI, not here)
#   2. extract: splits the jar into layers (Spring Boot "tools" jar mode)
#   3. runtime: JRE only, non-root user, layered copy for efficient image updates
#
# BUILD CONTEXT = REPOSITORY ROOT (the Maven wrapper, mvnw and .mvn/, lives there, not in this module):
#
#   docker build -f remediation-mcp-server/Dockerfile -t remediation-mcp-server:local .
#
# With a root context, the .dockerignore applied is the one at the repository root (see its
# remediation-mcp-server/target entry); a .dockerignore next to this Dockerfile would be ignored.
#
# No secret is baked into the image: the Keycloak client secret (MCP_CLIENT_SECRET) and every URL
# come from environment variables at runtime (KEYCLOAK_ISSUER_URI, KEYCLOAK_JWK_SET_URI,
# KEYCLOAK_TOKEN_URI, REMEDIATION_TARGET_BASE_URL, ...).
#
# Written but not built here (no Docker daemon in the authoring sandbox); built by the CI job
# "mcp-server-docker".

# ---------------------------------------------------------------------------------------------
# 1. Build stage
# ---------------------------------------------------------------------------------------------
FROM eclipse-temurin:25-jdk AS build
WORKDIR /build

# Maven wrapper (repository root) and the module POM first, so that the dependency layer is
# cached while only sources change. Maven finds /build/.mvn because "-f" makes it look for ".mvn"
# starting from the directory of the given POM and walking up (bin/mvn, find_maven_basedir).
COPY --chmod=0755 mvnw ./
COPY .mvn/ .mvn/
COPY remediation-mcp-server/pom.xml remediation-mcp-server/pom.xml
# The cache mount keeps ~/.m2 (wrapper distribution + local repository) between builds.
# dependency:go-offline does not resolve every plugin, the package step downloads the rest.
RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw -B -q -f remediation-mcp-server/pom.xml dependency:go-offline

COPY remediation-mcp-server/src/ remediation-mcp-server/src/
# Exactly one executable jar is expected in target/ (Spring Boot repackage); fail otherwise.
RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw -B -q -f remediation-mcp-server/pom.xml -DskipTests package \
    && set -- remediation-mcp-server/target/*.jar \
    && test "$#" -eq 1 \
    && cp "$1" application.jar

# ---------------------------------------------------------------------------------------------
# 2. Extract stage (Spring Boot "Dockerfiles" reference)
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

LABEL org.opencontainers.image.title="remediation-mcp-server" \
      org.opencontainers.image.description="MCP server exposing remediation tools (Spring AI, OAuth2 resource server, Keycloak token exchange)"

# Dedicated non-root user (UID/GID 10001, same as the monitoring agent image).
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

# Container-aware JVM defaults. The only writable location needed at runtime is /tmp (embedded
# server work directory, JDK temp files): mount a tmpfs / emptyDir there and the root filesystem
# can be read-only (docker run --read-only --tmpfs /tmp ...).
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -Djava.io.tmpdir=/tmp"

USER 10001:10001
# Default port of the module (contract: 8081; 8080 is the monitoring agent's).
EXPOSE 8081

ENTRYPOINT ["java", "-jar", "application.jar"]
