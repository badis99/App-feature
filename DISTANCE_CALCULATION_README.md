# YOLO11-Style Distance Calculation for Android

This implementation brings YOLO11's `DistanceCalculation` functionality to your Android application, enabling real-time distance measurement between detected objects.

## What's New

### 1. **DistanceCalculation Class** (`DistanceCalculation.kt`)
A comprehensive Android implementation that calculates distances between detected objects, similar to the Python YOLO11 `solutions.DistanceCalculation`.

**Features:**
- ✅ Pixel distance calculation between object centroids
- ✅ Real-world distance estimation using depth maps or planar geometry
- ✅ Support for multiple distance calculation methods
- ✅ Configurable thresholds and tracking limits
- ✅ Distance pair filtering and sorting
- ✅ Integration with existing PlanarDistanceEstimator and depth predictors

### 2. **Enhanced OverlayView** (`OverlayView.kt`)
Updated to visualize distance measurements between objects.

**New Features:**
- Draws dashed yellow lines connecting object pairs
- Shows distance measurements at midpoints
- Displays distances in appropriate units (cm for < 1m, meters otherwise)
- Configurable on/off with `showDistanceLines` property

### 3. **MainActivity Integration**
Automatically calculates and displays distances between all detected objects in real-time.

## Usage

### Basic Usage (Already Integrated)

The distance calculation is now automatically applied to your camera feed. When 2 or more objects are detected, you'll see:
- Yellow dashed lines connecting object pairs
- Distance measurements displayed at line midpoints
- Log output with distance summaries

### Configuration

Adjust distance calculation parameters in `MainActivity.kt`:

```kotlin
private val distanceCalculation by lazy { 
    DistanceCalculation(PlanarDistanceEstimator, null).apply {
        pixelDistanceThreshold = 30f    // Minimum pixel distance to show
        maxPairsToTrack = 8              // Max pairs to display
        showAllPairs = false             // false = show only closest pairs
        useDepthForDistance = true       // Use depth map when available
    }
}
```

Toggle distance line visualization:

```kotlin
overlayView.showDistanceLines = true  // or false to hide
```

### Advanced Usage Examples

#### 1. Filter by Object Type

```kotlin
// Only show distances between vehicles
val vehicleLabels = setOf("car", "truck", "bus", "motorcycle")
val filteredResult = distanceCalculation.filterPairsByLabels(
    distanceResult.distancePairs,
    allowedLabels = vehicleLabels
)
```

#### 2. Get Closest Pair

```kotlin
val closestPair = distanceCalculation.getClosestPair(distanceResult)
if (closestPair != null) {
    Log.i("Distance", "Closest objects: ${closestPair.detection1.label} and ${closestPair.detection2.label}")
    Log.i("Distance", "Distance: ${distanceCalculation.formatDistance(closestPair.realWorldDistanceM)}")
}
```

#### 3. Track Specific Object Distances

```kotlin
// Get all distances for detection ID 0
val pairsForObject = distanceCalculation.getPairsForDetection(distanceResult, detectionId = 0)
pairsForObject.forEach { pair ->
    Log.d("Distance", "Distance to ${pair.detection2.label}: ${distanceCalculation.formatDistance(pair.realWorldDistanceM)}")
}
```

#### 4. Custom Distance Calculation

```kotlin
val result = distanceCalculation.calculate(
    boxes = detectionBoxes,
    labels = detectionLabels,
    confidences = detectionScores,
    frameWidth = 640,
    frameHeight = 480,
    depthMap = depthArray,      // Optional: from DepthPro
    depthWidth = depthW,
    depthHeight = depthH
)

// Access results
result.distancePairs.forEach { pair ->
    println("${pair.detection1.label} ↔ ${pair.detection2.label}: ${pair.realWorldDistanceM}m")
}
```

## How It Works

### Distance Calculation Methods

The system uses multiple methods to estimate distances:

1. **Depth-Based Distance** (Most Accurate)
   - Uses DepthPro depth maps when available
   - Samples depth at object centroids and bottom edges
   - Converts to 3D coordinates for accurate spatial distances

2. **Planar Geometry** (Fallback)
   - Uses `PlanarDistanceEstimator` for objects on ground plane
   - Applies camera intrinsics and extrinsics
   - Works without depth maps

3. **Pixel Distance** (Baseline)
   - Simple 2D Euclidean distance in image space
   - Always available as fallback

### Distance Between Objects

The system calculates real-world distances using:

**For objects at similar depths:**
```
d = √((x₂-x₁)² + (y₂-y₁)²) × (avg_distance / focal_length)
```

**For objects at different depths:**
- Unprojects both centroids to 3D world coordinates
- Calculates 3D Euclidean distance
- Accounts for perspective and depth differences

## API Reference

### DistanceCalculation Class

#### Constructor
```kotlin
DistanceCalculation(
    distanceEstimator: PlanarDistanceEstimator? = PlanarDistanceEstimator,
    depthProvider: DepthDistanceProvider? = null
)
```

#### Methods

**calculate()** - Main processing method
```kotlin
fun calculate(
    boxes: List<RectF>,
    labels: List<String>,
    confidences: List<Float>,
    frameWidth: Int,
    frameHeight: Int,
    depthMap: FloatArray? = null,
    depthWidth: Int = 0,
    depthHeight: Int = 0
): DistanceResult
```

**filterPairsByLabels()** - Filter pairs by object types
```kotlin
fun filterPairsByLabels(
    pairs: List<DistancePair>,
    allowedLabels: Set<String>? = null,
    excludeLabels: Set<String>? = null
): List<DistancePair>
```

**getClosestPair()** - Get the pair with minimum distance
```kotlin
fun getClosestPair(result: DistanceResult): DistancePair?
```

**formatDistance()** - Format distance for display
```kotlin
fun formatDistance(distanceM: Float?): String
// Returns: "50cm", "2.5m", "15m", or "N/A"
```

### Data Classes

#### Detection
```kotlin
data class Detection(
    val box: RectF,
    val label: String,
    val confidence: Float,
    val id: Int,
    val centroid: PointF,
    val distanceM: Float?
)
```

#### DistancePair
```kotlin
data class DistancePair(
    val detection1: Detection,
    val detection2: Detection,
    val pixelDistance: Float,
    val realWorldDistanceM: Float?,
    val confidence: Float
)
```

#### DistanceResult
```kotlin
data class DistanceResult(
    val detections: List<Detection>,
    val distancePairs: List<DistancePair>,
    val frameWidth: Int,
    val frameHeight: Int,
    val timestamp: Long
)
```

## Comparison with Python YOLO11

### Python (from ultralytics.solutions)
```python
from ultralytics import solutions

distancecalculator = solutions.DistanceCalculation(
    model="yolo11n.pt",
    show=True
)

while cap.isOpened():
    success, im0 = cap.read()
    results = distancecalculator(im0)
    video_writer.write(results.plot_im)
```

### Android (this implementation)
```kotlin
val distanceCalculation = DistanceCalculation(
    distanceEstimator = PlanarDistanceEstimator
)

// In your camera/image processing loop:
val result = distanceCalculation.calculate(
    boxes, labels, confidences,
    frameWidth, frameHeight,
    depthMap, depthWidth, depthHeight
)

overlayView.updateDetectionsWithDistance(detections, width, height, result)
```

## Performance Considerations

1. **Threshold Tuning**: Adjust `pixelDistanceThreshold` to filter out very close objects
2. **Pair Limiting**: Use `maxPairsToTrack` to control computational load
3. **Depth Throttling**: Depth prediction runs every N frames (configurable)
4. **Selective Filtering**: Use label filtering to focus on relevant object pairs

## Troubleshooting

**Lines not showing?**
- Check `overlayView.showDistanceLines = true`
- Ensure at least 2 objects are detected
- Verify `pixelDistanceThreshold` isn't too high

**Inaccurate distances?**
- Calibrate camera intrinsics (fx, fy, cx, cy)
- Set proper camera height and pitch in `PlanarDistanceEstimator`
- Use depth maps for better accuracy

**Too many lines?**
- Reduce `maxPairsToTrack`
- Increase `pixelDistanceThreshold`
- Set `showAllPairs = false`
- Use label filtering

## Future Enhancements

Possible extensions:
- Collision warning system based on distances
- Distance history tracking over time
- Speed estimation from distance changes
- Customizable visualization styles
- Distance-based object grouping
- Export distance data for analysis

## License

Same as your main project.
