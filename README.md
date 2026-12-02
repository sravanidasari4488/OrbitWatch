# OrbitWatch 🛰️

**Will I actually see it?** OrbitWatch predicts satellite passes (ISS, Tiangong, Hubble and more) over your location and turns orbit math, cloud cover, darkness, elevation and brightness into a single **0–100 visibility score**. A Kotlin/Ktor REST backend does the heavy lifting; a Jetpack Compose Android app consumes it.

```
┌──────────────────────┐   REST/JSON + JWT    ┌─────────────────────────────┐
│ Android (Compose)    │ ───────────────────▶ │ Ktor backend                │
│ Hilt · Retrofit      │ ◀─────────────────── │ SGP4 · pass finder · scorer │
│ Room · DataStore     │                      │ Exposed + Postgres/H2       │
│ WorkManager · FCM    │ ◀── push alerts ──── │ Alert scheduler · FCM       │
└──────────────────────┘                      └──────┬──────────────────────┘
                                                     │ Ktor client + TTL caches
                                       CelesTrak (TLEs) · Open-Meteo (clouds)
                                       NASA DONKI / APOD (space weather)
```

## Repository layout

| Path | What it is |
|---|---|
| `backend/` | Ktor 3 server (Gradle KTS). `orbit/` is pure Kotlin orbital mechanics. |
| `android/` | Compose app (Hilt, Retrofit, Room, DataStore, WorkManager, FCM). |
| `docs/openapi.yaml` | REST API specification. |
| `docker-compose.yml` | Postgres 16 + backend. |

## Run the backend

```bash
# Local, file-based H2 in ./data (default when DB_URL is unset)
cd backend && ./gradlew run

# Or with Postgres
docker compose up --build        # API on http://localhost:8080
```

Environment variables: `JWT_SECRET` (**set this in any real deployment**), `DB_URL`, `DB_USER`, `DB_PASSWORD`, `NASA_API_KEY` (defaults to `DEMO_KEY`), `SCHEDULER_ENABLED`, `FIREBASE_CREDENTIALS_PATH` (optional; without it pushes are logged instead of sent).

Smoke test: `curl "http://localhost:8080/api/v1/passes?lat=28.5&lon=-80.6&days=3"`

## Run the Android app

1. Open `android/` in Android Studio (Koala+ / JDK 17).
2. Start the backend. The emulator reaches it at `http://10.0.2.2:8080/api/v1/`; for a physical device set `orbitwatch.apiBaseUrl=http://<your-ip>:8080/api/v1/` in `android/local.properties`.
3. Optional push: drop your Firebase `google-services.json` into `android/app/`. Without it the app still works and uses local WorkManager alerts.

Guest mode works out of the box (passes, sky view, space weather). Signing in unlocks the watchlist and server push.

## API overview

| Endpoint | Auth | Purpose |
|---|---|---|
| `GET /health` | – | Liveness |
| `POST /api/v1/auth/{register,login,refresh}` | – | JWT access + rotating refresh tokens |
| `GET /api/v1/satellites[/{id}[/track]]` | – | Catalog, details, ground track |
| `GET /api/v1/passes` | optional | Passes with scores (watchlist used when signed in) |
| `GET/POST /api/v1/watchlist`, `DELETE /api/v1/watchlist/{id}` | ✔ | Tracked satellites |
| `POST /api/v1/devices`, `DELETE /api/v1/devices/{token}` | ✔ | FCM token registration |
| `GET /api/v1/space-weather[/apod]` | – | Kp / aurora outlook, NASA APOD |
| `GET /api/v1/me` | ✔ | Current user |

Full details: [`docs/openapi.yaml`](docs/openapi.yaml).

## How the visibility score works

1. TLEs (CelesTrak, refreshed on a schedule) are propagated with a near-earth **SGP4** port (WGS72).
2. Positions go TEME → ECEF → topocentric azimuth/elevation for the observer (WGS84).
3. Passes are found by a 30 s scan with bisection to ~1 s resolution; the Sun's position and a cylindrical Earth-shadow test mark when the satellite is sunlit.
4. Brightness uses a standard-magnitude/range/phase model.
5. Score: `100 · (0.45·brightness + 0.25·elevation + 0.30·duration) · (0.6 + 0.4·darkness) · cloudFactor`. Passes that are never sunlit while the sky is dark score 0.

Cloud cover comes from Open-Meteo hourly forecasts averaged across the pass window.

## Testing and verification status — please read

Be aware of what has and hasn't been run:

- ✅ **Executed (49 tests, 0 failures):** TLE parsing/checksums, the SGP4 port (cross-checked against the Python `sgp4` library on reference vectors), astronomy helpers, pass prediction (ISS reference case: 6 passes over 2 days, first max elevation ≈27.2°, last ≈67.1°), the visibility scorer, and the Android sky-projection math.
- ⚠️ **Not compiled or run:** the Ktor server wiring, Exposed repositories, API integration tests (`backend/src/test/.../api`), and the entire Android app (Hilt/Compose/Room/Retrofit). The development sandbox could not download Maven dependencies, so a full Gradle build was impossible. The sources were syntax-checked, but expect a handful of small compile fixes on the first `./gradlew test` / Android Studio sync.

Run the backend tests with `cd backend && ./gradlew test`, and the Android unit tests with `cd android && ./gradlew testDebugUnitTest`.

## Ideas for next steps

- Camera AR overlay in the sky view
- Moon/planet events and Starlink train predictions
- Per-user minimum score / quiet hours for alerts
- Redis cache and horizontal scaling for the pass endpoint

## Resume bullets (pick 2–3)

- Built OrbitWatch, a full-stack Kotlin system (Ktor REST API + Jetpack Compose app) that predicts satellite passes using a custom SGP4 implementation and ranks them with a 0–100 visibility score combining orbit geometry, cloud cover and illumination.
- Designed secure auth (JWT + rotating hashed refresh tokens), offline-first caching (Room), background alerts (WorkManager + FCM) and a scheduler with deduplicated push notifications; integrated CelesTrak, Open-Meteo and NASA APIs behind cached clients.
- Validated orbital math against the reference `sgp4` library with 49 deterministic unit tests.
