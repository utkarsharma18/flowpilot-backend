# syntax=docker/dockerfile:1
FROM maven:3.10.2-eclipse-temurin-21-alpine AS build
WORKDIR /build
COPY pom.xml ./
COPY src/main ./src/main
RUN --mount=type=cache,target=/root/.m2 \
    mvn -B -ntp -Dmaven.test.skip=true package && \
    cp target/flowpilot-backend-*.jar /build/flowpilot.jar

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S flowpilot && adduser -S -G flowpilot flowpilot
WORKDIR /app
COPY --from=build /build/flowpilot.jar ./flowpilot.jar
USER flowpilot
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/flowpilot.jar"]
