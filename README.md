# DataWalkBlue

DataWalkBlue is an Android app that helps you **discover and track nearby Bluetooth devices** and visualize their estimated positions and movement on a map while you walk.

This repository is a **study / prototype project**. It was created using **AI Agent Programming**. It comes **without any warranty**. It is vibe coded and experimental, besides some sanity testing, there has not been actual scientific (quantitative) validation or calibration performed. It can only estimate distances using RSSI (signal strengh), which is influenced by a lot of factors, like you holding your phone (blocking signal behind you), objects reflecting, walls blocking, different devices and antennas and so on.

The app is intended for research and educational purposes only. 

## Table of Contents

- [What the app does](#what-the-app-does)
- [Tracking (how device tracking works)](#tracking-how-device-tracking-works)
- [Zoom + pan UX (Live + Replay + Calibration)](#zoom--pan-ux-live--replay--calibration)
- [Path building](#path-building)
- [Collision detection](#collision-detection)
- [Data download and stitching (including Overpass API)](#data-download-and-stitching-including-overpass-api)
- [Privacy: no device data is stored (MAC)](#privacy-no-device-data-is-stored-mac)
- [KalmanFilter (why it is used)](#kalmanfilter-why-it-is-used)
- [Estimation Techniques](#estimation-techniques)
- [Position Fusing](#position-fusing)
- [Filters in the maps](#filters-in-the-maps)
- [UWB status (testing only)](#uwb-status-testing-only)
- [Not implemented: more accurate Bluetooth positioning technologies](#not-implemented-more-accurate-bluetooth-positioning-technologies)
- [Changelog](#changelog)
- [License](#license)
- [Disclaimer](#disclaimer)



![Data Walk Demo](docs/preview-app-dashboard.png)

## What the app does

- Track Bluetooth devices in the vicinity (based on scan results)
- Estimate device distance from signal strength (RSSI)
- Build a movement path over time
- Estimate per-device positions over time relative to your walk track
- Mark and filter estimated device positions that land inside mapped buildings/obstacles (see “Collision” below)
- Download and stitch map data for offline / local rendering (including OpenStreetMap via Overpass)
- Provide filters in the map UI to reduce clutter and focus on specific devices or signals
- Replay recorded sessions and export data (GeoJSON)

## Tracking (how device tracking works)

The app continuously scans for nearby Bluetooth devices and converts the raw scan results into a stream of observations per device.

At a high level:

- A **Bluetooth scan** produces repeated observations for devices in range.
- Each observation includes (among other fields) the **received signal strength** (RSSI).
- The app uses RSSI to compute an **approximate distance**. RSSI-based distance is inherently noisy and strongly influenced by:
  - Body blocking / device orientation
  - Multipath reflections indoors
  - Antenna differences across phones
  - Environmental changes (doors, people, metal)

Because of that, the app applies smoothing and fusion techniques (see **Estimation Techniques** and **Position Fusing** below) before visualizing positions.

The app supports multiple estimation approaches:

- **Baseline**: 1D Kalman filter on RSSI + 2D Kalman filter on position (original method).
- **Extended Kalman Filter (EKF)**: Tracks position and velocity with a motion model and nonlinear range measurements.
- **Particle Filter**: Monte Carlo sampling for heavy-tailed noise and multimodal distributions.

You can switch between these modes in Settings or the Live Map (see **Estimation Techniques** section for details).

## Zoom + pan UX (Live + Replay + Calibration)

The canvas-based maps support pinch-zoom and panning:

- Zooming is **anchored to your fingers** (gesture centroid), so it feels natural.
- Panning speed is **independent of zoom** (no “fast pan” at high zoom).
- The max zoom is intentionally higher so you can zoom in further for inspection.

## Path building

The app builds a path by combining:

- Your device’s own movement (location / motion inputs used by the app)
- The time-ordered sequence of distance/position estimates for each tracked device

This produces a “trace” that can be visualized on the map:

- The user’s walking path
- The estimated relative positions of tracked devices over time

The app provides two related ways of building/visualizing a device “path”:

- **Raw**
  - For each detection, convert the current phone GPS location + estimated distance + phone bearing into a single point (an offset on the map).
  - This is simple and very noisy, but it reflects the direct scan-derived estimate.
- **Estimated**
  - For each time step, replay uses the selected estimator (Baseline / EKF / Particle) and runs it forward over the recorded range observations.
  - This makes Replay consistent with Live: changing the Replay estimation mode changes the estimated path/positions you see.

Path building is **best-effort** and intended for visualization and analysis rather than precise surveying.

![Path Visualization](docs/preview-app-replay.png)

## Collision detection

“Collision” in this project does **not** mean a proximity event.

It refers to **geometric collisions with mapped buildings/obstacles**:

- When a device position is estimated, the app checks whether that point lies **inside a building polygon**.
- If it does, the detection is marked with `hasCollision` and the UI can highlight it.
- For visualization, the point may also be **adjusted/snapped to the closest edge** of the building polygon so the rendered position stays outside.

This decision helps avoid placing device positions inside buildings, which would be visually misleading and potentially confusing, as we are doing a walk outside. While there might be devices inside building which might have been detected, we are not interested in tracking those device (it is not accurate anyway).

## Data download and stitching (including Overpass API)

To display maps and provide context, the app downloads map data and stitches it together for rendering.

- Map data is based on **OpenStreetMap**.
- For specific features/areas, the app may query the **Overpass API** to download relevant OSM objects.
- Downloaded data is then **stitched**/combined so the map can be rendered consistently (and potentially used when connectivity is limited).

Note: Overpass is a shared public service; queries should be kept efficient and respectful.

## Privacy: no device data is stored (MAC)

This project is designed to avoid persisting raw Bluetooth identifiers.

- The app does **not store raw Bluetooth MAC addresses**.
- A **salted SHA-256 hash** of the Bluetooth address is stored as `hashedDeviceId` so detections can be grouped per device during a walk.
- Many personal devices use **MAC randomization / privacy** mechanisms anyway; in practice the identifier can be short-lived.

From a GDPR perspective this is still best treated as **pseudonymized data** (not anonymous data). For research/prototyping this can be feasible, but you should still:

- Minimize retention and scope.
- Avoid collecting unnecessary metadata.
- Be transparent about what is recorded and why.

Beware to make sure that this is allowed at the place where you plan to use this data, and that you comply with local regulations regarding Bluetooth tracking and data collection, including obtaining necessary consents where applicable.

## KalmanFilter (why it is used)

RSSI-based distance estimates fluctuate heavily. The app uses Kalman filters as **simple smoothing**:

- **RSSI smoothing**: `RssiKalmanFilter` smooths RSSI before converting it to an estimated distance.
- **Point smoothing**: a 2D variant (`LocalMetersKalmanFilter`) smooths the estimated device point (lat/lon) to reduce jitter on the map.

Kalman filtering does **not** make RSSI "accurate"; it makes estimates **more stable and usable**.

> **Note**: This basic Kalman approach is now the **Baseline** estimation mode. The app also supports more advanced techniques (EKF, Particle Filter) — see the **Estimation Techniques** section below for details.

## Estimation Techniques

The app now supports **three pluggable device position estimation modes** that can be selected at runtime:

### 1. Baseline (Current Kalman)

This is the original approach described in the "KalmanFilter" section above:

- **RSSI → Distance**: A 1D Kalman filter smooths raw RSSI values before converting to distance using a path-loss model.
- **Multi-range fitting**: When multiple range observations from different phone positions are available (3+), a weighted least-squares solver estimates the device position (multilateration).
- **Point smoothing**: A 2D Kalman filter (`LocalMetersKalmanFilter`) smooths the estimated (x,y) position in meters to reduce jitter.

**Best for**: Simple, stable tracking of mostly stationary devices with moderate noise.

### 2. Extended Kalman Filter (EKF)

An **Extended Kalman Filter** that tracks both position and velocity for each device:

- **State**: `[x, y, vx, vy]` — position and velocity in local meters.
- **Motion model**: Constant-velocity model with process noise (devices can move or stay still).
- **Measurement model**: Range-only (distance from phone to device), with nonlinear update via Jacobian.
- **Robust weighting**: Uses adaptive measurement noise and Huber loss to handle RSSI outliers.

**Best for**: Tracking devices that may be moving (e.g., phones in pockets) or when you want smoother, prediction-aware tracks.

### 3. Particle Filter

A **Monte Carlo particle filter** that represents uncertainty as a cloud of particles:

- **State**: Each particle has `[x, y, vx, vy]` sampled from a distribution.
- **Motion model**: Random-walk velocity with configurable process noise.
- **Measurement model**: Heavy-tailed range likelihood (Cauchy-like) to handle RSSI outliers gracefully.
- **Resampling**: Systematic resampling when effective sample size drops, preventing particle degeneracy.

**Best for**: Highly noisy or non-Gaussian environments; handles multimodal distributions and can recover from bad initial estimates.

### Calibration and adaptive noise

The Calibration screen lets you tune global RSSI and estimator parameters. Two important toggles:

- **Adaptive RSSI measurement noise**: uses short-window RSSI variance to adjust RSSI filtering (the slider remains a floor).
- **Adaptive EKF measurement noise**: inflates EKF measurement noise based on innovation statistics (useful outdoors).

### Heading (Azimuth) and Direction

The app now captures **phone heading** (compass azimuth) from device sensors:

- **Sensors**: Prefers `TYPE_ROTATION_VECTOR`; falls back to fused accelerometer + magnetometer.
- **Smoothing**: Circular mean (averaging sin/cos components) to avoid wraparound artifacts.
- **Usage**:
  - **Motion model**: EKF and Particle Filter can use heading for directional priors (optional).
  - **Visualization**: The Live Map shows your phone heading as an arrow at your position.
- **Replay**: The Replay map also shows your phone heading (from recorded bearing), so the arrow reflects your movement direction over time.
  - **Direction to device**: When you select a device on the map, a line is drawn from your position to the estimated device position, showing the **bearing-to-device** (computed as `atan2` from your location to the device estimate).

### Switching Estimation Modes

You can change the active estimator in two places:

1. **Settings screen** (persistent):
   - Navigate to **Settings → Estimation Mode**
   - Select **Baseline**, **EKF**, or **Particle**
   - This choice is saved and restored on app restart.

2. **Live Map quick override**:
   - Open the Live Map (during or after a walk)
   - Tap the **Tune** icon (⚙️) in the top bar
   - Select a mode from the dropdown
   - The change applies immediately and is also persisted.

### Confidence and Debug Info

Each estimator now exposes **confidence** and **quality metrics**:

- **Confidence**: A 0–1 score based on observation count, covariance, and staleness.
- **RMS error**: Root-mean-square residual from recent range observations (lower is better).
- **UI**: When you select a device on the Live Map, you'll see:
  - Bearing to device (degrees)
  - Distance estimate (meters)
  - Confidence score
  - Active estimator mode

Low-confidence estimates (e.g., too few observations, very old data) are visually de-emphasized (faded or hidden).

### Offline Evaluation

For developers/researchers, an **offline evaluator** (`EstimatorOfflineEvaluator.kt`) can replay recorded sessions and compare all three estimators on the same observations, reporting:

- Mean/max residuals (range fit error)
- Position jitter (change per update)
- Track smoothness

This is useful for tuning parameters or validating improvements on real-world data.

## Position Fusing

Position fusing exists mainly to support experimental UWB ranging.

At a high level:

- If UWB ranging is available for a device, the app can combine the UWB-derived estimate with the RSSI-derived estimate.
- This is **not a core part** of the app's main functionality and is currently primarily for testing.

## Filters in the maps

The map UI includes filters to help manage real-world scan noise and crowded environments.

Typical filters include:

- Filtering the set of visible devices (e.g., by name/type/strength)
- Filtering low-confidence observations
- Reducing clutter by hiding stale devices or applying thresholds

These filters are primarily intended to improve usability and interpretability of the visualization.

## UWB status (testing only)

The repository includes **UWB (Ultra-Wideband)** code paths for experimentation.

- UWB is currently **for testing** and is **not correctly implemented**.
- Behavior and accuracy are not guaranteed.
- It needs further research if and how this could be used in this specific scenario.

## Not implemented: more accurate Bluetooth positioning technologies

The app currently relies on classic BLE scanning + RSSI estimation.

More accurate Bluetooth technologies exist but are **not implemented** here:

- **Bluetooth Direction Finding**
  - **AoA (Angle of Arrival)**
  - **AoD (Angle of Departure)**
- **Channel Sounding** (newer spec, potentially more precise ranging)

If supported by both phone hardware and beacon/device hardware, these could significantly improve positioning compared to RSSI. Often those technologies require specialized hardware (antenna array for AoA) and are not yet widely available (e.g. Channel Sounding requires Bluetooth 6).

## Changelog

### 0.1.1 (2026-01-10)

- Estimation: Added more methods
- Settings: default estimator mode set to **EKF**
- Calibration added
- More robust map download

## License

This project is licensed under the **MIT License**.

## Disclaimer

This app is provided **as-is**, for research/study purposes only, **without any warranty** of any kind.

This project was created using **AI-only development** ("AI vibe coding"). Expect mistakes, incomplete features, and inaccurate assumptions; validate results before using them for decisions.

I am not an RF engineer, Bluetooth expert, or hardware specialist. The assumptions and implementations in this code are based on internet research, best effort, limited real-world testing and AI reasoning.

If you are interested in the AI plan which got this project going, you can find the initial plan in docs/general-idea-and-plan.md