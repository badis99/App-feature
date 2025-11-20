"""Conversion script: ml-depth-pro (Depth Pro) to ONNX for Android.

Run inside a Python env with ml-depth-pro installed.

Steps:
 1. git clone https://github.com/apple/ml-depth-pro
 2. cd ml-depth-pro
 3. conda create -n depth-pro -y python=3.9
 4. conda activate depth-pro
 5. pip install -e .
 6. python ../MyApplication/AiModel/convert_depth_pro_to_onnx.py --checkpoint ./checkpoints/depth_pro.pt --out depth_pro.onnx

After export you can optionally quantize:
  python -m onnxruntime.quantization.quantize_dynamic --input depth_pro.onnx --output depth_pro_int8.onnx --op_types_to_quantize MatMul --per_channel

Then copy ONNX file into Android assets (e.g., app/src/main/assets/depth_pro_int8.onnx).
"""

import argparse
import torch
import depth_pro
from pathlib import Path


def load_model(checkpoint_path: str):
    model, transform = depth_pro.create_model_and_transforms()
    state = torch.load(checkpoint_path, map_location="cpu")
    if "model" in state:
        model.load_state_dict(state["model"], strict=False)
    else:
        model.load_state_dict(state, strict=False)
    model.eval()
    return model, transform


def dummy_input(image_size=(896, 1152)):
    # Depth Pro uses variable sizes; choose a reasonably high resolution maintaining 7:9 ratio example.
    # Adjust to the size you will feed on device (smaller for performance).
    c = 3
    h, w = image_size
    return torch.randn(1, c, h, w)


def export(model: torch.nn.Module, out_path: str, image_size=(1536, 1536)):
    # We need both canonical inverse depth and fov_deg outputs for metric scaling on device.
    model.eval()
    x = dummy_input(image_size)
    with torch.no_grad():
        # Run forward once to ensure modules initialized.
        inv_depth, fov_deg = model.forward(x)
        torch.onnx.export(
            model,
            x,
            out_path,
            input_names=["image"],
            output_names=["canonical_inverse_depth","fov_deg"],
            opset_version=17,
            do_constant_folding=True,
            dynamic_axes={
                "image": {2: "height", 3: "width"},
                "canonical_inverse_depth": {2: "height", 3: "width"},
                "fov_deg": {0: "batch"},
            },
        )
    print(f"Exported ONNX model with inverse depth + fov to {out_path}")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--checkpoint", required=True)
    parser.add_argument("--out", required=True)
    parser.add_argument("--height", type=int, default=896)
    parser.add_argument("--width", type=int, default=1152)
    args = parser.parse_args()
    model, _ = load_model(args.checkpoint)
        export(model, args.out, (args.height, args.width))
        p = Path(args.out)
        hint = p.with_suffix(".int8.onnx")
        print(f"Optional quantization:
    python -m onnxruntime.quantization.quantize_dynamic --input {args.out} --output {hint} --op_types_to_quantize MatMul --per_channel")


if __name__ == "__main__":
    main()