# syntax=docker/dockerfile:1

ARG MAVEN_IMAGE=docker.m.daocloud.io/library/maven:3.9.9-eclipse-temurin-17
ARG RUNTIME_IMAGE=eclipse-temurin@sha256:c4a33e6ddb738fe4be0a28a613ea0940cec42d25d7263c3e2238c43354cb19b0

FROM ${MAVEN_IMAGE} AS build

WORKDIR /workspace

COPY pom.xml ./
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp -DskipTests package

FROM ${RUNTIME_IMAGE} AS runtime

ARG APP_UID=10001
ARG APP_GID=10001

RUN addgroup -S -g "${APP_GID}" contest \
    && adduser -S -D -H -u "${APP_UID}" -G contest -s /sbin/nologin contest \
    && mkdir -p /app/logs \
    && chown -R "${APP_UID}:${APP_GID}" /app

WORKDIR /app

COPY --from=build --chown=${APP_UID}:${APP_GID} /workspace/target/contest-*.jar /app/app.jar

ENV JAVA_OPTS="-Xms128m -Xmx384m" \
    TZ=Asia/Shanghai

USER ${APP_UID}:${APP_GID}

EXPOSE 8080

ENTRYPOINT ["sh", "-c", "exec java ${JAVA_OPTS} -Duser.timezone=${TZ} -jar /app/app.jar"]
