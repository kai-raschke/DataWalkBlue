# DataWalkBlue

DataWalkBlue is an Android app that helps you **discover and track nearby Bluetooth devices** and visualize their estimated positions and movement on a map while you walk.

This repository is a **study / prototype project**. It was created using **AI Agent Programming**. It comes **without any warranty**. It is vibe coded and experimental, besides some sanity testing, there has not been actual validation or calibration performed. The app is intended for research and educational purposes only.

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

Because of that, the app applies smoothing and fusion techniques (see `KalmanFilter` and **Position Fusing** below) before visualizing positions.

In the current implementation:

- A 1D Kalman filter is used to smooth **RSSI** before converting it to a distance estimate.
- Another Kalman filter is used to smooth the resulting **lat/lon point estimates** for rendering.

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
- **Fitted**
  - For each time step, take a sliding window of recent range observations and estimate a point that best fits those ranges (multilateration-style fitting).
  - This is used for the fitted path in Replay and for export as `device_point_fitted` in GeoJSON.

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

Kalman filtering does **not** make RSSI “accurate”; it makes estimates **more stable and usable**.

## Position Fusing

Position fusing exists mainly to support experimental UWB ranging.

At a high level:

- If UWB ranging is available for a device, the app can combine the UWB-derived estimate with the RSSI-derived estimate.
- This is **not a core part** of the app’s main functionality and is currently primarily for testing.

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

If supported by both phone hardware and beacon/device hardware, these could significantly improve positioning compared to RSSI. Often those technologies require specialized hardware and are not widely available (e.g. Channel Sounding requires Bluetooth 6).

## License

This project is licensed under the **MIT License**.

## Disclaimer

This app is provided **as-is**, for research/study purposes only, **without any warranty** of any kind.

This project was created using **AI-only development** ("AI vibe coding"). Expect mistakes, incomplete features, and inaccurate assumptions; validate results before using them for decisions.

I am not an RF engineer, Bluetooth expert, or hardware specialist. The assumptions and implementations in this code are based on internet research, best effort, limited real-world testing and AI reasoning.

If you are interested in the AI plan which got this project going, you can find the initial plan in docs/general-idea-and-plan.md