# FW Route

Standalone Android address list, stop ordering and Google Maps route launcher. Package: `nz.co.fordwalls.route`. Initial version: `0.1.0`.

## In the Android build

- Add addresses consecutively with **Next**, then **Done**. Names are optional.
- Classify each stop as **Pickup**, **Drop-off** or **Break**.
- Edit, remove, drag, or move stops up and down. Duplicate addresses remain distinct jobs.
- Auto organise uses the nearest-next-stop approach adapted from FW Collections, with confirmed address matches and an optional fixed final destination. It uses straight-line distance and is labelled accordingly.
- Current location or a custom starting address; departure date/time; a visible morning shift start.
- Thirty-minute default allowance at new stops, with individual overrides.
- Configurable vehicle speed cap, initially ninety kilometres per hour, and a separate optional travel-time margin.
- Saved, user-approved truck parking locations.
- Google Maps handoff. Long lists are divided into connected sections, respecting the mobile waypoint and encoded URL limits. No stops are silently dropped.
- Addresses and settings stay on the phone. Unsaved entry survives rotation. The Google API key is never bundled in the APK.

## Online timing and automatic breaks

**These features require connecting and deploying the included planning service. They are not live in an unconfigured APK.** Normal address lists and Google Maps handoff work without it. Auto organise uses the device's Android geocoder.

The service in `server/` computes road-time estimates using Google Routes, adds allowances at jobs, and searches for reachable break locations. It tries the driver's saved approved stops first, then explicitly mapped HGV parking from OpenStreetMap when suggestions are enabled. New suggestions require an access and parking check in the app before the plan can be used.

The timing clock counts driving and loading/unloading as work. It plans uninterrupted rest of at least thirty minutes before exceeding five and a half hours of continuous work, accounting for prior work entered by the driver. A delivery allowance does not reset the clock. A short break does not qualify. Daily work is checked separately against thirteen hours; cumulative weekly hours are not tracked.

The vehicle speed cap adds a minimum travel duration to each available road instruction segment. Traffic and already slower segments remain slower. This is an approximation based on segment distances and times, not a full truck routing engine or a live speed-limit display. Google Maps shows its own estimates after handoff. Vehicle dimensions, axle weights, road closures, parking availability and actual rest taken are not verified by this app.

If lookup fails, a candidate cannot be reached before the deadline, or a plan exceeds the supported work limits, the service returns an explicit problem instead of inventing an ETA or break location. Estimated plans are invalidated after route/settings changes. This is a planning aid, not a logbook or a compliance certificate.

## Build

Use JDK seventeen or later, Android SDK platform thirty-five and build tools thirty-five:

```sh
./gradlew assembleDebug lintDebug
./scripts/test-core.sh
```

For a permanently signed release, supply `FW_ROUTE_KEYSTORE_PATH`, `FW_ROUTE_STORE_PASSWORD`, `FW_ROUTE_KEY_ALIAS` and `FW_ROUTE_KEY_PASSWORD` in the build environment, then run `./gradlew assembleRelease`. The signing key and passwords must remain outside Git. The initial build's signing backup is supplied privately to the owner.

## Service setup

See [server/README.md](server/README.md). No service was deployed, Google API enabled, billing account created or production API request made during the initial build.

## Validation

- Android release compilation and Android lint.
- Pure Java checks cover ordering, a pinned endpoint, duplicate preservation, encoded URLs, section handoffs, oversized addresses and work-clock boundaries.
- Node tests cover arrival/departure arithmetic, loading-triggered breaks, approved-stop priority, suggestion fallback, no reachable break, explicit rest, daily work, stop types, speed caps, traffic, invalid input, authentication and parking-tag filters.
- Live provider integration and an actual phone install still need testing after the service is connected.

## Data and references

- [Google Maps URLs](https://developers.google.com/maps/documentation/urls/get-started)
- [Google Routes](https://developers.google.com/maps/documentation/routes/compute_route_directions)
- [Maps Demo Key for testing](https://developers.google.com/maps/billing-and-pricing/demo-key-setup)
- [OpenStreetMap contributors](https://www.openstreetmap.org/copyright), through Overpass
- [NZTA work-time requirements](https://nzta.govt.nz/business/commercial-safety/work-time-and-logbook-requirements)
- [NZTA heavy vehicle speed limits](https://www.nzta.govt.nz/driving-skills/learn-to-drive/roadcode/heavy-vehicle-road-code/road-code/about-limits/speed-limits)

The source repository was created as `sargteapot/Fw-Route-`, with a trailing hyphen. The app's displayed name is **FW Route**.
