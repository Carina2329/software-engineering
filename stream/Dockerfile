# syntax=docker/dockerfile:1

ARG MAVEN_IMAGE=docker.m.daocloud.io/library/maven:3.9.9-eclipse-temurin-17
ARG FLINK_IMAGE=flink@sha256:f0e9ffd07f3d43291dfaf7e0609eb2871462193275d452affbe5fac091017ae3

FROM ${MAVEN_IMAGE} AS build

WORKDIR /workspace

COPY pom.xml ./
COPY src ./src
RUN --mount=type=cache,id=stream-m2,target=/root/.m2 mvn -B -ntp -DskipTests package

FROM ${FLINK_IMAGE} AS runtime

COPY --from=build /workspace/target/recommendation-stream.jar /opt/flink/job-jars/recommendation-stream.jar
