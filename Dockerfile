# GateMarshal in one image (T45): the dashboard is built and served by the backend on port 8080.
#   docker compose up --build        (see docs/setup.md)

FROM node:22-bookworm-slim AS dashboard
WORKDIR /src/dashboard
COPY dashboard/package.json dashboard/package-lock.json ./
RUN npm ci
COPY dashboard/ ./
RUN npm run build

FROM eclipse-temurin:17-jdk AS backend
WORKDIR /src/backend
COPY backend/.mvn .mvn
COPY backend/mvnw backend/pom.xml ./
RUN ./mvnw -q -B dependency:go-offline
COPY backend/src src
COPY --from=dashboard /src/dashboard/dist src/main/resources/static
RUN ./mvnw -q -B package -DskipTests && cp target/gatemarshal-backend-*.jar /gatemarshal.jar

FROM eclipse-temurin:17-jre
# Node and the Claude Code CLI, for GATEMARSHAL_DRIFT_ENGINE=claude-code (signed in with CLAUDE_CODE_OAUTH_TOKEN).
COPY --from=dashboard /usr/local/bin/node /usr/local/bin/node
COPY --from=dashboard /usr/local/lib/node_modules/npm /usr/local/lib/node_modules/npm
RUN ln -s ../lib/node_modules/npm/bin/npm-cli.js /usr/local/bin/npm \
    && npm install -g @anthropic-ai/claude-code && npm cache clean --force \
    && useradd --create-home gatemarshal
WORKDIR /app
COPY --from=backend /gatemarshal.jar gatemarshal.jar
COPY prompts prompts
RUN mkdir -p audit && chown gatemarshal audit
USER gatemarshal
ENV GATEMARSHAL_PROMPTS_DIR=/app/prompts GATEMARSHAL_AUDIT_FILE=/app/audit/audit.jsonl
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=40s \
    CMD bash -c 'exec 3<>/dev/tcp/127.0.0.1/${PORT:-8080} && printf "GET /actuator/health HTTP/1.0\r\n\r\n" >&3 && grep -q UP <&3'
ENTRYPOINT ["java", "-jar", "/app/gatemarshal.jar"]
