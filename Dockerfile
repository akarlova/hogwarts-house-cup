FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /build

COPY .mvn/wrapper/maven-wrapper.properties .mvn/wrapper/
COPY pom.xml mvnw ./
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw && ./mvnw -B -ntp dependency:go-offline

COPY src/main/ src/main/
RUN ./mvnw -B -ntp -Dmaven.test.skip=true package

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
ENV TZ=UTC
COPY --from=build /build/target/hogwarts-house-cup-*.jar /app/app.jar
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-Duser.timezone=UTC", "-jar", "/app/app.jar"]
