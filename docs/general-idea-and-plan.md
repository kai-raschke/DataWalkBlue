## 📱 Development Plan for "Data Walk" Android App

> **Key Takeaway:**  
> This plan outlines a robust, privacy-conscious Android app that tracks the user's location, detects and anonymizes nearby Bluetooth devices, estimates their distance, checks for collisions with mapped obstacles, and securely stores all data over time.

---

### 1. Project Overview

**Goal:**  
Develop an Android app for the "Data Walk" art project that:
- Continuously tracks the user's location
- Detects nearby Bluetooth devices and anonymizes their identities
- Estimates the distance to each device
- Maps device positions and checks for collisions with city obstacles (buildings)
- Stores all data securely and in compliance with privacy regulations

---

### 2. Core Features & Technical Approach

#### 2.1. Location Tracking

- **API:** Use `FusedLocationProviderClient` for efficient, accurate, and battery-optimized location updates .
- **Permissions:** Request `ACCESS_FINE_LOCATION` (for precise tracking) and `ACCESS_BACKGROUND_LOCATION` (if background tracking is needed) .
- **Best Practices:**
    - Set update intervals to balance accuracy and battery life (e.g., every 5–10 seconds)
    - Use foreground service for background tracking on Android 8.0+
- **Data Storage:** Log timestamp, latitude, longitude, and accuracy in a Room database .

#### 2.2. Bluetooth Device Detection

- **API:** Use `BluetoothLeScanner` and `ScanCallback` for BLE scanning .
- **Permissions:** Request `BLUETOOTH`, `BLUETOOTH_ADMIN`, and location permissions .
- **Scanning Strategy:**
    - Limit scan duration (e.g., 10 seconds per scan) to reduce battery drain
    - Use scan filters/settings for efficiency
- **Data Collected:** Device MAC address (for hashing), RSSI, timestamp

#### 2.3. MAC Address Anonymization

- **Method:** Hash MAC addresses using SHA-256 with a per-installation salt for privacy .
- **Purpose:** Enables detection of repeated device appearances without storing actual MACs
- **Limitation:** MAC randomization may limit repeat detection reliability .

#### 2.4. Distance Estimation

- **Technique:** Estimate distance using RSSI and a calibrated path loss model:
  ```
  distance = 10 ^ ((RSSI_at_1m - RSSI) / (10 * n))
  ```
    - `RSSI_at_1m`: Measured RSSI at 1 meter (calibration required)
    - `n`: Path loss exponent (environment-dependent, typically 2–4)
- **Note:** Distance estimates are approximate and affected by environment and obstacles .

#### 2.5. Vector Map Integration & Collision Detection

- **Map Data:** Use GeoJSON or KML for city map and building footprints (from OpenStreetMap or similar) .
- **Rendering:** Integrate with MapLibre Native, Google Maps Utility Library, or Mapsforge for map display and overlays .
- **Spatial Indexing:**
    - Load building polygons into an R-tree for fast spatial queries .
    - Use point-in-polygon checks to detect if a device or user is inside a building or colliding with an obstacle .
- **Workflow:**
    1. On each location update, check for collisions with nearby building polygons.
    2. For each detected Bluetooth device, estimate its position relative to the user and check for collisions.

#### 2.6. Data Storage & Privacy

- **Database:** Use Room for structured, time-series storage of location and device detection events .
- **Schema Example:**

  | Table             | Fields                                                                 |
    |-------------------|------------------------------------------------------------------------|
  | Location          | id, timestamp, latitude, longitude, accuracy                            |
  | DeviceDetection   | id, timestamp, hashedDeviceId, rssi, estimatedDistance, locationId, collision |
  | Map/Obstacle      | id, polygonData (GeoJSON), etc.                                         |

- **Privacy Compliance:**
    - Obtain explicit, informed user consent before collecting data .
    - Provide clear privacy notices and user controls for data access, export, and deletion .
    - Encrypt data at rest and in transit .
    - Use data minimization and retention policies .

---

### 3. Development Phases

#### Phase 1: Foundation & Permissions
- Set up Android project, dependencies, and permissions
- Implement user consent and privacy policy screens

#### Phase 2: Location & Bluetooth Core
- Integrate FusedLocationProviderClient for location tracking
- Implement BLE scanning with MAC hashing and RSSI capture

#### Phase 3: Map & Collision Detection
- Import vector map data (GeoJSON/KML)
- Render map and overlays
- Build R-tree spatial index and implement collision detection logic

#### Phase 4: Data Storage & Privacy
- Design Room database schema
- Implement secure, privacy-compliant data storage and export features

#### Phase 5: UI/UX & Testing
- Develop user interface for live map, device detections, and data visualization
- Test for accuracy, performance, and privacy compliance

#### Phase 6: Optimization & Deployment
- Optimize for battery and performance
- Finalize documentation and deploy to users

---

### 4. Visual Summary

| Feature                        | Technology/Method                | Key Considerations                                  |
|------------------------------- |----------------------------------|-----------------------------------------------------|
| Location Tracking              | FusedLocationProviderClient      | Battery, accuracy, permissions                      |
| BLE Device Detection           | BluetoothLeScanner, ScanCallback | Power, privacy, MAC randomization                   |
| MAC Anonymization              | SHA-256 + salt                   | GDPR/CCPA compliance, repeat detection              |
| Distance Estimation            | RSSI + path loss model           | Calibration, environmental error                    |
| Map & Collision Detection      | GeoJSON, R-tree, point-in-polygon| Fast queries, offline support, open data            |
| Data Storage                   | Room database                    | Time-series, privacy, export, backup                |

---

### 5. Example Architecture Diagram

```
[User Location]         [BLE Scan]
      |                     |
      v                     v
[Location Entity]   [DeviceDetection Entity]
      |                     |
      +----------+----------+
                 |
         [Collision Detection]
                 |
         [Map/Obstacle Entity]
                 |
         [Room Database (Encrypted)]
                 |
         [Export/Backup/User Controls]
```

---

### 6. Conclusion

> **Summary:**  
> The "Data Walk" app will combine advanced location and Bluetooth tracking, privacy-preserving device detection, spatial collision analysis with city maps, and secure, compliant data storage. By following this plan, the  data flows.

---

