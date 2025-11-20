Place models here:
 - `car_detector.tflite`: General YOLO (COCO) model. The app filters to person,bicycle,car,motorcycle,truck.
 - `speed_bumps.tflite`: Speed bump detector (custom). If your export is single-class, it's fine; the app accepts class id 0 or 80.

For first run without a model, the app will start but show no boxes.