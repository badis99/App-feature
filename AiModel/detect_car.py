import argparse
import os
from pathlib import Path

import numpy as np
from PIL import Image

try:
    from ultralytics import YOLO
except Exception as e:
    raise SystemExit(
        "ultralytics is required. Install with: pip install -r requirements.txt\nOriginal error: %s" % e
    )


def parse_args():
    p = argparse.ArgumentParser(
        description=(
            "Run YOLO11 on an image and list/save detections for selected classes. "
            "Default classes: person,bicycle,car,motorcycle,bus,train,traffic light"
        )
    )
    p.add_argument("--source", "-s", required=True, help="Path to image file")
    p.add_argument("--weights", "-w", default="yolo11n.pt", help="Path to weights file (default: yolo11n.pt)")
    p.add_argument("--conf", type=float, default=0.5, help="Confidence threshold (default: 0.25)")
    p.add_argument("--imgsz", type=int, default=640, help="Inference image size (default: 640)")
    p.add_argument("--classes", "-c", default="person,bicycle,car,motorcycle,bus,train,traffic light",
                   help=("Comma-separated class names or ids to detect. "
                         "Examples: '0,1,2' or 'person,car,traffic light'"))
    p.add_argument("--output", "-o", default=None, help="Output annotated image path (default: annotated_<input>)")
    return p.parse_args()


def main():
    args = parse_args()
    source = args.source
    weights = args.weights
    conf = args.conf
    imgsz = args.imgsz

    if not os.path.isfile(source):
        raise SystemExit(f"Source image not found: {source}")
    if not os.path.isfile(weights):
        raise SystemExit(f"Weights file not found: {weights} (expected in workspace).")

    print(f"Loading model from {weights} ...")
    model = YOLO(weights)

    # model.names gives class id -> name mapping (COCO 80 expected)
    names = getattr(model, "names", None) or getattr(model.model, "names", None) or {}

    # Build allowed class id list from --classes
    def _normalize(s: str) -> str:
        return s.strip().lower().replace("_", " ").replace("-", "-")

    requested = [t.strip() for t in (args.classes or "").split(",") if t.strip()]
    allowed_ids = []
    # If user passed ids, accept them; otherwise map names to ids
    for token in requested:
        if token.isdigit():
            allowed_ids.append(int(token))
        else:
            norm = _normalize(token)
            # find id by name (case-insensitive; allow space/underscore variants)
            found = None
            for cid, cname in (names or {}).items():
                if _normalize(str(cname)) == norm:
                    found = int(cid)
                    break
            if found is None:
                # special-case common variants
                if norm in {"trafficlight", "traffic light", "traffic-light"}:
                    # try to find 'traffic light'
                    for cid, cname in (names or {}).items():
                        if _normalize(str(cname)) in {"traffic light", "trafficlight", "traffic-light"}:
                            found = int(cid)
                            break
            if found is not None:
                allowed_ids.append(found)
            else:
                print(f"Warning: class '{token}' not found in model names; ignoring.")

    # Fallback to a default set if nothing parsed
    if not allowed_ids:
        allowed_ids = [0, 1, 2, 3, 5, 6, 9]  # person,bicycle,car,motorcycle,bus,train,traffic light

    print(f"Running inference on {source} (imgsz={imgsz}, conf={conf}, classes={allowed_ids}) ...")
    results = model.predict(source=source, imgsz=imgsz, conf=conf, verbose=False, classes=allowed_ids)

    if len(results) == 0:
        print("No results returned by model.")
        return

    res = results[0]

    detections = []
    if hasattr(res, "boxes") and len(res.boxes) > 0:
        # res.boxes.cls, res.boxes.conf, res.boxes.xyxy
        try:
            cls_arr = res.boxes.cls.cpu().numpy().astype(int)
            conf_arr = res.boxes.conf.cpu().numpy()
            xyxy = res.boxes.xyxy.cpu().numpy()
        except Exception:
            # If tensors are already numpy
            cls_arr = np.array(res.boxes.cls).astype(int)
            conf_arr = np.array(res.boxes.conf)
            xyxy = np.array(res.boxes.xyxy)

        for i, c in enumerate(cls_arr):
            if int(c) in allowed_ids:
                bbox = xyxy[i].tolist()  # [x1, y1, x2, y2]
                score = float(conf_arr[i])
                detections.append({
                    "bbox": bbox,
                    "conf": score,
                    "class_id": int(c),
                    "name": (names or {}).get(int(c), str(int(c)))
                })

    print(f"Found {len(detections)} detection(s) with conf >= {conf}")
    for i, det in enumerate(detections, 1):
        x1, y1, x2, y2 = det["bbox"]
        print(f"#{i}: {det['name']} (id={det['class_id']}) conf={det['conf']:.3f} bbox=[{x1:.1f}, {y1:.1f}, {x2:.1f}, {y2:.1f}]")

    # Save annotated image
    out_path = args.output
    if out_path is None:
        inp_name = Path(source).stem
        out_path = f"annotated_{inp_name}.jpg"

    try:
        annotated = res.plot()  # returns numpy array (H,W,3)
        im = Image.fromarray(annotated)
        im.save(out_path)
        print(f"Annotated image saved to: {out_path}")
    except Exception as e:
        print(f"Could not save annotated image: {e}")


if __name__ == "__main__":
    main()
