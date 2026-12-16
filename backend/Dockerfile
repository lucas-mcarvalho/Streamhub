FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
# primeiro só os pom (as dependências ficam em cache enquanto eles não mudam)
COPY pom.xml .
COPY core/pom.xml core/
COPY streaming/pom.xml streaming/
COPY downloads/pom.xml downloads/
COPY app/pom.xml app/
RUN mvn -q -B dependency:go-offline -DexcludeGroupIds=com.streamhub || true
COPY core core
COPY streaming streaming
COPY downloads downloads
COPY app app
RUN mvn -q -B -DskipTests package

FROM eclipse-temurin:21-jre
# drivers VAAPI (GPU Intel e AMD); só são usados se o contêiner receber /dev/dri (docker-compose.gpu.yml)
RUN apt-get update && apt-get install -y --no-install-recommends ffmpeg intel-media-va-driver mesa-va-drivers && rm -rf /var/lib/apt/lists/*
WORKDIR /app
COPY --from=build /app/app/target/*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
