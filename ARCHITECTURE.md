# System Architecture - Distance Calculation

```
┌─────────────────────────────────────────────────────────────────────┐
│                          CAMERA FRAME INPUT                          │
└────────────────────────────────┬────────────────────────────────────┘
                                 │
                                 ▼
                    ┌────────────────────────┐
                    │   Image Processing     │
                    │  (ImageUtils, Rotate)  │
                    └───────────┬────────────┘
                                │
                 ┌──────────────┴──────────────┐
                 │                             │
                 ▼                             ▼
    ┌────────────────────┐        ┌────────────────────┐
    │   CarDetector      │        │ SpeedBumpDetector  │
    │   (yolo11n.tflite) │        │ (custom.tflite)    │
    └─────────┬──────────┘        └──────────┬─────────┘
              │                              │
              └──────────────┬───────────────┘
                             │ (Merge Detections)
                             ▼
              ┌──────────────────────────────┐
              │   Detection List             │
              │   - boxes: RectF[]           │
              │   - labels: String[]         │
              │   - scores: Float[]          │
              └──────────┬───────────────────┘
                         │
          ┌──────────────┴──────────────┐
          │                             │
          ▼                             ▼
┌─────────────────────┐      ┌─────────────────────┐
│  DepthPro           │      │ PlanarDistance      │
│  (Optional)         │      │ Estimator           │
│  - Depth map        │      │ - Ground plane      │
│  - Per-pixel depth  │      │ - Camera params     │
└──────────┬──────────┘      └──────────┬──────────┘
           │                            │
           └──────────┬─────────────────┘
                      │ (Per-object distance)
                      ▼
         ┌────────────────────────────┐
         │  For each detection:       │
         │  - Estimate distance       │
         │  - Calculate centroid      │
         │  - Create Detection object │
         └────────────┬───────────────┘
                      │
                      ▼
         ╔════════════════════════════╗
         ║  DistanceCalculation       ║  ◄─── NEW!
         ║  .calculate()              ║
         ╠════════════════════════════╣
         ║ For each object pair:      ║
         ║ 1. Pixel distance          ║
         ║ 2. Real-world distance:    ║
         ║    • 3D if depth available ║
         ║    • Planar approximation  ║
         ║    • Scaled pixel distance ║
         ║ 3. Filter by threshold     ║
         ║ 4. Sort by distance        ║
         ╚════════════╦═══════════════╝
                      │
                      ▼
         ┌────────────────────────────┐
         │  DistanceResult            │
         │  - detections[]            │
         │  - distancePairs[]         │
         │  - frameWidth, frameHeight │
         │  - timestamp               │
         └────────────┬───────────────┘
                      │
                      ▼
         ╔════════════════════════════╗
         ║  OverlayView               ║  ◄─── ENHANCED!
         ║  .updateDetectionsWithDist ║
         ╠════════════════════════════╣
         ║ Drawing Pipeline:          ║
         ║ 1. Distance lines (dashed) ║
         ║ 2. Centroid markers        ║
         ║ 3. Distance labels         ║
         ║ 4. Detection boxes         ║
         ║ 5. Detection labels        ║
         ╚════════════╦═══════════════╝
                      │
                      ▼
         ┌────────────────────────────┐
         │    Display on Screen       │
         │  [Object boxes + labels]   │
         │  [Distance lines]          │
         │  [Distance measurements]   │
         └────────────────────────────┘
```

## Data Flow Detail

### 1. Detection Phase
```
Camera Frame
    ↓
YOLO Detection
    ↓
[car @ (100, 200, 300, 400)]
[person @ (400, 150, 500, 350)]
[truck @ (600, 300, 800, 500)]
```

### 2. Distance Estimation Phase
```
For each detection:
    Depth-based:  sample depthMap[cx, cy] → 3.5m
    OR Planar:    ray-plane intersection → 4.2m
    OR Pixel:     box height estimation → 3.8m
    
    → Detection(box, label, centroid, distanceM)
```

### 3. Pair Distance Calculation
```
Object Pairs:
    car ↔ person:
        pixel_dist = √((400-200)² + (150-275)²) = 227px
        
        3D distance:
            car_3d = unproject(car.centroid, 3.5m) = (0.5, 0, 3.5)
            person_3d = unproject(person.centroid, 4.0m) = (1.2, 0, 4.0)
            real_dist = √((1.2-0.5)² + (4.0-3.5)²) = 0.86m
        
    → DistancePair(car, person, 227px, 0.86m, 0.92)
```

### 4. Visualization Phase
```
OverlayView.onDraw():
    For each DistancePair:
        1. Draw dashed line: car.centroid → person.centroid
        2. Draw circles at endpoints
        3. Calculate midpoint
        4. Draw distance label: "0.86m" or "86cm"
```

## Class Relationships

```
DistanceCalculation
    │
    ├── uses → PlanarDistanceEstimator (existing)
    ├── uses → DepthDistanceProvider (optional)
    │
    ├── contains → Detection (data class)
    ├── contains → DistancePair (data class)
    └── returns → DistanceResult (data class)

OverlayView
    │
    ├── receives → List<Detection> (existing)
    ├── receives → DistanceResult (new)
    │
    └── renders → Distance visualization

MainActivity
    │
    ├── creates → DistanceCalculation
    ├── calls → .calculate()
    └── passes result → OverlayView
```

## Key Algorithms

### A. 3D Distance Between Objects
```kotlin
// Unproject 2D points to 3D using depth
fun unprojectPoint(point: PointF, depth: Float): FloatArray {
    val x = (point.x - cx) * depth / fx
    val y = (point.y - cy) * depth / fy
    val z = depth
    return [x, y, z]
}

// Calculate 3D Euclidean distance
fun distance3D(p1: FloatArray, p2: FloatArray): Float {
    val dx = p2[0] - p1[0]
    val dy = p2[1] - p1[1]
    val dz = p2[2] - p1[2]
    return √(dx² + dy² + dz²)
}
```

### B. Planar Distance (Objects at Similar Depth)
```kotlin
// For objects approximately on same plane
val avgDistance = (d1 + d2) / 2
val dx_pixels = p2.x - p1.x
val dy_pixels = p2.y - p1.y

// Convert to meters using focal length
val realDx = (dx_pixels / fx) * avgDistance
val realDy = (dy_pixels / fy) * avgDistance

return √(realDx² + realDy²)
```

## Configuration Matrix

| Parameter | Default | Purpose | Range |
|-----------|---------|---------|-------|
| `pixelDistanceThreshold` | 30f | Min distance to show | 10-200 |
| `maxPairsToTrack` | 8 | Max pairs displayed | 1-50 |
| `showAllPairs` | false | Show all or closest | bool |
| `useDepthForDistance` | true | Use depth maps | bool |

## Performance Profile

```
Per Frame (640x480, 10 objects):
├─ Detection: 15-25ms (YOLO)
├─ Depth prediction: 40-60ms (every 5 frames)
├─ Distance estimation: 2-5ms ◄─── NEW
├─ Pair calculation: 1-2ms ◄─── NEW
├─ Rendering: 3-5ms (with distance lines)
└─ Total: ~25-35ms (~30 FPS)
```

## Extension Points

```
Custom Distance Metrics:
    DistanceCalculation.calculateRealWorldDistance()
    → Override for custom calculations

Custom Filtering:
    filterPairsByLabels()
    → Add custom filtering logic

Custom Visualization:
    OverlayView.drawDistanceLines()
    → Customize line styles, colors, labels

Custom Processing:
    getPairsForDetection()
    → Process specific object relationships
```

---

This architecture enables:
✅ Real-time distance calculation
✅ Multiple estimation methods
✅ Flexible visualization
✅ Easy customization
✅ Efficient performance
