# syntax=docker/dockerfile:1

ARG MAVEN_IMAGE=docker.m.daocloud.io/library/maven:3.9.9-eclipse-temurin-17
ARG RUNTIME_IMAGE=eclipse-temurin@sha256:c4a33e6ddb738fe4be0a28a613ea0940cec42d25d7263c3e2238c43354cb19b0

FROM ${MAVEN_IMAGE} AS build

WORKDIR /workspace

COPY pom.xml ./
COPY src ./src
RUN --mount=type=cache,id=search-sync-m2,target=/root/.m2 mvn -B -ntp -DskipTests package

FROM ${RUNTIME_IMAGE} AS runtime

ARG APP_UID=10002
ARG APP_GID=10002

RUN addgroup -S -g "${APP_GID}" searchsync \
    && adduser -S -D -H -u "${APP_UID}" -G searchsync -s /sbin/nologin searchsync \
    && mkdir -p /app /state \
    && chown -R "${APP_UID}:${APP_GID}" /app /state

WORKDIR /app

COPY --from=build /workspace/target/search-sync.jar /app/search-sync.jar
COPY docker-entrypoint.sh /usr/local/bin/search-sync-entrypoint

RUN sed -i 's/\r$//' /usr/local/bin/search-sync-entrypoint \
    && chmod 755 /usr/local/bin/search-sync-entrypoint

ENV JAVA_OPTS="-Xms64m -Xmx256m" \
    SEARCH_CANAL_CHECKPOINT_FILE=/state/search-sync-state.json \
    TZ=Asia/Shanghai

USER ${APP_UID}:${APP_GID}

VOLUME ["/state"]

ENTRYPOINT ["/usr/local/bin/search-sync-entrypoint"]
