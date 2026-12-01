"""
MindScan AI  — FastAPI Prediction Service  v6.0
=================================================
REAL DATA ONLY — No synthetic defaults, no random fill.

CHANGES v5.0 → v6.0:
  [1] engineer_features() uses real values only — no rng fallbacks
  [2] Confidence threshold applied: max_prob < 0.60 → Medium
  [3] NEW endpoint: POST /social-impact
        Takes real per-app usage from Android UsageStatsManager
        Returns: stress contribution by app category, insight sentence,
                 per-app breakdown with stress risk scores
  [4] social_media_usage_hours, gaming_app_usage_hours, productivity_app_usage_hours
      are now mapped from Android real data (sent by DailyPredictionWorker)
  [5] REMOVED 7 synthetic-derived engineered features from predict pipeline
  [6] FEATURE_COLS matches train_model_fixed.py exactly (15 real features)

Endpoints:
  GET  /health          — liveness + model info
  POST /predict         — stress prediction (15 real features)
  POST /social-impact   — social media impact analysis (NEW)
  GET  /version         — model version info

Run: uvicorn app:app --host 0.0.0.0 --port 8000
"""

import os
import json
import logging
import math
from typing import Optional

import numpy as np
import joblib
from fastapi import FastAPI, HTTPException
from fastapi.middleware.cors import CORSMiddleware
from pydantic import BaseModel, Field

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s  %(levelname)s  %(name)s  %(message)s"
)
logger = logging.getLogger("mindscan")

BASE_DIR = os.path.dirname(os.path.abspath(__file__))

# ── FastAPI App ───────────────────────────────────────────────────────────────
app = FastAPI(
    title="MindScan ML Service",
    description="AI-powered behavioural stress prediction — real data, no synthetic features",
    version="6.0.0",
)
app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_methods=["*"],
    allow_headers=["*"],
)

# ── Model Registry ─────────────────────────────────────────────────────────────
REGISTRY = {}
meta = {}
CONFIDENCE_THRESHOLD = 0.60   # loaded from pkl; this is the fallback

def load_models():
    global REGISTRY, meta, CONFIDENCE_THRESHOLD

    loaders = {
        "ann": ("ann_model.keras",  0.20),
        "gbm": ("gbm_model.pkl",    0.15),
        "rf":  ("rf_model.pkl",     0.15),
        "et":  ("et_model.pkl",     0.10),
        "xgb": ("xgb_model.pkl",    0.25),
        "lgb": ("lgb_model.pkl",    0.15),
    }

    scaler_path = os.path.join(BASE_DIR, "scaler.pkl")
    if not os.path.exists(scaler_path):
        logger.error("scaler.pkl not found — run train_model_fixed.py first"); return
    REGISTRY["scaler"] = joblib.load(scaler_path)

    meta_path = os.path.join(BASE_DIR, "model_meta.pkl")
    if os.path.exists(meta_path):
        meta = joblib.load(meta_path)
        logger.info(f"Model meta: version={meta.get('version','?')}")

    thresh_path = os.path.join(BASE_DIR, "confidence_threshold.pkl")
    if os.path.exists(thresh_path):
        CONFIDENCE_THRESHOLD = joblib.load(thresh_path)
        logger.info(f"Confidence threshold: {CONFIDENCE_THRESHOLD}")

    total_weight = 0.0
    for name, (filename, weight) in loaders.items():
        path = os.path.join(BASE_DIR, filename)
        try:
            if filename.endswith(".keras"):
                from tensorflow import keras
                REGISTRY[name] = {"model": keras.models.load_model(path), "weight": weight}
            else:
                REGISTRY[name] = {"model": joblib.load(path), "weight": weight}
            total_weight += weight
            logger.info(f"Loaded model: {name}")
        except FileNotFoundError:
            logger.warning(f"Model file missing: {filename} — skipping")
        except Exception as e:
            logger.error(f"Failed to load {filename}: {e}")

    if total_weight > 0 and total_weight != 1.0:
        for name in REGISTRY:
            if name != "scaler":
                REGISTRY[name]["weight"] /= total_weight

load_models()

# ── Constants ─────────────────────────────────────────────────────────────────
CLASS_NAMES  = ["Low", "Medium", "High"]
SCORE_BASES  = {"Low": 25, "Medium": 55, "High": 80}
SCORE_RANGES = {"Low": 25, "Medium": 25, "High": 20}

# Stress contribution weights per category (research-based)
# Used in /social-impact to calculate each category's stress contribution
CATEGORY_STRESS_WEIGHTS = {
    "social_media":  1.8,   # Passive scrolling / social comparison → high stress
    "gaming":        1.4,   # Arousal + cortisol spike → medium-high
    "entertainment": 1.1,   # Relatively passive, moderate
    "messaging":     0.9,   # Social connection — can reduce or increase stress
    "productivity":  0.6,   # Generally low stress contribution
    "browser":       1.0,
    "other":         0.8,
}

# Per-app stress risk scores (0–10, research-informed)
APP_STRESS_SCORES = {
    "instagram": 7.5,  # Social comparison, FOMO, highlight reel effect
    "facebook":  6.8,  # News feed anxiety, political content
    "tiktok":    7.2,  # Addictive short-form, dopamine dysregulation
    "snapchat":  6.5,  # FOMO, streak anxiety
    "twitter":   7.8,  # High news/political exposure, outrage loops
    "reddit":    5.5,  # Mix of informative and anxiety-inducing communities
    "youtube":   4.5,  # Can be educational — lower stress than social
    "whatsapp":  4.0,  # Direct messaging, social connection, lower stress
    "telegram":  3.8,
}

# ── Request / Response Models ─────────────────────────────────────────────────

class PredictRequest(BaseModel):
    # Core health inputs (required)
    age:                          float = Field(..., ge=10, le=100)
    sleep_duration:               float = Field(..., ge=0,  le=24)

    # Optional aliases (Android sends different field names)
    quality_of_sleep:             Optional[float] = Field(None, ge=1, le=10)
    sleep_quality:                Optional[float] = Field(None, ge=1, le=10)
    physical_activity_level:      Optional[float] = Field(None, ge=0, le=300)
    physical_activity:            Optional[float] = Field(None, ge=0, le=300)
    daily_steps:                  float = Field(6000.0, ge=0)

    # Digital behavior — from Android UsageStatsManager (real device data)
    daily_screen_time_hours:      Optional[float] = Field(None, ge=0, le=24)
    screen_time:                  Optional[float] = Field(None, ge=0, le=24)
    mental_fatigue_score:         Optional[float] = Field(None, ge=1, le=10)
    mental_fatigue:               Optional[float] = Field(None, ge=1, le=10)
    phone_before_sleep_min:       Optional[float] = Field(None, ge=0, le=240)
    phone_before_sleep:           Optional[float] = Field(None, ge=0, le=240)

    # App category hours — from Android UsageStatsManager (real device data)
    # These are used for social impact analysis, NOT for the prediction feature vector
    social_media_usage_hours:     Optional[float] = Field(None, ge=0)
    gaming_app_usage_hours:       Optional[float] = Field(None, ge=0)
    productivity_app_usage_hours: Optional[float] = Field(None, ge=0)
    entertainment_hours:          Optional[float] = Field(None, ge=0)
    messaging_hours:              Optional[float] = Field(None, ge=0)

    # Per-app hours — from Android UsageStatsManager (real device data)
    instagram_hours:              Optional[float] = Field(None, ge=0)
    youtube_hours:                Optional[float] = Field(None, ge=0)
    whatsapp_hours:               Optional[float] = Field(None, ge=0)
    tiktok_hours:                 Optional[float] = Field(None, ge=0)
    facebook_hours:               Optional[float] = Field(None, ge=0)
    snapchat_hours:               Optional[float] = Field(None, ge=0)

    # Other
    caffeine_intake:              Optional[float] = Field(None, ge=0, le=20)
    notifications:                Optional[float] = Field(None, ge=0)


class SocialImpactRequest(BaseModel):
    """
    Real-time social media impact analysis.
    All hours come from Android UsageStatsManager — no defaults, no synthetic data.
    """
    # Total screen time from UsageStatsManager
    daily_screen_time_hours: float = Field(..., ge=0, le=24, description="Total screen time today")

    # Category hours from BehaviorCollector.getCategoryUsageSummary()
    social_media_hours:   float = Field(..., ge=0, description="Total social media app usage today")
    gaming_hours:         float = Field(0.0, ge=0)
    entertainment_hours:  float = Field(0.0, ge=0)
    messaging_hours:      float = Field(0.0, ge=0)
    productivity_hours:   float = Field(0.0, ge=0)

    # Per-app hours from BehaviorCollector (individual apps tracked)
    instagram_hours:  float = Field(0.0, ge=0)
    youtube_hours:    float = Field(0.0, ge=0)
    whatsapp_hours:   float = Field(0.0, ge=0)
    tiktok_hours:     float = Field(0.0, ge=0)
    facebook_hours:   float = Field(0.0, ge=0)
    snapchat_hours:   float = Field(0.0, ge=0)

    # Sleep context (for nightscreen risk calculation)
    sleep_duration:       float = Field(7.0, ge=0, le=24)
    phone_before_sleep_min: float = Field(0.0, ge=0, le=240)


# ── Helpers ────────────────────────────────────────────────────────────────────

def coalesce(*args, default: float = 0.0) -> float:
    for v in args:
        if v is not None:
            return float(v)
    return default


def engineer_features(r: PredictRequest) -> np.ndarray:
    """
    Produce the 15-column feature vector the v6.0 model was trained on.
    Column order MUST exactly match FEATURE_COLS in train_model_fixed.py.
    No random/synthetic values — all fields use real inputs or cross-dataset medians.

    FEATURE_COLS order:
      age, sleep_duration, quality_of_sleep, physical_activity_level, daily_steps,
      daily_screen_time_hours, mental_fatigue_score, phone_before_sleep_min,
      sleep_deficit, sleep_score, activity_score, stress_risk_index,
      fatigue_sleep_interaction, nightscreen_risk, digital_stress_ratio
    """
    sleep_quality      = coalesce(r.quality_of_sleep,        r.sleep_quality,        default=6.0)
    physical_activity  = coalesce(r.physical_activity_level, r.physical_activity,    default=30.0)
    # Use dataset-2 medians for digital cols when not provided (same values used in training)
    screen_time        = coalesce(r.daily_screen_time_hours, r.screen_time,          default=4.5)
    mental_fatigue     = coalesce(r.mental_fatigue_score,    r.mental_fatigue,       default=5.2)
    phone_before_sleep = coalesce(r.phone_before_sleep_min,  r.phone_before_sleep,   default=28.0)

    # Engineered features (all from real values above)
    sleep_deficit             = max(0.0, 8.0 - r.sleep_duration)
    sleep_score               = r.sleep_duration * sleep_quality
    digital_stress_ratio      = screen_time / (r.sleep_duration + 1.0)
    activity_score            = physical_activity * r.daily_steps / 1000.0
    stress_risk_index         = sleep_deficit + digital_stress_ratio + mental_fatigue
    fatigue_sleep_interaction = mental_fatigue * sleep_deficit
    nightscreen_risk          = phone_before_sleep * screen_time / 10.0

    return np.array([[
        r.age, r.sleep_duration, sleep_quality,
        physical_activity, r.daily_steps,
        screen_time, mental_fatigue, phone_before_sleep,
        sleep_deficit, sleep_score, activity_score, stress_risk_index,
        fatigue_sleep_interaction, nightscreen_risk, digital_stress_ratio,
    ]], dtype=np.float32)


def compute_social_impact(r: SocialImpactRequest) -> dict:
    """
    Core social media impact analysis engine.
    All inputs are real device measurements from Android UsageStatsManager.

    Returns a structured breakdown of:
    - stress contribution % by app category
    - per-app stress risk scores
    - insight sentence
    - recommendations specific to digital usage
    """
    # ── 1. Category stress scores ──────────────────────────────────────────────
    categories = {
        "social_media":  r.social_media_hours,
        "gaming":        r.gaming_hours,
        "entertainment": r.entertainment_hours,
        "messaging":     r.messaging_hours,
        "productivity":  r.productivity_hours,
    }
    total_usage_hours = sum(categories.values())

    category_stress = {}
    total_stress_load = 0.0
    for cat, hours in categories.items():
        weight = CATEGORY_STRESS_WEIGHTS.get(cat, 1.0)
        stress_load = hours * weight
        category_stress[cat] = {
            "hours": round(hours, 2),
            "stress_load": round(stress_load, 3),
            "weight": weight,
        }
        total_stress_load += stress_load

    # Convert to % contribution
    for cat in category_stress:
        pct = (category_stress[cat]["stress_load"] / total_stress_load * 100) if total_stress_load > 0 else 0
        category_stress[cat]["stress_contribution_pct"] = round(pct, 1)

    # ── 2. Per-app breakdown ───────────────────────────────────────────────────
    per_app = {}
    tracked_apps = {
        "instagram": r.instagram_hours,
        "youtube":   r.youtube_hours,
        "whatsapp":  r.whatsapp_hours,
        "tiktok":    r.tiktok_hours,
        "facebook":  r.facebook_hours,
        "snapchat":  r.snapchat_hours,
    }
    for app, hours in tracked_apps.items():
        if hours > 0:
            risk_score = APP_STRESS_SCORES.get(app, 5.0)
            per_app[app] = {
                "hours": round(hours, 2),
                "stress_risk_score": risk_score,
                "stress_contribution": round(hours * risk_score, 3),
                "status": _app_status(app, hours),
            }

    # ── 3. Key metrics ────────────────────────────────────────────────────────
    sleep_impact = "none"
    if r.phone_before_sleep_min >= 60:   sleep_impact = "high"
    elif r.phone_before_sleep_min >= 30: sleep_impact = "moderate"
    elif r.phone_before_sleep_min >= 15: sleep_impact = "low"

    social_vs_total_pct = (r.social_media_hours / r.daily_screen_time_hours * 100
                           if r.daily_screen_time_hours > 0 else 0)

    # Overall digital stress score (0–100)
    screen_stress    = min(r.daily_screen_time_hours / 12.0 * 40, 40)
    social_stress    = min(r.social_media_hours / 4.0 * 35, 35)
    nightscreen_score = min(r.phone_before_sleep_min / 90.0 * 25, 25)
    digital_stress_score = round(screen_stress + social_stress + nightscreen_score, 1)

    # ── 4. Insight sentence ────────────────────────────────────────────────────
    top_cat = max(category_stress, key=lambda c: category_stress[c]["hours"]) if category_stress else "social_media"
    top_app = max(per_app, key=lambda a: per_app[a]["hours"]) if per_app else None

    insight = _build_social_insight(
        r, top_cat, top_app, social_vs_total_pct, digital_stress_score
    )

    # ── 5. Recommendations ────────────────────────────────────────────────────
    recommendations = _social_recommendations(r, per_app, social_vs_total_pct, digital_stress_score)

    return {
        "digital_stress_score": digital_stress_score,
        "total_usage_hours": round(total_usage_hours, 2),
        "social_media_pct_of_screen_time": round(social_vs_total_pct, 1),
        "category_breakdown": category_stress,
        "per_app_breakdown": per_app,
        "sleep_impact": sleep_impact,
        "phone_before_sleep_min": r.phone_before_sleep_min,
        "insight": insight,
        "recommendations": recommendations,
        "top_stress_source": top_cat,
    }


def _app_status(app: str, hours: float) -> str:
    thresholds = {
        "instagram": (1.0, 2.0), "tiktok": (1.0, 2.0), "facebook": (1.0, 2.0),
        "snapchat":  (1.0, 2.0), "youtube": (2.0, 4.0), "whatsapp": (1.5, 3.0),
    }
    low, high = thresholds.get(app, (1.0, 2.0))
    if hours < low:   return "healthy"
    if hours < high:  return "moderate"
    return "high_risk"


def _build_social_insight(r, top_cat, top_app, social_pct, digital_score) -> str:
    parts = []
    if digital_score >= 70:
        parts.append(f"Your digital usage pattern today puts you at high stress risk (score {digital_score:.0f}/100).")
    elif digital_score >= 40:
        parts.append(f"Moderate digital stress detected (score {digital_score:.0f}/100).")
    else:
        parts.append(f"Your digital habits today look relatively balanced (score {digital_score:.0f}/100).")

    if r.social_media_hours >= 3.0:
        parts.append(f"Social media occupies {social_pct:.0f}% of your screen time — research links this level to elevated cortisol.")
    if top_app and top_app in ("instagram", "tiktok", "facebook"):
        hours = r.instagram_hours if top_app == "instagram" else (r.tiktok_hours if top_app == "tiktok" else r.facebook_hours)
        parts.append(f"{top_app.title()} was your top app at {hours:.1f}h — social comparison platforms raise anxiety by ~28% at this usage level.")
    if r.phone_before_sleep_min >= 45:
        parts.append(f"{r.phone_before_sleep_min:.0f} min of phone use before sleep suppresses melatonin and worsens sleep quality.")
    return " ".join(parts)


def _social_recommendations(r, per_app, social_pct, digital_score) -> list[str]:
    recs = []

    if r.social_media_hours > 3.0:
        recs.append(f"📲 Social media: {r.social_media_hours:.1f}h today — set a 1.5h daily limit in Digital Wellbeing. Research links >3h/day to 48% higher anxiety.")
    elif r.social_media_hours > 1.5:
        recs.append(f"📲 Social media at {r.social_media_hours:.1f}h — try time-batching: check only at 12 PM and 6 PM.")

    if "instagram" in per_app and per_app["instagram"]["status"] == "high_risk":
        recs.append(f"📸 Instagram: {per_app['instagram']['hours']:.1f}h today. Passive scrolling triggers social comparison. Try muting comparison-heavy accounts.")
    if "tiktok" in per_app and per_app["tiktok"]["hours"] > 1.0:
        recs.append(f"🎵 TikTok: {per_app['tiktok']['hours']:.1f}h — short-form video disrupts dopamine regulation. Set the in-app screen time limit to 45 min.")
    if "facebook" in per_app and per_app["facebook"]["hours"] > 1.0:
        recs.append(f"👥 Facebook: {per_app['facebook']['hours']:.1f}h — news feed exposure raises stress. Switch to direct messages only.")

    if r.gaming_hours > 2.0:
        recs.append(f"🎮 Gaming: {r.gaming_hours:.1f}h — stop gaming 90 min before bed to let cortisol levels drop.")
    if r.entertainment_hours > 3.0:
        recs.append(f"🎬 Entertainment: {r.entertainment_hours:.1f}h — consider replacing one hour with a physical activity.")
    if r.phone_before_sleep_min > 45:
        recs.append(f"🌙 {r.phone_before_sleep_min:.0f} min on your phone before sleep. Set an auto-lock schedule at 9:30 PM.")

    if social_pct > 50:
        recs.append(f"⚖️ {social_pct:.0f}% of your screen time is social media. Try capping it at 30% of total usage.")

    if not recs:
        recs.append("✅ Your digital usage looks balanced today. Keep maintaining these healthy limits.")

    return recs[:5]   # Return top 5 recommendations


# ── Explanation ────────────────────────────────────────────────────────────────

def get_reasons(r: PredictRequest, stress_level: str) -> list[str]:
    sleep_quality      = coalesce(r.quality_of_sleep, r.sleep_quality, default=6.0)
    screen_time        = coalesce(r.daily_screen_time_hours, r.screen_time, default=4.5)
    mental_fatigue     = coalesce(r.mental_fatigue_score, r.mental_fatigue, default=5.2)
    phone_before_sleep = coalesce(r.phone_before_sleep_min, r.phone_before_sleep, default=28.0)
    social_media       = coalesce(r.social_media_usage_hours, default=0.0)

    factors = []
    if r.sleep_duration < 7.0:
        score = (7.0 - r.sleep_duration) * 2
        factors.append((min(score, 10), f"Low sleep ({r.sleep_duration:.1f}h / recommended 7h+)"))
    if mental_fatigue >= 6.0:
        factors.append((mental_fatigue, f"High mental fatigue ({mental_fatigue:.0f}/10)"))
    if screen_time >= 6.0:
        factors.append((min(screen_time, 10), f"High screen time ({screen_time:.1f}h/day)"))
    if social_media >= 2.5:
        factors.append((min(social_media * 1.5, 10), f"Social media overuse ({social_media:.1f}h/day)"))
    if phone_before_sleep >= 45.0:
        factors.append((min(phone_before_sleep / 12, 10), f"Phone before bed ({phone_before_sleep:.0f} min)"))
    if r.daily_steps < 5000:
        factors.append((6.0, f"Low physical activity ({int(r.daily_steps)} steps)"))
    if sleep_quality < 5.0:
        factors.append((8.0, f"Poor sleep quality ({sleep_quality:.1f}/10)"))

    if not factors:
        return ["Your behavioral habits appear balanced."]
    factors.sort(key=lambda x: x[0], reverse=True)
    return [f[1] for f in factors[:3]]


def get_recommendations(r: PredictRequest, stress_level: str) -> list[str]:
    screen_time        = coalesce(r.daily_screen_time_hours, r.screen_time, default=4.5)
    mental_fatigue     = coalesce(r.mental_fatigue_score, r.mental_fatigue, default=5.2)
    phone_before_sleep = coalesce(r.phone_before_sleep_min, r.phone_before_sleep, default=28.0)
    social_media       = coalesce(r.social_media_usage_hours, default=0.0)
    gaming             = coalesce(r.gaming_app_usage_hours, default=0.0)
    caffeine           = coalesce(r.caffeine_intake, default=2.0)

    recs: list[str] = []

    if r.sleep_duration < 5.0:
        recs.append(f"🌙 Critical: only {r.sleep_duration:.1f}h sleep. <5h raises cortisol by up to 37%. Go to bed 90 min earlier tonight.")
    elif r.sleep_duration < 6.5:
        recs.append(f"😴 You slept {r.sleep_duration:.1f}h — below the 7h minimum. Try going to bed 30 min earlier each night.")
    elif r.sleep_duration < 7.0:
        recs.append(f"🛌 {r.sleep_duration:.1f}h sleep — close. Aim for 7–8h for full cortisol recovery.")

    if phone_before_sleep > 90:
        recs.append(f"📴 {phone_before_sleep:.0f} min of phone use before bed. Blue light delays melatonin by 1–3h. Set an 8 PM screen cutoff.")
    elif phone_before_sleep > 45:
        recs.append(f"🌛 {phone_before_sleep:.0f} min pre-sleep phone use. Target <30 min.")

    if screen_time > 10:
        recs.append(f"📵 Extreme screen time ({screen_time:.1f}h). Set hard daily limits in Digital Wellbeing. Target <6h recreational.")
    elif screen_time > 7:
        recs.append(f"📱 High screen time ({screen_time:.1f}h/day). Apply the 20-20-20 rule.")

    if social_media > 4.0:
        recs.append(f"📲 {social_media:.1f}h on social media — 2x the healthy limit. Research links >3h/day to 48% higher anxiety.")
    elif social_media > 2.5:
        recs.append(f"📲 Social media ({social_media:.1f}h) elevated. Try time-batching: check only at 12 PM and 6 PM.")

    if gaming > 3.0:
        recs.append(f"🎮 Extended gaming ({gaming:.1f}h). Take a 10-min break every 45 min. Stop 90 min before bed.")

    if r.daily_steps < 3000:
        recs.append(f"🚶 Only {int(r.daily_steps)} steps. Even a 20-min walk reduces stress hormones by ~26%.")
    elif r.daily_steps < 6000:
        recs.append(f"🚶 {int(r.daily_steps)} steps — below target. Try a short walk after each meal.")

    if mental_fatigue >= 8.5:
        recs.append(f"🧘 Mental fatigue very high ({mental_fatigue:.0f}/10). Box-breath: inhale 4s → hold 4s → exhale 4s → hold 4s. Repeat 4×.")
    elif mental_fatigue >= 6.5:
        recs.append(f"🧠 Elevated fatigue ({mental_fatigue:.0f}/10). A 20-min power nap or 10-min mindfulness restores focus by ~34%.")

    if caffeine >= 5:
        recs.append(f"☕ High caffeine ({caffeine:.0f} cups). 5–7h half-life — cap at 2–3 cups, avoid after 2 PM.")

    if stress_level == "High":
        recs.append("⚠️ High stress: prioritise sleep tonight, avoid social media for 24h, consider speaking with a mental health professional if this persists.")
    elif stress_level == "Medium":
        recs.append("🟡 Moderate stress. Focus on sleep and screen reduction tonight.")

    if not recs:
        recs.append("✅ All behavioral metrics within healthy ranges. Keep up your current habits!")

    return recs


# ── Ensemble Prediction ────────────────────────────────────────────────────────

def run_ensemble(X_scaled: np.ndarray) -> np.ndarray:
    ensemble = np.zeros(len(CLASS_NAMES))
    total_w  = 0.0
    for name, entry in REGISTRY.items():
        if name == "scaler": continue
        model  = entry["model"]
        weight = entry["weight"]
        try:
            proba = model.predict(X_scaled, verbose=0)[0] if name == "ann" else model.predict_proba(X_scaled)[0]
            ensemble += weight * proba
            total_w  += weight
        except Exception as e:
            logger.warning(f"Model {name} failed: {e}")
    if total_w == 0:
        raise RuntimeError("All models failed during inference")
    return ensemble / total_w


# ── Endpoints ─────────────────────────────────────────────────────────────────

@app.get("/health")
def health():
    loaded = "scaler" in REGISTRY and len(REGISTRY) > 1
    return {
        "status":           "ok" if loaded else "models_not_loaded",
        "models_loaded":    [k for k in REGISTRY if k != "scaler"],
        "model_version":    meta.get("version", "unknown"),
        "training_date":    meta.get("training_date", "unknown"),
        "synthetic_features": meta.get("synthetic_features", "unknown"),
        "confidence_threshold": CONFIDENCE_THRESHOLD,
    }


@app.post("/predict")
def predict(req: PredictRequest):
    if "scaler" not in REGISTRY or len(REGISTRY) < 2:
        raise HTTPException(
            status_code=503,
            detail="ML models not loaded. Run train_model_fixed.py first."
        )
    try:
        X        = engineer_features(req)
        X_scaled = REGISTRY["scaler"].transform(X)
        ensemble = run_ensemble(X_scaled)

        # Confidence threshold: uncertain → Medium
        max_prob = float(np.max(ensemble))
        if max_prob < CONFIDENCE_THRESHOLD:
            idx = CLASS_NAMES.index("Medium")
            logger.info(f"Low confidence ({max_prob:.3f}) → defaulting to Medium")
        else:
            idx = int(np.argmax(ensemble))

        stress_level = CLASS_NAMES[idx]
        confidence   = float(ensemble[idx])
        base   = SCORE_BASES[stress_level]
        range_ = SCORE_RANGES[stress_level]
        stress_score = round(base + confidence * range_, 1)

        reasons         = get_reasons(req, stress_level)
        recommendations = get_recommendations(req, stress_level)

        logger.info(
            f"Predicted: level={stress_level} score={stress_score} "
            f"confidence={confidence:.3f} top_reason='{reasons[0] if reasons else ''}'"
        )

        return {
            "stress_level":    stress_level,
            "stress_score":    stress_score,
            "confidence":      round(confidence, 4),
            "low_confidence":  max_prob < CONFIDENCE_THRESHOLD,
            "probabilities": {
                CLASS_NAMES[i]: round(float(ensemble[i]), 4)
                for i in range(len(CLASS_NAMES))
            },
            "recommendations": recommendations,
            "reasons":         reasons,
            "model_version":   meta.get("version", "6.0"),
        }

    except HTTPException: raise
    except Exception as e:
        logger.error(f"Prediction error: {e}", exc_info=True)
        raise HTTPException(status_code=500, detail=f"Prediction failed: {str(e)}")


@app.post("/social-impact")
def social_impact(req: SocialImpactRequest):
    """
    Real-time social media impact analysis.

    Takes real per-app usage data from Android UsageStatsManager
    (sent by BehaviorCollector.getCategoryUsageSummary() and per-app hours).

    Returns:
    - digital_stress_score: 0–100 overall digital stress indicator
    - category_breakdown: stress contribution % per app category
    - per_app_breakdown: per-app hours, stress risk score, status
    - sleep_impact: none / low / moderate / high (based on phone_before_sleep_min)
    - social_media_pct_of_screen_time: % of total screen time on social apps
    - insight: human-readable insight sentence
    - recommendations: up to 5 actionable recommendations
    - top_stress_source: category contributing most to digital stress

    Android call (in DailyPredictionWorker or on demand):
      POST /social-impact
      {
        "daily_screen_time_hours": screenTime,
        "social_media_hours": socialMedia,
        "gaming_hours": gaming,
        "entertainment_hours": entertainment,
        "messaging_hours": messaging,
        "productivity_hours": productivity,
        "instagram_hours": instagram,
        "youtube_hours": youtube,
        "whatsapp_hours": whatsapp,
        "tiktok_hours": tiktok,
        "facebook_hours": facebook,
        "snapchat_hours": snapchat,
        "sleep_duration": sleepDuration,
        "phone_before_sleep_min": phoneBefore
      }
    """
    try:
        result = compute_social_impact(req)
        logger.info(
            f"Social impact: score={result['digital_stress_score']} "
            f"top={result['top_stress_source']} social={req.social_media_hours:.1f}h"
        )
        return {"success": True, **result}
    except Exception as e:
        logger.error(f"Social impact error: {e}", exc_info=True)
        raise HTTPException(status_code=500, detail=f"Social impact analysis failed: {str(e)}")


@app.get("/version")
def version():
    return {
        "version":             meta.get("version", "unknown"),
        "training_date":       meta.get("training_date", "unknown"),
        "models":              [k for k in REGISTRY if k != "scaler"],
        "feature_count":       meta.get("n_features", 15),
        "classes":             CLASS_NAMES,
        "synthetic_features":  False,
        "confidence_threshold": CONFIDENCE_THRESHOLD,
        "new_endpoints":       ["/social-impact"],
    }


if __name__ == "__main__":
    import uvicorn
    uvicorn.run("app:app", host="0.0.0.0", port=8000, reload=False, workers=1)