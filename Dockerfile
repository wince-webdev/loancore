# Image multi-étapes : build avec JDK 25, exécution avec JRE 25 (plus légère).
FROM eclipse-temurin:25-jdk AS build
WORKDIR /app
COPY mvnw mvnw.cmd pom.xml ./
COPY .mvn .mvn
RUN ./mvnw -q -o dependency:go-offline
COPY src src
RUN ./mvnw -q -o package -DskipTests

FROM eclipse-temurin:25-jre
WORKDIR /app
# Utilisateur non-root : moindre privilège si l'application est compromise.
RUN useradd -m loancore
USER loancore
COPY --from=build /app/target/loancore-0.0.1-SNAPSHOT.jar app.jar
EXPOSE 8081
HEALTHCHECK --interval=30s --timeout=5s --start-period=40s --retries=3 \
  CMD curl -f http://localhost:8081/actuator/health/liveness || exit 1
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75","-jar","/app/app.jar"]
