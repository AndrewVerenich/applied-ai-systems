FROM eclipse-temurin:21-jre-alpine
RUN apk add --no-cache wget
WORKDIR /app
COPY build/libs/faq-assistant.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
