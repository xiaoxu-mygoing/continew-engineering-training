FROM eclipse-temurin:21-jre-jammy

RUN apt-get update \
    && apt-get install -y --no-install-recommends python3 python3-venv \
    && rm -rf /var/lib/apt/lists/* \
    && python3 -m venv /opt/rag

WORKDIR /app
COPY training-rag/requirements.txt /app/training-rag/requirements.txt
RUN /opt/rag/bin/pip install --no-cache-dir -r /app/training-rag/requirements.txt
COPY training-rag/worker.py /app/training-rag/worker.py
COPY docker/training-rag/readiness.py /app/readiness.py
COPY continew-server/target/continew-admin.jar /app/continew-admin.jar
ENTRYPOINT ["java", "-Dp6spy.config.filter=true", "-Dp6spy.config.exclude=training_document", "-jar", "/app/continew-admin.jar"]
