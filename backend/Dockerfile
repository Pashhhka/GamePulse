FROM eclipse-temurin:21.0.13.1_2-jdk-noble AS build
WORKDIR /workspace/backend

COPY backend/pom.xml backend/mvnw ./
COPY backend/.mvn/wrapper/maven-wrapper.properties .mvn/wrapper/maven-wrapper.properties
COPY backend/src/main/ src/main/
COPY docs/api/openapi.yaml ../docs/api/openapi.yaml
RUN --mount=type=cache,id=gamepulse-maven,target=/root/.m2,sharing=locked \
    sh ./mvnw -B -ntp -Dmaven.test.skip=true package

FROM eclipse-temurin:21.0.13.1_2-jre-noble
WORKDIR /app
COPY --from=build /workspace/backend/target/gamepulse-backend.jar app.jar
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
