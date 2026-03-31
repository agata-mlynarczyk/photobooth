# Photobooth

Author: Agata M

An Android photobooth app built for a one-night event. It shows a live preview, captures 4 photos on a countdown, places them into a custom frame, prints the final strip over Wi-Fi, and saves both the individual shots and the final strip on the phone.

This project is meant for direct install from Android Studio. It is not packaged for the Play Store.

## Features

- live camera preview
- one-tap session start
- optional hardware trigger with the volume-up button
- 4-photo capture flow with countdown sounds
- custom 4-slot frame compositing
- direct IPP printing to a Wi-Fi printer
- copy count selector from 1 to 4
- automatic saving of shots and strips to the phone gallery

## Quick Start

1. Open the project in Android Studio.
2. Let Android Studio install the required SDK and JDK components.
3. Connect an Android phone with USB debugging enabled.
4. Update the frame and printer settings if needed.
5. Press `Run` in Android Studio to install the app.
6. Do one full test session before the event.

## Requirements

- Android Studio
- Java 17 toolchain
- Android phone running Android 8.0 or newer
- printer on the same Wi-Fi network as the phone
- printer with IPP enabled
- 4x6 inch / 102x152 mm paper

Current Android app settings:

- package: `com.example.photobooth`
- `minSdk`: `26`
- `targetSdk`: `35`

## How The App Works

1. Guests stand in front of the phone and see the live preview.
2. Press `Start` or trigger the session with the configured Bluetooth remote.
3. The app takes 4 photos with a countdown between shots.
4. The photos are placed into the frame.
5. The app sends the strip to the printer automatically.
6. The 4 original photos and the final strip are saved on the phone.

## Personalize The Frame

The frame assets live here:

- [frame.png](app/src/main/assets/frame.png)
- [frame_spec.json](app/src/main/assets/frame_spec.json)

### Frame Requirements

Use a PNG file that is:

- portrait orientation
- designed for a 4x6 print
- already contains the final artwork, decoration, and text
- built with 4 image holes where the photos should appear

Place the PNG in:

```text
app/src/main/assets/frame.png
```

Then make sure `frame_spec.json` points at that file:

```json
"overlayAsset": "frame.png"
```

### Set The Photo Hole Coordinates

The app places the 4 captured photos into the rectangles defined in `frame_spec.json`:

```json
"slots": [
  { "x": 68, "y": 67, "width": 511, "height": 712 },
  { "x": 646, "y": 67, "width": 511, "height": 712 },
  { "x": 67, "y": 847, "width": 511, "height": 712 },
  { "x": 645, "y": 847, "width": 511, "height": 712 }
]
```

Each slot uses:

- `x`: left edge in pixels
- `y`: top edge in pixels
- `width`: hole width in pixels
- `height`: hole height in pixels

All values are measured in the full output image space.

### Best Way To Measure A New Frame

1. Open the frame PNG in Photopea, Photoshop, Figma, GIMP, or another editor with pixel coordinates.
2. Measure the top-left corner, width, and height of each of the 4 image holes.
3. Replace the 4 slot objects in `frame_spec.json`.
4. Print one test strip and fine-tune if needed.

The full output size is also defined in `frame_spec.json`:

```json
"outputWidth": 1224,
"outputHeight": 1836
```

Keep this at a 4x6 aspect ratio unless you intentionally want a different print shape.

## Change The Printer

Printer settings live in:

- [printer_config.json](app/src/main/assets/printer_config.json)

Current example:

```json
{
  "host": "192.168.1.100",
  "port": 631,
  "paperWidthMm": 102,
  "paperHeightMm": 152
}
```

To use a different printer:

1. Find the printer IPv4 address.
2. Replace the `host` value in `printer_config.json`.
3. Keep `port` as `631` unless your printer uses a different IPP port.
4. Keep the paper size aligned with the paper loaded in the printer.

For printing to work:

- the phone and printer must be on the same Wi-Fi
- IPP must be enabled on the printer
- the printer must support direct network printing
- borderless printing should be enabled on the printer if you want edge-to-edge output

## Android Setup

### 1. Open The Project

1. Install Android Studio.
2. Open this project folder.
3. Let Android Studio finish Gradle sync.
4. Accept any prompts to install missing SDK, Gradle, or Java components.

### 2. Enable Developer Mode On The Phone

On the Android phone:

1. Open `Settings`.
2. Open `About phone`.
3. Tap `Build number` 7 times.
4. Go back to `System`.
5. Open `Developer options`.
6. Enable `USB debugging`.

### 3. Install The App

1. Connect the phone with USB.
2. Unlock the phone.
3. Accept the `Allow USB debugging` prompt.
4. In Android Studio, select the phone in the device dropdown.
5. Press `Run`.

Android Studio will build and install the app directly on the phone.

## Saved Photos

Each session saves:

- 4 individual shots
- 1 final strip

Files use timestamp-based names, for example:

- `20260331_214501_shot_1.jpg`
- `20260331_214501_shot_2.jpg`
- `20260331_214501_shot_3.jpg`
- `20260331_214501_shot_4.jpg`
- `20260331_214501_strip.jpg`

Shared copies are exported into:

```text
DCIM/Photobooth
```

## Party Checklist

Before the event:

1. Confirm the frame alignment with a real print.
2. Confirm the printer IP is correct.
3. Confirm the phone and printer are on the same Wi-Fi.
4. Confirm IPP is enabled on the printer.
5. Confirm 4x6 paper is loaded.
6. Confirm borderless printing is enabled if required.
7. Confirm photos appear in `DCIM/Photobooth`.
8. Confirm the Bluetooth remote still maps to volume up.

## Troubleshooting

### The Frame Is Misaligned

- re-measure the 4 slot rectangles in `frame_spec.json`
- make sure the frame PNG and slot coordinates refer to the same output size
- do one print test after each change

### The Printer Does Not Print

- check that the IP in `printer_config.json` is correct
- check that the phone and printer are on the same Wi-Fi
- check that IPP is enabled on the printer
- check that the printer still accepts 4x6 paper

### The Print Has White Borders

- enable borderless printing on the printer
- verify the paper type matches the loaded paper
- do a direct gallery print test to confirm the printer itself can print edge-to-edge

### The App Does Not Install

- make sure USB debugging is enabled
- unlock the phone before pressing `Run`
- accept the `Allow USB debugging` prompt
- let Android Studio finish Gradle sync first

## Important Files

- [MainActivity.kt](app/src/main/java/com/example/photobooth/MainActivity.kt): camera flow, countdown, sounds, copy selector, hardware trigger handling
- [PhotostripComposer.kt](app/src/main/java/com/example/photobooth/PhotostripComposer.kt): strip rendering and compositing
- [FrameSpec.kt](app/src/main/java/com/example/photobooth/FrameSpec.kt): frame configuration model
- [DirectPrintClient.kt](app/src/main/java/com/example/photobooth/DirectPrintClient.kt): direct IPP printing
- [PrinterConfig.kt](app/src/main/java/com/example/photobooth/PrinterConfig.kt): printer and paper settings
- [SessionExport.kt](app/src/main/java/com/example/photobooth/SessionExport.kt): saving shots and strips to the phone
