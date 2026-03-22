# Use a multi-arch Java runtime so the image can be built natively on both
# amd64 and arm64 hosts.
FROM eclipse-temurin:17-jre

# Create an app directory in the container
WORKDIR /app

# Copy the compiled Java application (JAR file) into the app directory
COPY build/libs/peter-clemenza-1.0-SNAPSHOT.jar /app/app.jar

# Override the base image entrypoint. The Temurin base image injects
# /__cacert_entrypoint.sh, and in this environment that wrapper fails to exec.
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
