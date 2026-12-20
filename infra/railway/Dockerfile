FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY apps/admin-api/pom.xml .
COPY apps/admin-api/src src
RUN mvn -B -ntp package

FROM eclipse-temurin:21-jre-noble
RUN apt-get update && apt-get install -y --no-install-recommends postgresql-client fonts-dejavu-core tesseract-ocr tesseract-ocr-eng && rm -rf /var/lib/apt/lists/* \
    && useradd --system --uid 10001 --create-home hexxon
WORKDIR /opt/hexxon
COPY infra/railway/instalar-ia infra/railway/voz.py ./ia/
RUN apt-get update && apt-get install -y --no-install-recommends python3-venv curl libgomp1 libopenblas0-pthread && rm -rf /var/lib/apt/lists/* \
    && sh ia/instalar-ia
COPY --from=build /build/target/admin-api-*.jar ./app.jar
COPY infra/postgres/migrations ./migrations
COPY infra/postgres/testes/perfil.sql .
COPY --chmod=755 infra/railway/migrar infra/railway/iniciar ./
USER hexxon
CMD ["/opt/hexxon/iniciar"]
