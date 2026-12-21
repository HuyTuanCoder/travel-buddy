FROM eclipse-temurin:21-jdk AS build
WORKDIR /app

COPY backend-services/analytics-service/mvnw .
COPY backend-services/analytics-service/.mvn .mvn
COPY backend-services/analytics-service/pom.xml .
COPY shared-events ../../shared-events

# Ensure wrapper is executable inside the Linux build stage
RUN chmod +x ./mvnw

# Cache Maven dependencies before copying application sources
RUN ./mvnw dependency:go-offline -B

COPY backend-services/analytics-service/src src

RUN ./mvnw -DskipTests package

FROM eclipse-temurin:21-jre
WORKDIR /app

COPY --from=build /app/target/*.jar app.jar

ENTRYPOINT ["java", "-jar", "app.jar"]
