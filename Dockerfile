FROM eclipse-temurin:21-jdk-alpine@sha256:c07bb82e004a166b5d3d63b84ad70e2e822f228505e2e0c0b8dfdc2890d22f13 AS build
WORKDIR /app
COPY src/ src/
RUN javac --release 21 -d classes src/*.java

FROM build AS test
COPY test/ test/
RUN javac --release 21 -cp classes -d classes test/*.java
ENTRYPOINT ["java", "-XX:+UseSerialGC", "-XX:ActiveProcessorCount=1", "-Xms8m", "-Xmx32m", "-Xss256k", "-cp", "/app/classes", "IntegrationTest"]

FROM eclipse-temurin:21-jre-alpine@sha256:5d7689f47d670aca766b9503a70bccc2d73b4eb9221ae8f714ae958313c4ce70
WORKDIR /app
COPY --from=build /app/classes /app/classes
ENTRYPOINT ["java", "-XX:+UseSerialGC", "-XX:ActiveProcessorCount=1", "-Xms8m", "-Xmx32m", "-Xss256k", "-cp", "/app/classes", "Lab"]
CMD ["node"]
