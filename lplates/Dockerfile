FROM eclipse-temurin:21-jre-jammy

RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --gid 10001 lplates \
    && useradd --uid 10001 --gid lplates --no-create-home lplates \
    && mkdir -p /app /data/uploads \
    && chown -R lplates:lplates /app /data

WORKDIR /app
COPY --chown=lplates:lplates target/lplates-0.0.1-SNAPSHOT.jar app.jar
USER lplates
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
