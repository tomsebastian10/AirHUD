# AirHUD - Touchless Gesture Virtual OS
# Author: Tom Sebastian
# Register Number: 2117250020487

FROM maven:3.9-eclipse-temurin-21

LABEL org.opencontainers.image.title="AirHUD Java Build & Verification"
LABEL org.opencontainers.image.authors="Tom Sebastian (2117250020487)"

WORKDIR /app

# Install Python 3 for bridge syntax verification alongside Maven/JDK 21
RUN apt-get update \
    && apt-get install -y --no-install-recommends python3 \
    && rm -rf /var/lib/apt/lists/*

# Cache dependencies first for fast incremental container rebuilds
COPY pom.xml ./
RUN mvn -B -q dependency:go-offline

# Copy Java source, Python MediaPipe bridge, and launch scripts
COPY src ./src
COPY bridge ./bridge
COPY run-airhud.sh README_JAVA.md ./

# Enforce -Xlint:all -Werror Java compilation and Python bridge syntax verification
RUN mvn -B clean compile \
    && mvn -B -q dependency:build-classpath -Dmdep.outputFile=target/classpath.txt \
    && python3 -m py_compile bridge/hand_bridge.py

CMD ["sh", "-c", "echo 'AirHUD build verified (Java 21 -Werror + Python bridge). Run locally with webcam/MPRIS via ./run-airhud.sh.' && java -version"]

