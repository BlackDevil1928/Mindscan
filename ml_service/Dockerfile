# MindScan ML Service — Docker image (production-ready)
FROM python:3.11-slim

WORKDIR /app

# libgomp1 needed by LightGBM; curl for HEALTHCHECK
RUN apt-get update && apt-get install -y --no-install-recommends \
    libgomp1 curl \
    && rm -rf /var/lib/apt/lists/*

# Install Python dependencies
COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

# Copy source
COPY app.py .

# Copy pre-trained model artefacts (run train_model.py first)
COPY *.pkl* ./
COPY *.keras* ./
# Ignore missing .json/.png files gracefully
COPY *.json* ./2>/dev/null || true

# Non-root user for security
RUN useradd -m appuser && chown -R appuser /app
USER appuser

EXPOSE 8000

HEALTHCHECK --interval=30s --timeout=10s --start-period=90s \
    CMD curl -f http://localhost:8000/health || exit 1

CMD ["uvicorn", "app:app", "--host", "0.0.0.0", "--port", "8000", "--workers", "1"]
