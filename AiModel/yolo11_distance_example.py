"""
YOLO11 Distance Calculation Example
Based on the official ultralytics.solutions.DistanceCalculation

This script demonstrates how to use YOLO11's DistanceCalculation to measure
distances between detected objects in a video. The Android implementation
in this project replicates this functionality.

Usage:
    python yolo11_distance_example.py --video path/to/video.mp4

Requirements:
    pip install ultralytics opencv-python
"""

import cv2
import argparse
from pathlib import Path

try:
    from ultralytics import solutions
    ULTRALYTICS_AVAILABLE = True
except ImportError:
    ULTRALYTICS_AVAILABLE = False
    print("⚠️  ultralytics not installed. Install with: pip install ultralytics")
    print("This is a reference example - the Android implementation is available in DistanceCalculation.kt")


def run_distance_calculation(video_path: str, model_path: str = "yolo11n.pt", output_path: str = "distance_output.avi"):
    """
    Run YOLO11 distance calculation on a video file
    
    Args:
        video_path: Path to input video
        model_path: Path to YOLO model (default: yolo11n.pt)
        output_path: Path for output video
    """
    if not ULTRALYTICS_AVAILABLE:
        print("Cannot run - ultralytics not available")
        return
    
    # Open video file
    cap = cv2.VideoCapture(video_path)
    assert cap.isOpened(), f"Error reading video file: {video_path}"

    # Get video properties
    w = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH))
    h = int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
    fps = int(cap.get(cv2.CAP_PROP_FPS))
    
    print(f"📹 Video: {w}x{h} @ {fps}fps")

    # Video writer
    fourcc = cv2.VideoWriter_fourcc(*"mp4v")
    video_writer = cv2.VideoWriter(output_path, fourcc, fps, (w, h))

    # Initialize distance calculation object
    print(f"🚀 Initializing DistanceCalculation with {model_path}")
    distancecalculator = solutions.DistanceCalculation(
        model=model_path,  # path to the YOLO11 model file
        show=True,         # display the output
    )

    frame_count = 0
    
    # Process video
    print("🎬 Processing video...")
    while cap.isOpened():
        success, im0 = cap.read()

        if not success:
            print("✅ Video processing complete!")
            break

        # Run distance calculation
        results = distancecalculator(im0)
        
        frame_count += 1
        if frame_count % 30 == 0:  # Print progress every 30 frames
            print(f"   Processed {frame_count} frames...")

        # Write the processed frame
        video_writer.write(results.plot_im)

    # Cleanup
    cap.release()
    video_writer.release()
    cv2.destroyAllWindows()
    
    print(f"💾 Output saved to: {output_path}")
    print(f"📊 Total frames processed: {frame_count}")


def main():
    """Main entry point"""
    parser = argparse.ArgumentParser(
        description="YOLO11 Distance Calculation Demo (Python)",
        formatter_class=argparse.RawDescriptionHelpFormatter,
        epilog="""
Examples:
  python yolo11_distance_example.py --video test_video.mp4
  python yolo11_distance_example.py --video traffic.mp4 --model yolo11n.pt --output results.avi

Note: 
  This is a reference implementation showing the Python API that inspired
  the Android implementation in DistanceCalculation.kt
  
  The Android version provides:
  - Real-time camera processing
  - Depth map integration (DepthPro)
  - Planar geometry fallback
  - Configurable visualization
        """
    )
    
    parser.add_argument(
        "--video",
        type=str,
        default="path/to/video.mp4",
        help="Path to input video file"
    )
    
    parser.add_argument(
        "--model",
        type=str,
        default="yolo11n.pt",
        help="Path to YOLO11 model file (default: yolo11n.pt)"
    )
    
    parser.add_argument(
        "--output",
        type=str,
        default="distance_output.avi",
        help="Path for output video (default: distance_output.avi)"
    )
    
    args = parser.parse_args()
    
    # Check if video exists
    if not Path(args.video).exists():
        print(f"❌ Error: Video file not found: {args.video}")
        print(f"\n💡 This is a reference example based on:")
        print(f"   https://docs.ultralytics.com/guides/distance-calculation/")
        print(f"\n📱 For Android implementation, see:")
        print(f"   - DistanceCalculation.kt")
        print(f"   - DISTANCE_CALCULATION_README.md")
        return
    
    # Run distance calculation
    run_distance_calculation(args.video, args.model, args.output)


if __name__ == "__main__":
    print("=" * 70)
    print("YOLO11 Distance Calculation - Python Reference Implementation")
    print("=" * 70)
    print()
    
    main()
    
    print()
    print("=" * 70)
    print("🤖 Android Implementation Available!")
    print("=" * 70)
    print("The same functionality is now available in your Android app:")
    print("  • DistanceCalculation.kt - Main distance calculation class")
    print("  • OverlayView.kt - Visual distance line rendering")
    print("  • MainActivity.kt - Integrated processing pipeline")
    print()
    print("See DISTANCE_CALCULATION_README.md for usage examples.")
    print("=" * 70)
