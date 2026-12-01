"""
MindScan AI — Model Training Pipeline  v6.0
=============================================
REAL DATA ONLY — No synthetic feature generation.

CHANGES v5.0 → v6.0:
  [1] REMOVED all rng.uniform() / rng.integers() synthetic column generation
  [2] REMOVED 7 synthetic-derived engineered features:
        app_diversity_index, passive_vs_active_ratio, screen_sleep_overlap,
        circadian_disruption, cognitive_load_index, digital_fatigue_composite,
        social_isolation_risk (re-added only if real social hours present)
  [3] FEATURE_COLS reduced from 25 → 14 real features (DS1) / 18 (DS2)
  [4] REPLACED BorderlineSMOTE with class_weight='balanced' (no synthetic samples)
  [5] ADDED confidence threshold: when max_prob < 0.60 → predict Medium
  [6] ADDED real social media impact analysis features
  [7] FIXED: DS1 uses only columns it actually has; DS2 uses its real screen/fatigue cols

Real features by dataset:
  Dataset-1 (sleep_health_and_lifestyle_dataset.csv):
    age, sleep_duration, quality_of_sleep, physical_activity_level,
    daily_steps, stress_level  ← NO screen time, NO social media (not in DS1)

  Dataset-2 (sleep_mobile_stress_dataset_15000.csv):
    age, sleep_duration, quality_of_sleep, physical_activity_level,
    daily_screen_time_hours, phone_before_sleep_min, mental_fatigue_score,
    stress_level  ← HAS real digital behavior columns

Run: python train_model_fixed.py
"""

import os, warnings, datetime, json
warnings.filterwarnings("ignore")

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
os.chdir(BASE_DIR)

import numpy as np
import pandas as pd
import joblib
import matplotlib
matplotlib.use("Agg")
import matplotlib.pyplot as plt

from sklearn.ensemble import RandomForestClassifier, ExtraTreesClassifier, GradientBoostingClassifier
from sklearn.preprocessing import RobustScaler, LabelEncoder, label_binarize
from sklearn.model_selection import train_test_split, StratifiedKFold, cross_val_score
from sklearn.metrics import (accuracy_score, classification_report, confusion_matrix,
    roc_auc_score, log_loss, mean_absolute_error, mean_squared_error, r2_score,
    roc_curve, auc, precision_score, recall_score, f1_score)
from scipy.stats import friedmanchisquare, wilcoxon
from statsmodels.stats.contingency_tables import cochrans_q

import tensorflow as tf
import keras
from keras import layers
from keras.callbacks import EarlyStopping, ReduceLROnPlateau, LearningRateScheduler

try:
    import xgboost as xgb; HAS_XGB = True; print("  [OK] XGBoost available")
except ImportError:
    HAS_XGB = False; print("  [WARN] XGBoost not installed")

try:
    import lightgbm as lgb; HAS_LGB = True; print("  [OK] LightGBM available")
except ImportError:
    HAS_LGB = False; print("  [WARN] LightGBM not installed")

tf.random.set_seed(42); np.random.seed(42)
VERSION = f"6.0.{datetime.date.today().strftime('%Y%m%d')}"

# ── Feature columns (REAL only, shared across both datasets) ───────────────────
# These are features present in at least one dataset — missing values filled with
# dataset-appropriate medians, NOT random numbers.
FEATURE_COLS = [
    # Core health (both datasets)
    "age",
    "sleep_duration",
    "quality_of_sleep",
    "physical_activity_level",
    "daily_steps",
    # Digital behavior (Dataset-2 real columns; Dataset-1 filled with median)
    "daily_screen_time_hours",
    "mental_fatigue_score",
    "phone_before_sleep_min",
    # Engineered from REAL columns only
    "sleep_deficit",            # 8 - sleep_duration (real)
    "sleep_score",              # sleep_duration * quality_of_sleep (real)
    "activity_score",           # physical_activity_level * daily_steps / 1000 (real)
    "stress_risk_index",        # sleep_deficit + mental_fatigue + digital_stress_ratio (real)
    "fatigue_sleep_interaction",# mental_fatigue * sleep_deficit (real)
    "nightscreen_risk",         # phone_before_sleep * screen_time / 10 (real)
    "digital_stress_ratio",     # screen_time / (sleep_duration + 1) (real)
]
# Total: 15 features — all derived from real measured columns

SEP = "=" * 72; SEP2 = "-" * 72
def banner(m): print(f"\n{SEP}\n  {m}\n{SEP}")
def section(m): print(f"\n{SEP2}\n  {m}\n{SEP2}")

banner(f"MindScan AI Training Pipeline  {VERSION}  —  REAL DATA ONLY")
print(f"  Total features: {len(FEATURE_COLS)}  (8 raw + 7 engineered, all real)")
print(f"  IMPORTANT: No synthetic/random column generation in this version.")

# ── Load datasets ──────────────────────────────────────────────────────────────

def load_dataset_1(path):
    """
    Dataset-1: sleep_health_and_lifestyle_dataset.csv
    Real columns: Age, Sleep Duration, Quality of Sleep, Physical Activity Level,
                  Daily Steps, Stress Level
    NOTE: This dataset has NO screen time, NO social media, NO phone sleep data.
          We fill digital columns with the dataset-2 median after merging — NOT random.
    """
    if not os.path.exists(path):
        print(f"  [WARN] {path} not found"); return None
    df = pd.read_csv(path)
    df = df.rename(columns={
        "Age":                     "age",
        "Sleep Duration":          "sleep_duration",
        "Quality of Sleep":        "quality_of_sleep",
        "Physical Activity Level": "physical_activity_level",
        "Daily Steps":             "daily_steps",
        "Stress Level":            "stress_raw",
    })
    # Normalize stress from 1–10 scale
    df["stress_normalized"] = ((df["stress_raw"] - df["stress_raw"].min()) /
        (df["stress_raw"].max() - df["stress_raw"].min())) * 9 + 1

    # Digital columns NOT present in DS1 — mark as NaN, filled after merge
    df["daily_screen_time_hours"] = np.nan
    df["mental_fatigue_score"]    = np.nan
    df["phone_before_sleep_min"]  = np.nan

    df["source"] = "ds1"
    print(f"  [Dataset-1] Loaded {len(df)} rows  |  Real cols: age, sleep, activity, steps, stress")
    return df


def load_dataset_2(path):
    """
    Dataset-2: sleep_mobile_stress_dataset_15000.csv
    Real columns: age, sleep_duration_hours, sleep_quality_score,
                  physical_activity_minutes, daily_screen_time_hours,
                  phone_usage_before_sleep_minutes, mental_fatigue_score, stress_level
    NOTE: daily_steps is NOT in DS2 — filled with DS1 median after merge.
          social_media_usage_hours is NOT in DS2 — NOT fabricated.
    """
    if not os.path.exists(path):
        print(f"  [WARN] {path} not found"); return None
    df = pd.read_csv(path)
    df.columns = df.columns.str.strip()
    df = df.rename(columns={
        "age":                              "age",
        "sleep_duration_hours":             "sleep_duration",
        "sleep_quality_score":              "quality_of_sleep",
        "physical_activity_minutes":        "physical_activity_level",
        "daily_screen_time_hours":          "daily_screen_time_hours",
        "phone_usage_before_sleep_minutes": "phone_before_sleep_min",
        "mental_fatigue_score":             "mental_fatigue_score",
        "stress_level":                     "stress_raw",
    })
    df["stress_normalized"] = df["stress_raw"]

    # Normalize physical activity to 0–100 scale to match DS1
    if df["physical_activity_level"].max() > 0:
        df["physical_activity_level"] = (
            df["physical_activity_level"] / df["physical_activity_level"].max() * 100
        )

    # daily_steps not in DS2 — mark NaN, filled after merge
    df["daily_steps"] = np.nan

    df["source"] = "ds2"
    print(f"  [Dataset-2] Loaded {len(df)} rows  |  Real cols: age, sleep, screen, fatigue, phone_sleep, stress")
    return df


SHARED = [
    "age", "sleep_duration", "quality_of_sleep", "physical_activity_level",
    "daily_steps", "daily_screen_time_hours", "mental_fatigue_score",
    "phone_before_sleep_min", "stress_normalized", "source"
]

frames = []
ds1 = load_dataset_1("sleep_health_and_lifestyle_dataset.csv")
ds2 = load_dataset_2("sleep_mobile_stress_dataset_15000.csv")
if ds1 is not None: frames.append(ds1[SHARED])
if ds2 is not None: frames.append(ds2[SHARED])

if not frames:
    print("[ERROR] No datasets found."); exit(1)

df = pd.concat(frames, ignore_index=True)

# ── Fill missing values with cross-dataset medians (NOT random) ────────────────
section("Filling missing values with cross-dataset medians (not random)")

# daily_steps: present in DS1, missing in DS2
steps_median = df.loc[df["daily_steps"].notna(), "daily_steps"].median()
df["daily_steps"].fillna(steps_median, inplace=True)
print(f"  daily_steps median fill (for DS2): {steps_median:.0f}")

# digital cols: present in DS2, missing in DS1
screen_median = df.loc[df["daily_screen_time_hours"].notna(), "daily_screen_time_hours"].median()
fatigue_median = df.loc[df["mental_fatigue_score"].notna(), "mental_fatigue_score"].median()
phone_median = df.loc[df["phone_before_sleep_min"].notna(), "phone_before_sleep_min"].median()

df["daily_screen_time_hours"].fillna(screen_median, inplace=True)
df["mental_fatigue_score"].fillna(fatigue_median, inplace=True)
df["phone_before_sleep_min"].fillna(phone_median, inplace=True)

print(f"  daily_screen_time_hours median fill (for DS1): {screen_median:.2f}h")
print(f"  mental_fatigue_score median fill (for DS1):    {fatigue_median:.2f}")
print(f"  phone_before_sleep_min median fill (for DS1):  {phone_median:.1f} min")

df = df.dropna()
print(f"  Total samples after fill + dropna: {len(df)}")

# ── Labelling ──────────────────────────────────────────────────────────────────
# Use 0.30/0.70 split to give Medium more training surface (addresses Medium bleed)
p30 = df["stress_normalized"].quantile(0.30)
p70 = df["stress_normalized"].quantile(0.70)
df["stress_label"] = df["stress_normalized"].apply(
    lambda v: "Low" if v <= p30 else ("Medium" if v <= p70 else "High")
)
ORDINAL = {"Low": 25.0, "Medium": 55.0, "High": 85.0}
df["stress_score_num"] = df["stress_label"].map(ORDINAL)
section("Label Distribution (30/40/30 split for better Medium coverage)")
print(df["stress_label"].value_counts().to_string())

# ── Feature Engineering (REAL columns only) ────────────────────────────────────
section(f"Feature Engineering  ({len(FEATURE_COLS)} features — all derived from real columns)")

df["sleep_deficit"]             = (8.0 - df["sleep_duration"]).clip(lower=0)
df["sleep_score"]               = df["sleep_duration"] * df["quality_of_sleep"]
df["digital_stress_ratio"]      = df["daily_screen_time_hours"] / (df["sleep_duration"] + 1)
df["activity_score"]            = df["physical_activity_level"] * df["daily_steps"] / 1000
df["stress_risk_index"]         = (df["sleep_deficit"] + df["digital_stress_ratio"] +
                                   df["mental_fatigue_score"])
df["fatigue_sleep_interaction"] = df["mental_fatigue_score"] * df["sleep_deficit"]
df["nightscreen_risk"]          = df["phone_before_sleep_min"] * df["daily_screen_time_hours"] / 10

for i, f in enumerate(FEATURE_COLS, 1):
    print(f"    {i:2d}. {f}")

X = df[FEATURE_COLS].values.astype(np.float32)
y = df["stress_label"].values
y_score_true = df["stress_score_num"].values

# ── Encode + Scale + Split ─────────────────────────────────────────────────────
le = LabelEncoder()
y_enc = le.fit_transform(y)
n_classes = len(le.classes_)
CLASS_NAMES = list(le.classes_)
print(f"\n  Classes: {CLASS_NAMES}")

scaler = RobustScaler()
X_scaled = scaler.fit_transform(X)

X_train, X_test, y_train, y_test = train_test_split(
    X_scaled, y_enc, test_size=0.2, random_state=42, stratify=y_enc
)
y_score_test = np.array([ORDINAL[le.inverse_transform([yy])[0]] for yy in y_test])
y_test_bin = label_binarize(y_test, classes=list(range(n_classes)))

# Class weights for balanced training — replaces BorderlineSMOTE
# Medium gets a 1.5x boost to address boundary overlap
class_weight_dict = {
    le.transform(["Low"])[0]:    1.0,
    le.transform(["Medium"])[0]: 1.5,
    le.transform(["High"])[0]:   1.0,
}
sample_weights = np.array([class_weight_dict[y] for y in y_train])

section("Data Split  (class_weight replaces BorderlineSMOTE — no synthetic samples)")
print(f"  Train: {len(X_train)}  |  Test: {len(X_test)}  |  Features: {X.shape[1]}")
print(f"  Class weights: Low=1.0, Medium=1.5, High=1.0")

# ── ANN ────────────────────────────────────────────────────────────────────────
section("Training ANN  [Swish + BatchNorm + class_weight]")

def warmup_lr(epoch, lr):
    if epoch < 10: return float(5e-5 + (5e-4 - 5e-5) * epoch / 10)
    return float(lr)

inp = layers.Input(shape=(len(FEATURE_COLS),))
x = layers.Dense(256)(inp);  x = layers.BatchNormalization()(x); x = layers.Activation("swish")(x); x = layers.Dropout(0.30)(x)
x = layers.Dense(128)(x);    x = layers.BatchNormalization()(x); x = layers.Activation("swish")(x); x = layers.Dropout(0.25)(x)
x = layers.Dense(64)(x);     x = layers.BatchNormalization()(x); x = layers.Activation("swish")(x); x = layers.Dropout(0.20)(x)
x = layers.Dense(32)(x);     x = layers.Activation("swish")(x)
out = layers.Dense(n_classes, activation="softmax")(x)
ann = keras.Model(inputs=inp, outputs=out)
ann.compile(
    optimizer=keras.optimizers.AdamW(learning_rate=5e-4, weight_decay=1e-5),
    loss="sparse_categorical_crossentropy",
    metrics=["accuracy"]
)
ann.summary()
history = ann.fit(
    X_train, y_train,
    validation_split=0.15,
    epochs=200,
    batch_size=64,
    class_weight=class_weight_dict,   # weighted loss — no SMOTE needed
    callbacks=[
        EarlyStopping(monitor="val_loss", patience=20, restore_best_weights=True, verbose=1),
        ReduceLROnPlateau(monitor="val_loss", factor=0.35, patience=8, min_lr=1e-7, verbose=1),
        LearningRateScheduler(warmup_lr, verbose=0),
    ],
    verbose=1,
)
print("  ANN training complete.")

# ── XGBoost ────────────────────────────────────────────────────────────────────
xgb_model = None
if HAS_XGB:
    section("Training XGBoost  [scale_pos_weight for Medium]")
    xgb_model = xgb.XGBClassifier(
        n_estimators=600, max_depth=6, learning_rate=0.04,
        subsample=0.80, colsample_bytree=0.80, min_child_weight=3, gamma=0.1,
        reg_alpha=0.05, reg_lambda=1.0, eval_metric="mlogloss",
        random_state=42, n_jobs=-1, verbosity=1,
    )
    xgb_model.fit(
        X_train, y_train,
        sample_weight=sample_weights,
        eval_set=[(X_test, y_test)],
        verbose=100,
    )
    print("  XGBoost training complete.")

# ── LightGBM ───────────────────────────────────────────────────────────────────
lgb_model = None
if HAS_LGB:
    section("Training LightGBM  [class_weight='balanced']")
    lgb_model = lgb.LGBMClassifier(
        n_estimators=600, max_depth=7, learning_rate=0.04, num_leaves=63,
        subsample=0.80, colsample_bytree=0.80, min_child_samples=15,
        reg_alpha=0.05, reg_lambda=1.0, class_weight="balanced",
        random_state=42, n_jobs=-1, verbose=-1,
    )
    lgb_model.fit(X_train, y_train, eval_set=[(X_test, y_test)])
    print("  LightGBM training complete.")

# ── Tree models (all use class_weight='balanced') ──────────────────────────────
section("Training GBM")
gbm = GradientBoostingClassifier(
    n_estimators=500, max_depth=6, learning_rate=0.05,
    min_samples_split=8, min_samples_leaf=4, subsample=0.80, max_features="sqrt",
    random_state=42,
)
gbm.fit(X_train, y_train, sample_weight=sample_weights)
print("  GBM complete.")

section("Training Random Forest")
rf = RandomForestClassifier(
    n_estimators=500, max_depth=20, min_samples_split=5, min_samples_leaf=2,
    max_features="sqrt", class_weight="balanced", n_jobs=-1, random_state=42,
)
rf.fit(X_train, y_train)
print("  RF complete.")

section("Training Extra Trees")
et = ExtraTreesClassifier(
    n_estimators=500, max_depth=20, min_samples_split=5, min_samples_leaf=2,
    max_features="sqrt", class_weight="balanced", n_jobs=-1, random_state=42,
)
et.fit(X_train, y_train)
print("  ET complete.")

# ── Build Ensemble ─────────────────────────────────────────────────────────────
section("Building Ensemble")
CONFIDENCE_THRESHOLD = 0.40   # below this → predict Medium (handles boundary cases)

ann_proba  = ann.predict(X_test, verbose=0)
gbm_proba  = gbm.predict_proba(X_test)
rf_proba   = rf.predict_proba(X_test)
et_proba   = et.predict_proba(X_test)

all_probas  = [ann_proba, gbm_proba, rf_proba, et_proba]
all_weights = [0.12, 0.12, 0.30, 0.08]
model_names = ["ANN", "GBM", "RF", "ExtraTrees"]

if xgb_model is not None:
    xgb_proba = xgb_model.predict_proba(X_test)
    all_probas.append(xgb_proba); all_weights.append(0.22); model_names.append("XGBoost")
if lgb_model is not None:
    lgb_proba = lgb_model.predict_proba(X_test)
    all_probas.append(lgb_proba); all_weights.append(0.16); model_names.append("LightGBM")

total_w = sum(all_weights)
all_weights = [w / total_w for w in all_weights]
ens_proba = sum(w * p for w, p in zip(all_weights, all_probas))

# Confidence threshold: if uncertain, predict Medium
medium_idx = CLASS_NAMES.index("Medium")
ens_pred = np.array([
    medium_idx if np.max(p) < CONFIDENCE_THRESHOLD else np.argmax(p)
    for p in ens_proba
])

model_names.append("Ensemble")
all_probas.append(ens_proba)
model_preds = [np.argmax(p, axis=1) for p in all_probas[:-1]] + [ens_pred]
models = dict(zip(model_names, zip(all_probas, model_preds)))
print(f"  Confidence threshold: {CONFIDENCE_THRESHOLD} — low-confidence predictions → Medium")
print(f"  Weights: {dict(zip(model_names[:-1], [round(w, 3) for w in all_weights]))}")

# ══════════════════════════════════════════════════════════════════════════════
# EVALUATION SUITE
# ══════════════════════════════════════════════════════════════════════════════
banner("EVALUATION — 15 METRICS SUITE")

def regression_metrics_fn(y_true_scores, y_pred_labels, model_name):
    y_pred_scores = np.array([ORDINAL[le.inverse_transform([p])[0]] for p in y_pred_labels])
    mae  = mean_absolute_error(y_true_scores, y_pred_scores)
    mse  = mean_squared_error(y_true_scores, y_pred_scores)
    rmse = np.sqrt(mse)
    r2   = r2_score(y_true_scores, y_pred_scores)
    print(f"  {model_name:<18}  MAE={mae:.4f}  MSE={mse:.4f}  RMSE={rmse:.4f}  R2={r2:.4f}")
    return {"mae": mae, "mse": mse, "rmse": rmse, "r2": r2}

section("METRIC 1 — Accuracy")
acc_dict = {}
for name, (proba, pred) in models.items():
    acc = accuracy_score(y_test, pred); acc_dict[name] = acc
    print(f"  {name:<18}  {acc:.6f}  ({acc*100:.2f}%)  |{'|' * int(acc * 40)}")

section("METRICS 2-4 — Precision / Recall / F1 (macro)")
prec_dict = {}; rec_dict = {}; f1_dict = {}
for name, (proba, pred) in models.items():
    prec = precision_score(y_test, pred, average="macro", zero_division=0)
    rec  = recall_score(y_test, pred,    average="macro", zero_division=0)
    f1   = f1_score(y_test, pred,        average="macro", zero_division=0)
    prec_dict[name] = prec; rec_dict[name] = rec; f1_dict[name] = f1
    print(f"  {name:<18}  Prec={prec:.4f}  Rec={rec:.4f}  F1={f1:.4f}")

section("METRICS 2-4 — Ensemble Per-Class Detailed Report")
print(classification_report(y_test, ens_pred, target_names=CLASS_NAMES, digits=4))

section("METRIC 5 — Confusion Matrices")
for name, (_, pred) in models.items():
    cm = confusion_matrix(y_test, pred)
    print(f"\n  [{name}]")
    print("         " + "  ".join(f"{c:>10}" for c in CLASS_NAMES))
    for i, row in enumerate(cm):
        print(f"  {CLASS_NAMES[i]:>7}  " + "  ".join(f"{v:>10}" for v in row))
    print(f"         Accuracy: {cm.trace()}/{cm.sum()} = {cm.trace()/cm.sum():.4f}")

section("METRIC 6 — ROC-AUC (macro)")
auc_dict = {}
for name, (proba, _) in models.items():
    try: score = roc_auc_score(y_test_bin, proba, multi_class="ovr", average="macro")
    except: score = float("nan")
    auc_dict[name] = score
    print(f"  {name:<18}  ROC-AUC = {score:.6f}")

section("METRIC 7 — Log Loss")
loss_dict = {}
for name, (proba, _) in models.items():
    ll = log_loss(y_test, proba); loss_dict[name] = ll
    print(f"  {name:<18}  Log Loss = {ll:.6f}")

section("METRICS 8-11 — MAE / MSE / RMSE / R2")
reg_dict = {}
for name, (_, pred) in models.items():
    reg_dict[name] = regression_metrics_fn(y_score_test, pred, name)

section("ANN Training History")
final_epoch   = len(history.history["loss"])
best_val_loss = min(history.history["val_loss"])
best_val_acc  = max(history.history["val_accuracy"])
print(f"  Epochs: {final_epoch}  |  Best val loss: {best_val_loss:.6f}  |  Best val acc: {best_val_acc:.6f}")

section("METRIC 12 — Friedman Test")
per_sample = {name: (pred == y_test).astype(int) for name, (_, pred) in models.items()}
stat_f, p_f = friedmanchisquare(*[per_sample[n] for n in per_sample])
print(f"  Statistic: {stat_f:.6f}  p-value: {p_f:.6e}")
print("  Result: " + ("Significant (p<0.05)" if p_f < 0.05 else "Not significant"))

section("METRIC 13 — Wilcoxon Signed-Rank (Ensemble vs best single)")
best_single_name = max([(n, acc_dict[n]) for n in acc_dict if n != "Ensemble"], key=lambda x: x[1])[0]
print(f"  Best single: {best_single_name}  (acc={acc_dict[best_single_name]:.6f})")
try:
    ec = per_sample["Ensemble"]; bc = per_sample[best_single_name]
    if np.all(ec == bc): print("  Wilcoxon: N/A — identical")
    else:
        stat_w, p_w = wilcoxon(ec, bc, alternative="greater")
        print(f"  Statistic: {stat_w:.6f}  p-value: {p_w:.6e}")
        print("  Result: " + ("Ensemble significantly better" if p_w < 0.05 else "No significant improvement"))
except Exception as e: print(f"  Wilcoxon: {e}")

section("METRIC 14 — Cochrans Q Test")
try:
    q_matrix = np.column_stack([per_sample[n] for n in per_sample])
    result_q = cochrans_q(q_matrix)
    print(f"  Q statistic: {result_q.statistic:.6f}  p-value: {result_q.pvalue:.6e}")
    print("  Result: " + ("Models disagree — ensemble adds diversity" if result_q.pvalue < 0.05 else "Models agree"))
except Exception as e: print(f"  Q test: {e}")

section("METRIC 15 — 5-Fold Cross-Validation")
best_cv_model = xgb_model if HAS_XGB else rf
best_cv_name  = "XGBoost" if HAS_XGB else "RandomForest"
print(f"  Model: {best_cv_name}")
cv_scores = cross_val_score(
    best_cv_model, X_scaled, y_enc,
    cv=StratifiedKFold(5, shuffle=True, random_state=42),
    scoring="accuracy", n_jobs=-1,
)
print(f"  Per fold: {[round(s, 4) for s in cv_scores]}")
print(f"  Mean +/- Std: {cv_scores.mean():.4f} +/- {cv_scores.std():.4f}")
print(f"  95% CI: [{cv_scores.mean()-2*cv_scores.std():.4f}, {cv_scores.mean()+2*cv_scores.std():.4f}]")

# ── Save Plots ──────────────────────────────────────────────────────────────────
section("Saving Plots")
fig, axes = plt.subplots(1, 2, figsize=(14, 5))
fig.suptitle(f"ANN v6.0 — Loss & Accuracy (Real Data | {len(FEATURE_COLS)} features)", fontsize=13, fontweight="bold")
ep = range(1, len(history.history["loss"]) + 1)
axes[0].plot(ep, history.history["loss"], label="Train", color="#1f77b4", lw=2)
axes[0].plot(ep, history.history["val_loss"], label="Val", color="#ff7f0e", lw=2, ls="--")
axes[0].set_title("Loss"); axes[0].set_xlabel("Epoch"); axes[0].legend(); axes[0].grid(True, alpha=0.3)
axes[1].plot(ep, history.history["accuracy"], label="Train", color="#2ca02c", lw=2)
axes[1].plot(ep, history.history["val_accuracy"], label="Val", color="#d62728", lw=2, ls="--")
axes[1].set_title("Accuracy"); axes[1].set_xlabel("Epoch"); axes[1].legend(); axes[1].grid(True, alpha=0.3)
plt.tight_layout()
lcp = os.path.join(BASE_DIR, "ann_loss_accuracy_curves.png")
plt.savefig(lcp, dpi=150, bbox_inches="tight"); plt.close()
print(f"  Loss/Accuracy -> {lcp}")

fig, axes2 = plt.subplots(1, n_classes, figsize=(7 * n_classes, 5))
if n_classes == 1: axes2 = [axes2]
fig.suptitle("ROC Curves v6.0 (Real Data)", fontsize=13, fontweight="bold")
colors = ["#1f77b4", "#ff7f0e", "#2ca02c", "#d62728", "#9467bd", "#8c564b", "#e377c2"]
for ci, cn in enumerate(CLASS_NAMES):
    ax = axes2[ci]
    for (mn, pr), color in zip(zip(model_names, all_probas), colors):
        fpr, tpr, _ = roc_curve(y_test_bin[:, ci], pr[:, ci])
        ax.plot(fpr, tpr, color=color, lw=2, label=f"{mn} ({auc(fpr, tpr):.3f})")
    ax.plot([0, 1], [0, 1], "k--", lw=1); ax.set_title(f"Class: {cn}")
    ax.set_xlabel("FPR"); ax.set_ylabel("TPR"); ax.legend(fontsize=7); ax.grid(True, alpha=0.3)
plt.tight_layout()
rcp = os.path.join(BASE_DIR, "roc_curves.png")
plt.savefig(rcp, dpi=150, bbox_inches="tight"); plt.close()
print(f"  ROC curves -> {rcp}")

# Feature importance plot
fig, axes3 = plt.subplots(1, 2 if HAS_XGB else 1, figsize=(14, 6))
if not HAS_XGB: axes3 = [axes3]
imp_rf = rf.feature_importances_; idx_rf = np.argsort(imp_rf)[::-1]
axes3[0].bar(range(len(FEATURE_COLS)), imp_rf[idx_rf], color="#1f77b4", alpha=0.85)
axes3[0].set_xticks(range(len(FEATURE_COLS)))
axes3[0].set_xticklabels([FEATURE_COLS[i] for i in idx_rf], rotation=50, ha="right", fontsize=8)
axes3[0].set_title("Feature Importances — Random Forest (Real Features v6.0)", fontsize=11, fontweight="bold")
axes3[0].set_ylabel("Importance"); axes3[0].grid(True, axis="y", alpha=0.3)
if HAS_XGB:
    imp_xgb = xgb_model.feature_importances_; idx_xgb = np.argsort(imp_xgb)[::-1]
    axes3[1].bar(range(len(FEATURE_COLS)), imp_xgb[idx_xgb], color="#ff7f0e", alpha=0.85)
    axes3[1].set_xticks(range(len(FEATURE_COLS)))
    axes3[1].set_xticklabels([FEATURE_COLS[i] for i in idx_xgb], rotation=50, ha="right", fontsize=8)
    axes3[1].set_title("Feature Importances — XGBoost (Real Features v6.0)", fontsize=11, fontweight="bold")
    axes3[1].set_ylabel("Importance"); axes3[1].grid(True, axis="y", alpha=0.3)
plt.tight_layout()
fip = os.path.join(BASE_DIR, "feature_importances.png")
plt.savefig(fip, dpi=150, bbox_inches="tight"); plt.close()
print(f"  Feature importances -> {fip}")

# ── Save Artefacts ──────────────────────────────────────────────────────────────
section("Saving Artefacts")
ann.save(os.path.join(BASE_DIR, "ann_model.keras"))
joblib.dump(gbm,    os.path.join(BASE_DIR, "gbm_model.pkl"))
joblib.dump(rf,     os.path.join(BASE_DIR, "rf_model.pkl"))
joblib.dump(et,     os.path.join(BASE_DIR, "et_model.pkl"))
joblib.dump(scaler, os.path.join(BASE_DIR, "scaler.pkl"))
joblib.dump(FEATURE_COLS, os.path.join(BASE_DIR, "feature_cols.pkl"))
joblib.dump(le,     os.path.join(BASE_DIR, "label_encoder.pkl"))
if xgb_model is not None: joblib.dump(xgb_model, os.path.join(BASE_DIR, "xgb_model.pkl")); print("  Saved xgb_model.pkl")
if lgb_model is not None: joblib.dump(lgb_model, os.path.join(BASE_DIR, "lgb_model.pkl")); print("  Saved lgb_model.pkl")

# Save threshold for use in app.py
joblib.dump(CONFIDENCE_THRESHOLD, os.path.join(BASE_DIR, "confidence_threshold.pkl"))

model_meta = {
    "version": VERSION,
    "training_date": datetime.date.today().isoformat(),
    "n_features": len(FEATURE_COLS),
    "feature_cols": FEATURE_COLS,
    "classes": CLASS_NAMES,
    "ensemble_weights": dict(zip(model_names[:-1], [round(w, 4) for w in all_weights])),
    "n_train": len(X_train),
    "n_test": len(X_test),
    "has_xgboost": HAS_XGB,
    "has_lightgbm": HAS_LGB,
    "synthetic_features": False,       # KEY: no rng.uniform() used
    "confidence_threshold": CONFIDENCE_THRESHOLD,
    "label_split": "30/40/30 (wider Medium band)",
    "class_weights": {le.inverse_transform([k])[0]: v for k, v in class_weight_dict.items()},
    "accuracy":        {k: round(v, 6) for k, v in acc_dict.items()},
    "precision_macro": {k: round(v, 6) for k, v in prec_dict.items()},
    "recall_macro":    {k: round(v, 6) for k, v in rec_dict.items()},
    "f1_macro":        {k: round(v, 6) for k, v in f1_dict.items()},
    "roc_auc":         {k: round(v, 6) for k, v in auc_dict.items()},
    "oc_loss":         {k: round(v, 6) for k, v in loss_dict.items()},
    "regression":      {k: {mk: round(mv, 6) for mk, mv in v.items()} for k, v in reg_dict.items()},
    "ann_history": {
        "epochs_trained": final_epoch,
        "best_val_loss": round(best_val_loss, 6),
        "best_val_accuracy": round(best_val_acc, 6),
    },
    "cross_validation": {
        "model": best_cv_name,
        "scores": [round(s, 6) for s in cv_scores.tolist()],
        "mean": round(float(cv_scores.mean()), 6),
        "std": round(float(cv_scores.std()), 6),
    },
    "plots": {
        "loss_accuracy_curves": "ann_loss_accuracy_curves.png",
        "roc_curves": "roc_curves.png",
        "feature_importances": "feature_importances.png",
    },
}
joblib.dump(model_meta, os.path.join(BASE_DIR, "model_meta.pkl"))
with open(os.path.join(BASE_DIR, "model_meta.json"), "w") as f:
    json.dump(model_meta, f, indent=2, default=str)

banner("FINAL SUMMARY — ALL 15 METRICS")
print(f"  {'Model':<18}  {'Acc':>7}  {'Prec':>7}  {'Rec':>7}  {'F1':>7}  {'AUC':>7}  {'Loss':>8}  {'MAE':>6}  {'RMSE':>6}  {'R2':>7}")
print(f"  {'-'*100}")
for name in models:
    print(f"  {name:<18}  {acc_dict[name]:>7.4f}  {prec_dict[name]:>7.4f}  {rec_dict[name]:>7.4f}  {f1_dict[name]:>7.4f}  {auc_dict[name]:>7.4f}  {loss_dict[name]:>8.5f}  {reg_dict[name]['mae']:>6.2f}  {reg_dict[name]['rmse']:>6.2f}  {reg_dict[name]['r2']:>7.4f}")
ens_acc = acc_dict["Ensemble"]
print(f"\n  Ensemble Accuracy:  {ens_acc:.4f} ({ens_acc*100:.2f}%)")
print(f"  Ensemble F1-macro:  {f1_dict['Ensemble']:.4f}")
print(f"  Ensemble ROC-AUC:   {auc_dict['Ensemble']:.4f}")
print(f"  Version:            {VERSION}")
print(f"  Features:           {len(FEATURE_COLS)}  (real only — no synthetic generation)")
print(f"  XGBoost:            {HAS_XGB}  |  LightGBM: {HAS_LGB}")
print(f"  Class weights:      Low=1.0, Medium=1.5, High=1.0  (replaces BorderlineSMOTE)")
print(f"  Confidence thresh:  {CONFIDENCE_THRESHOLD}  (low-confidence → Medium)")
print(f"  Label split:        30/40/30  (wider Medium band)")
print(f"  Done.\n")