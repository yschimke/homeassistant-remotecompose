# The card design server with its library baked in, and UI Builder bundled beside it. Build the
# server and the library first (the library is generated on the JVM, as the server captures a key
# its library lacks, but needs the whole Gradle build, so not in this image), then build from the
# repo root:
#
#   ./gradlew :card-designs:generateCardDesigns :design-server:installDist :app-ui:wasmJsBrowserDistribution
#   docker build -f design-server/Dockerfile -t card-design-server .
#   docker run -p 8080:8080 -p 8724:8724 -v card-designs-data:/data card-design-server
#
# - Templates: http://<host>:8080/ (point the app's design server setting at
#   http://<host>:8080/designs/v1).
# - UI Builder: the server prints an edit link at startup; open it to seed UI Builder designs from
#   card schemas. Set UI_BUILDER_TOKEN for a stable link, UI_BUILDER_BROWSER_URL when the builder
#   isn't at http://localhost:8724 for the browser, and UI_BUILDER_BINARY= (empty) to leave it out.
# - A public server: sign people in with GitHub (GITHUB_CLIENT_ID, …, UI_BUILDER_GITHUB_CLIENT_ID,
#   …); see design-server/README.md, which also covers deploying at ha.coo.ee.
# - Another library: mount it and set DESIGN_LIBRARY.
# - The baked library only seeds the server: what it serves lives in LIBRARY_STORE (/data/library)
#   and is replaced by publishing, with no new image (LIBRARY_PUBLISH_TOKEN; card-design-server.md,
#   "Publishing"). A newer image's library replaces an older publish, never a newer one.
# The server's release line is its own: pick a release whose bundled
# compose-preview-ui-builder-runtime (lib/) is at least the catalog's compose-ui-builder in
# gradle/libs.versions.toml. An older runtime refuses components newer designs use
# (UNKNOWN_COMPONENT). Renovate proposes it with the UI Builder BOM.
# renovate: datasource=github-releases depName=yschimke/compose-preview-server extractVersion=^v(?<version>.+)$
ARG UI_BUILDER_VERSION=3.215.0

FROM eclipse-temurin:21-jre AS ui-builder
ARG UI_BUILDER_VERSION
ADD https://github.com/yschimke/compose-preview-server/releases/download/v${UI_BUILDER_VERSION}/compose-preview-server-${UI_BUILDER_VERSION}.tar.gz /tmp/ui-builder.tar.gz
RUN mkdir -p /opt && tar xzf /tmp/ui-builder.tar.gz -C /opt \
  && mv /opt/compose-preview-server-${UI_BUILDER_VERSION} /opt/compose-preview-server

# UI Builder's launcher is a shell script, so a JRE with a shell rather than distroless. Its
# renderer and image compiler (Skiko) load libGL, libEGL and fontconfig even offscreen.
FROM eclipse-temurin:21-jre
RUN apt-get update \
  && apt-get install -y --no-install-recommends libgl1 libegl1 libfontconfig1 fonts-dejavu-core \
  && rm -rf /var/lib/apt/lists/*
RUN useradd --create-home --home-dir /data --uid 10001 designs
COPY --from=ui-builder /opt/compose-preview-server /opt/compose-preview-server
COPY design-server/build/install/design-server/lib /app/lib
COPY card-designs/build/card-designs /library
COPY design-server/catalogs.json /app/catalogs.json
COPY app-ui/build/dist/wasmJs/productionExecutable /app/wasm
ENV DESIGN_LIBRARY=/library \
    LIBRARY_STORE=/data/library \
    PORT=8080 \
    UI_BUILDER_BINARY=/opt/compose-preview-server/bin/compose-preview-server \
    UI_BUILDER_WEB_DIR=/opt/compose-preview-server/ui-builder \
    UI_BUILDER_HOST=0.0.0.0 \
    UI_BUILDER_PORT=8724 \
    UI_BUILDER_STATE_DIR=/data/ui-builder \
    USER_DESIGNS_DIR=/data/user-designs \
    USAGE_DIR=/data/usage \
    AGENT_SESSIONS_DIR=/data/agent-sessions \
    UI_BUILDER_ARGS="--catalogs-file /app/catalogs.json --catalog-cache-dir /data/catalog-cache --ui-builder-catalogs remote-m3,ha-cards,lovelace"
USER designs
WORKDIR /data
VOLUME /data
EXPOSE 8080 8724
# The heap is bounded by the container's memory, not by the host's: without a flag the JVM takes a
# quarter of the machine. 70% leaves the rest for metaspace, threads and the capture's native
# memory. An OutOfMemoryError exits, so the container restarts instead of serving half-dead. String
# deduplication shares the catalogs' repeated strings (about a fifth of a loaded library). On the
# command line, not in JAVA_TOOL_OPTIONS, so the bundled UI Builder's JVM doesn't inherit it.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70", "-XX:+ExitOnOutOfMemoryError", "-XX:+UseStringDeduplication", "-cp", "/app/lib/*", "ee.schimke.ha.designserver.MainKt"]
