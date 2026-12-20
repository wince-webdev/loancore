# Image multi-étapes : build avec JDK 25, exécution avec JRE 25 (plus légère).
FROM eclipse-temurin:25-jdk AS build
WORKDIR /app
COPY .mvn .mvn
COPY mvnw mvnw.cmd pom.xml ./
# Téléchargement des dépendances (réseau requis une fois) puis build hors ligne.
RUN chmod +x mvnw && ./mvnw -B -ntp dependency:go-offline
COPY src src
RUN ./mvnw -B -ntp -o package -DskipTests

FROM eclipse-temurin:25-jre
WORKDIR /app
# curl pour le healthcheck + utilisateur non-root (moindre privilège).
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && useradd -m loancore
USER loancore
COPY --from=build /app/target/loancore-0.0.1-SNAPSHOT.jar app.jar
EXPOSE 8081
HEALTHCHECK --interval=30s --timeout=5s --start-period=40s --retries=3 \
  CMD curl -fsS http://localhost:8081/actuator/health/liveness || exit 1
ENTRYPOINT ["java","-XX:MaxRAMPercentage=75","-jar","/app/app.jar"]
