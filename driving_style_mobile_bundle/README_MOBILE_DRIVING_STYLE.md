Driving Style Classification Mobile Bundle
=========================================

Overview
--------
This bundle provides a lightweight TensorFlow Lite model to classify driving style windows into three classes: calm, normal, aggressive. It mirrors the cleaned PyTorch model architecture with embedded feature standardization (mean & scale) so you can feed raw feature vectors directly (same scale as original numeric units) and obtain class probabilities.

Contents
--------
- driving_style_model.tflite  (TFLite model with embedded StandardScaler and softmax output)
- driving_style_features.json (Metadata: feature order, scaler mean/scale, class labels)
- driving_style_label_encoder_clean.json (Canonical class label order)
- sample_window_features.csv (Example single window feature row in expected column order)
- README_MOBILE_DRIVING_STYLE.md (This guide)

Input Spec
----------
Model expects a 1D float32 vector length 27 ordered exactly as in `driving_style_features.json` under `feature_columns`:
1 rpm_mean
2 rpm_std
3 rpm_max
4 speed_mean
5 speed_std
6 speed_max
7 throttle_mean
8 throttle_std
9 maf_mean
10 maf_std
11 accel_mean
12 accel_std
13 accel_max
14 accel_min
15 pedal_rate_mean
16 pedal_rate_std
17 speed_entropy
18 rpm_entropy
19 accel_events
20 brake_events
21 total_events
22 engine_load_mean
23 engine_load_std
24 moving_efficiency
25 moving_ratio
26 traffic_state_num (categorical encoded as integer) 
27 eco_score

Preprocessing
-------------
Standardization `(x - mean) / scale` is already embedded. Provide raw numeric values; do not pre-scale. If you wish to pre-scale on device instead, you may remove/ignore the Lambda layer by exporting a variant (not included here).

Generating Features On Device
-----------------------------
You must compute window features externally from raw telemetry stream (speed, rpm, throttle, pedal position, mass air flow). Steps per time window (default 15s window, 7.5s stride):
1 Aggregate statistics: mean, std, max, min for rpm, speed, throttle, maf, acceleration, pedal rate.
2 Compute acceleration (delta speed / delta time) and pedal_rate (delta pedal position / delta time) per sample before aggregating.
3 Entropy: Use normalized histogram (e.g., 10 bins) of speed and rpm values within window; Shannon entropy `-sum(p*log(p))`.
4 Event counts: accel_events = count of acceleration > threshold (e.g. 1.5 m/s^2); brake_events = count of acceleration < -1.5 m/s^2; total_events = sum.
5 Engine load mean/std: If unavailable, set zeros.
6 moving_efficiency: speed_mean / max(rpm_mean, 1).
7 moving_ratio: fraction of samples where speed > 0.
8 traffic_state_num: map traffic_state string to integer (0=unknown,1=normal,2=traffic_jam,3=free for example). Use consistent mapping across all windows.
9 eco_score: optional derived ratio speed_mean / (rpm_mean + 1) scaled; if not computed set 0.

Output
------
Softmax probabilities vector length 3 ordered as classes in `driving_style_features.json['classes']`. Highest probability index → predicted style.

Example TFLite Inference (Python)
---------------------------------
```python
import numpy as np
import json
import tensorflow as tf

# Load metadata
meta = json.load(open('driving_style_features.json'))
feature_order = meta['feature_columns']

# Load TFLite model
interpreter = tf.lite.Interpreter(model_path='driving_style_model.tflite')
interpreter.allocate_tensors()
input_details = interpreter.get_input_details()[0]
output_details = interpreter.get_output_details()[0]

# Load sample window
import csv
row = next(csv.DictReader(open('sample_window_features.csv')))
vector = np.array([float(row[c]) for c in feature_order], dtype=np.float32)[None, :]

interpreter.set_tensor(input_details['index'], vector)
interpreter.invoke()
probs = interpreter.get_tensor(output_details['index'])[0]
classes = meta['classes']
pred = classes[int(probs.argmax())]
print('Probabilities:', dict(zip(classes, probs)))
print('Prediction:', pred)
```

Android Usage Outline (Kotlin)
------------------------------
1 Place `driving_style_model.tflite` in `app/src/main/ml/`.
2 Use TensorFlow Lite Task Library or Interpreter:
```kotlin
val model = File(context.filesDir, "driving_style_model.tflite")
val interpreter = Interpreter(model)
val input = FloatArray(27) { /* fill in feature values */ }
val inputBuffer = ByteBuffer.allocateDirect(27 * 4).order(ByteOrder.nativeOrder())
input.forEach { inputBuffer.putFloat(it) }
val outputBuffer = ByteBuffer.allocateDirect(3 * 4).order(ByteOrder.nativeOrder())
interpreter.run(inputBuffer, outputBuffer)
outputBuffer.rewind()
val probs = FloatArray(3) { outputBuffer.getFloat() }
val classes = listOf("calm", "normal", "aggressive")
val predicted = classes[probs.indices.maxBy { probs[it] }]
```

Quality / Validation
--------------------
Use `validate_tflite_driving_style.py` (outside bundle) to approximate parity between PyTorch and TFLite. Minor numerical differences (<0.05 max prob diff) are acceptable.

Extensibility
-------------
To add a new class or feature: retrain with updated feature list, regenerate scaler stats, re-export TFLite.

Versioning
----------
Artifacts produced on: 2025-11-21
Retraining script: `train_clean_driving_style.py`
Export script: `export_tflite_driving_style.py`

Licensing / Safety
------------------
Ensure local regulations allow automated style assessment. Model heuristic-derived; not a definitive safety certifier.
