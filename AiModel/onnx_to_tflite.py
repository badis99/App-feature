"""Convert Depth Pro ONNX model to TensorFlow SavedModel and then to TFLite.

Requirements:
  pip install onnx onnx-tf tensorflow

Usage:
  python onnx_to_tflite.py --onnx depth_pro.onnx --out depth_pro.tflite --saved saved_model_dir

Notes:
 - Depth Pro uses some advanced ops; conversion may require custom handling or newer TensorFlow.
 - If conversion fails, try exporting a simpler ONNX (smaller input) or use ONNX Runtime in Android instead.
"""

import argparse
import onnx
from onnx_tf.backend import prepare
import tensorflow as tf
from pathlib import Path


def convert(onnx_path: str, saved_model_dir: str, tflite_path: str):
    onnx_model = onnx.load(onnx_path)
    tf_rep = prepare(onnx_model)
    tf_rep.export_graph(saved_model_dir)
    print(f"Saved TensorFlow SavedModel to {saved_model_dir}")

    converter = tf.lite.TFLiteConverter.from_saved_model(saved_model_dir)
    # Enable supported optimizations
    converter.optimizations = [tf.lite.Optimize.DEFAULT]
    try:
        tflite_model = converter.convert()
        with open(tflite_path, "wb") as f:
            f.write(tflite_model)
        print(f"Wrote TFLite model to {tflite_path}")
    except Exception as e:
        print("TFLite conversion failed:", e)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--onnx", required=True)
    p.add_argument("--saved", default="saved_model")
    p.add_argument("--out", required=True)
    args = p.parse_args()
    convert(args.onnx, args.saved, args.out)


if __name__ == '__main__':
    main()
