# Implementation Plan - AdZero Standalone Cross-Platform Ad-Blocker

Build a fully independent, open-source ad-blocking and network management app (**AdZero**) for Android Phones and Android TV. AdZero replaces external ad-blocking apps with a native local DNS sinkhole, background auto-updates, persistent logging, home screen phone widgets, and configurable boot auto-start persistence.

## User Review Required

> [!IMPORTANT]
> **VpnService Permission**: The first time AdZero starts, Android will prompt the user with a standard system dialog asking for permission to set up a local VPN connection. This is required for local packet/DNS interception.

> [!IMPORTANT]
> **Foreground Service**: To prevent Android from killing the VPN service in the background, AdZero will run as a Foreground Service with a persistent notification status.

## Open Questions

- None. Requirements fully established: Standalone local DNS VPN, configurable boot auto-start (enabled by default with user toggle), background blocklist updates via WorkManager, persistent error logging with in-app UI viewer, phone home screen widget (Jetpack Glance), and Android TV D-pad UI.

## Proposed Changes

### Core Network & Blocking Engine
- **[NEW] [AdZeroVpnService.kt](file:///C:/MyFiles/Git/AndroidStudioProjects/AdGuardTvToggle/app/src/main/java/com/example/adguardtvtoggle/AdZeroVpnService.kt)**
  - Implements `android.net.VpnService` to route and intercept local DNS queries (Port 53).
  - Runs as a persistent Foreground Service to prevent unexpected termination.
  - Matches DNS queries against local blocklist rules.

### Database & Blocklist Management
- **[NEW] [BlocklistDatabase.kt](file:///C:/MyFiles/Git/AndroidStudioProjects/AdGuardTvToggle/app/src/main/java/com/example/adguardtvtoggle/BlocklistDatabase.kt)**
  - Room database storing domain blocklists locally.
- **[NEW] [BlocklistUpdateWorker.kt](file:///C:/MyFiles/Git/AndroidStudioProjects/AdGuardTvToggle/app/src/main/java/com/example/adguardtvtoggle/BlocklistUpdateWorker.kt)**
  - Background WorkManager task to fetch and sync fresh blocklists every 24 hours over Wi-Fi.

### Boot Auto-Start & Preferences
- **[MODIFY] [BootReceiver.kt](file:///C:/MyFiles/Git/AndroidStudioProjects/AdGuardTvToggle/app/src/main/java/com/example/adguardtvtoggle/BootReceiver.kt)**
  - Checks auto-start preference (default `true`). Automatically starts `AdZeroVpnService` upon boot if enabled.
- **[MODIFY] [LogViewerActivity.kt](file:///C:/MyFiles/Git/AndroidStudioProjects/AdGuardTvToggle/app/src/main/java/com/example/adguardtvtoggle/LogViewerActivity.kt)**
  - Adds settings toggle for **Auto-Start on Boot** (ON by default, user-configurable).

### Logging & Diagnostics
- **[MODIFY] [AppLogger.kt](file:///C:/MyFiles/Git/AndroidStudioProjects/AdGuardTvToggle/app/src/main/java/com/example/adguardtvtoggle/AppLogger.kt)**
  - Persistent file logger and global uncaught exception handler.

### Phone Home Screen Widget
- **[NEW] [AdZeroWidget.kt](file:///C:/MyFiles/Git/AndroidStudioProjects/AdGuardTvToggle/app/src/main/java/com/example/adguardtvtoggle/AdZeroWidget.kt)**
  - Jetpack Glance app widget for one-tap toggling on Android phones.

## Verification Plan

### Automated Tests
- Run Gradle build (`app:assembleDebug`) to verify compilation and resource validity.

### Manual Verification
- Deploy to Android TV (`R4`) and Phone (`TECNO LH8n`).
- Verify VPN service starts, respects auto-start preference, blocks test domains, and logs errors cleanly.
