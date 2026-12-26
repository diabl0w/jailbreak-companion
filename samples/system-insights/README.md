# System Insights — a JBCompanion client demo

A small, **read-only** showcase of what the JBCompanion broker grants a client app. It ships a service class
that JBCompanion loads and runs as the system user (uid 1000) inside `system_server`, hands this app a binder to
it, and then renders a live dashboard of device state a normal app can't see.

It is deliberately conservative: **it only reads.** No process control, no settings writes, no privilege grants,
no shell — it opens `/proc` and `/sys` nodes and asks the in-process `PackageManager`, nothing more.

## What it shows
| Card | Source (read as uid 1000 / system_server) | Why a normal app can't |
|---|---|---|
| **Identity** | `Process.myUid()`, `/proc/self/attr/current`, `/proc/version`, uptime | proves the code runs as `uid 1000, u:r:system_server:s0` |
| **Memory** | `/proc/meminfo` | — (world-readable, shown for completeness) |
| **CPU** | `/proc/loadavg`, `/sys/devices/system/cpu/*/cpufreq/*` | per-core live frequency/governor |
| **Battery** | `BatteryManager` + `/sys/class/power_supply/battery/*` | temp/voltage/cycle-count sysfs |
| **Thermal** | `/sys/class/thermal/thermal_zone*/{type,temp}` | thermal zones |
| **Packages** | in-process `PackageManager.getInstalledPackages()` | full list with **no** `QUERY_ALL_PACKAGES` limit |
| **Processes** | walk of `/proc/[pid]/{stat,status,cmdline,oom_score_adj}` | **the whole process table** — `hidepid` hides other apps' `/proc` from a normal app |

## How it talks to the companion (push-only contract)
1. `JbcClientProvider` — an exported provider (authority `…​.jbcompanion`, guarded by a system-only permission) that
   receives the broker binder the companion pushes in and caches it via `Jbc`.
2. `InsightsController` — `Jbc.get()` → `checkPermission()` → `requestPermission()` if needed →
   `addUserService(SystemInsightsService)` → `onConnected(binder)` → poll every 2 s.
3. `SystemInsightsService` — the AIDL `.Stub` the companion loads into `system_server`; returns each snapshot as a
   JSON string (no custom Parcelables to marshal across the companion's boot-classloader boundary).

The service class is kept pure JDK + `android.*`, single-threaded, and fully exception-wrapped, because it runs
inside the most sensitive process on the device.

## Build
```
cd samples/system-insights
./gradlew :app:assembleDebug
```
CI (`.github/workflows/sample-system-insights.yml`) builds the debug APK and uploads it as an artifact. Install it
alongside JBCompanion; on first launch, approve the permission prompt the companion shows.
