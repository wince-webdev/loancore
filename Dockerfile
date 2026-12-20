# Image multi-étapes : build avec Maven + JDK 25, exécution avec JRE 25.
#
# Le stage de build utilise l'image officielle Maven : `mvn` y est déjà
# installé. C'est volontaire : `mvnw` (distributionType only-script) doit
# télécharger Maven avec curl/wget/unzip, absents de l'image JDK nue - ce qui
# faisait échouer le build Docker en CI (aucun cache de couches).
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /app
COPY pom.xml ./
# Téléchargement des dépendances (réseau requis une fois) puis build hors ligne.
RUN mvn -B -ntp dependency:go-offline
COPY src src
RUN mvn -B -ntp -o package -DskipTests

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
