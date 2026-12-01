# MindScan v6.0 — AI-Powered Stress Monitoring System

**College Mini-Project | Department of Computer Technology | YCCE Nagpur**

---

## What This Project Does

MindScan is a 3-component system that predicts a user's stress level (Low / Medium / High) and shows a mental health score (0–100) based on:

- **Real passive data** — screen time, per-app usage (Instagram, YouTube, TikTok, WhatsApp etc.) collected automatically from the Android device using `UsageStatsManager`
- **Manual inputs** — sleep hours, sleep quality, mental fatigue, physical activity, caffeine intake
- **AI prediction** — a 6-model weighted ML ensemble trained on two public datasets

The dashboard shows:
- A mental health score out of 100 with Low / Medium / High badge
- A 7-day trend line chart showing whether stress is improving or worsening
- Per-app usage breakdown with overuse warnings
- AI-generated insight and personalised recommendations

---

## Architecture

```
Android App (Kotlin)
    │
    │  JWT Bearer token
    │  REST/JSON
    ▼
Spring Boot Backend (Java 17)  ──►  MySQL 8 (mindscan_db)
    │
    │  REST/JSON
    ▼
Python FastAPI ML Service (port 8000)
    └── 6-model ensemble: ANN + XGBoost + LightGBM + GBM + RF + ExtraTrees
```

---

## Tech Stack

| Layer       | Technology                                              |
|-------------|----------------------------------------------------------|
| Android     | Kotlin, Retrofit2, MPAndroidChart, WorkManager, DataStore |
| Backend     | Java 17, Spring Boot 3.2, Spring Security, JWT, JPA/MySQL |
| ML Service  | Python 3.11, FastAPI, scikit-learn, XGBoost, LightGBM, Keras |
| Database    | MySQL 8.0 (Docker)                                      |
| Infra       | Docker Compose                                          |

---

## ML Model — Honest Description

The ensemble predicts stress from **screen time, sleep, mental fatigue, physical activity, and phone-before-sleep behaviour**. It is trained on two public datasets:

- `Sleep_health_and_lifestyle_dataset.csv` (374 rows) — sleep and lifestyle data
- `sleep_mobile_stress_dataset_15000.csv` (15,000 rows) — digital behaviour + stress scores

**Training method:** Continuous stress scores are binned into Low/Medium/High using 30th/70th percentile splits. Class weights (Medium: 1.5×) handle imbalance. No synthetic data.

**Ensemble accuracy:** ~88.7% on held-out test set (5-fold CV mean: 88.4%)

**Per-app social media analysis** (`/social-impact` endpoint) uses evidence-based risk weights derived from published literature on social media and stress (Instagram: 7.5×, TikTok: 7.5×, etc.). This is rule-based, not ML-predicted.

---

## Quick Start

### 1. Train the ML models (first time only)
```bash
cd ml_service
pip install -r requirements.txt
# Place datasets in ml_service/ folder
python train_model.py
```

### 2. Start all services
```bash
docker-compose up --build
```

Services:
- MySQL → `localhost:3306`
- ML Service → `http://localhost:8000`
- Backend → `http://localhost:8080`

### 3. Android setup
In `ApiClient.kt`, set `BASE_URL`:
```kotlin
// Emulator:
const val BASE_URL = "http://10.0.2.2:8080/"

// Physical device (replace with your PC's LAN IP):
const val BASE_URL = "http://192.168.x.x:8080/"
```

Build and run in Android Studio (min SDK 26 / Android 8.0).

Grant **Usage Access** permission when prompted on first launch.

---

## Project Structure

```
MindScan/
├── docker-compose.yml
├── android/          — Kotlin Android app
├── backend/          — Spring Boot REST API
└── ml_service/       — FastAPI ML prediction service
```

---

## API Endpoints

| Method | Path                    | Auth   | Description                        |
|--------|-------------------------|--------|------------------------------------|
| POST   | `/api/auth/register`    | Public | Register, returns JWT              |
| POST   | `/api/auth/login`       | Public | Login, returns JWT                 |
| POST   | `/api/auth/consent`     | JWT    | Accept data consent                |
| POST   | `/api/stress/predict`   | JWT    | Run stress prediction              |
| GET    | `/api/stress/history`   | JWT    | Get user's stress history          |
| GET    | `/api/stress/stats`     | JWT    | Summary stats                      |
| POST   | `/api/behavior/sync`    | JWT    | Sync app usage data                |
| POST   | `/predict`              | None   | ML service: stress prediction      |
| POST   | `/social-impact`        | None   | ML service: per-app stress impact  |

---

## Known Limitations

- The ML model does not have Instagram/TikTok hours as training features (these datasets don't include per-app data). Per-app stress analysis uses research-based weights, not ML.
- Docker Compose is for local development only. Not configured for cloud deployment.
- JWT secret is set via environment variable — change `JWT_SECRET` before any public demo.

---

## Contributors

Built by students of Dept. of Computer Technology, YCCE Nagpur  
Faculty Guide: Prof. Piyush Ingole
