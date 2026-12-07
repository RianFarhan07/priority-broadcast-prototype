# Stage 1: build the WAR (runs the unit tests too)
FROM maven:3.9.16-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -B -ntp package

# Stage 2: run it on WildFly
FROM quay.io/wildfly/wildfly:42.0.1.Final-jdk21
COPY --from=build /app/target/priority-broadcast.war /opt/jboss/wildfly/standalone/deployments/
EXPOSE 8080
