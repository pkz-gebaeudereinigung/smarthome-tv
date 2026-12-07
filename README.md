# SmartHome TV

[Deutsch](README.de.md) · [QA status](QA.md)

**Development source, not a released APK.** API 28 Android TV emulator installation passed. Full TV navigation, visible live playback, and physical Fire TV hardware remain unverified.

An independent community Android TV client for a local Home Assistant server. Development snapshot, Apache-2.0. A TV browser that handles HTTP intents is required for initial pairing. Native lists, text, snapshots and Media3 playback run inside the app. The app only reads home data. It has no analytics, Play Services, WebView, account service or subscription.

## Use with the synthetic household

Install Python 3.11+, JDK 17 and Android SDK platform 35 with Build Tools 34.0.0. Set ANDROID_HOME to the SDK and JAVA_HOME to the JDK. Gradle 8.9 and direct Android dependencies are pinned. The first build downloads dependencies.

```sh
python -m venv .venv
. .venv/bin/activate
pip install -r mock/requirements.txt
scripts/check
```

The check script owns the loopback fixture on port 18123, runs the JVM tests and produces an unsigned development APK. A checkout used for device QA must supply an explicitly authorized test signature before Android will install it. The project has no signing credentials. The CI workflow runs the same script and has read-only repository access.

For interactive testing in an Android TV AVD, separately run `python mock/server.py` on the host. In the app choose **Enter local server address**, enter `http://10.0.2.2:18123`, then confirm LAN HTTP. The mock browser page has one approval button. After approving, press Back to return to SmartHome TV. Enter **House → Overview** to see the Studio reading and the unsupported custom card. Choose **Set as start view**, then **Dashboards → Home**. In **Cameras**, moving focus fetches one still preview. Press OK on **Test pattern** to request HLS. Back leaves playback. Backgrounding stops playback and returning requires an explicit camera selection. OK during playback offers available video tracks when multiple qualities exist. The default fixture is a short, finite H.264 pattern. Device QA serves it through a moving live playlist. The media was generated from FFmpeg test patterns, not cameras.

## Authentication and transport

Initial setup requests Home Assistant Core 2026.10+ with S256 support advertised at its local OAuth metadata endpoint. It fails closed when the method is unavailable. The browser uses the standard authorization-code flow. The app binds the TV's IPv4 loopback port 38745 before launching the browser. Its client ID and callback share the exact scheme, host and port. The callback path, random state and PKCE verifier bind the response to the in-progress attempt. The listener expires after three minutes and closes on cancellation. This design needs no published client metadata page. Real HA and OEM browser interoperability still require testing.

On refresh, the app decrypts its AES-GCM-protected refresh token using Android Keystore. The stored origin serves as associated data. Access tokens stay in memory. **Forget server** clears local credentials and navigation preferences. Server-side revocation remains a separate operation.

The OkHttp client accepts a manually entered server origin, uses platform TLS validation, checks LAN/loopback resolved addresses, blocks redirects and checks origin on every API and HLS request. HTTP requires explicit confirmation. DNS names use the system resolver. Tailscale IPv4 addresses in the carrier-grade NAT range are not currently supported. Network boundaries in the external login browser are controlled by that browser. Browser pairing is unsuitable for devices with no usable TV browser. Camera previews use a fixed same-origin proxy path. HLS receives the HA-issued playback URL without attaching a bearer token to media requests. Playlists, segments and encryption keys pass through the same origin guard.

## Dashboard coverage

The app authenticates its WebSocket, lists Lovelace entries from `get_panels`, rechecks membership before requesting each `lovelace/config`, and applies explicit view user visibility to the current user. Visibility is a presentation setting. HA's authenticated state response supplies the readable entity values. Bookmarks store identifiers and are revalidated on open. Supported native cards include entities, glance, entity, sensor, tile, heading, grids, stack layouts and sections. They provide a read-only rendering. Unsupported cards are named inline. Custom JavaScript never executes in the app. Empty views have a visible explanation. Auto-generated strategy dashboards and custom-card visual parity need more work.

## Compatibility and remaining verification

The APK declares API 28 minimum. Android TV and Google TV launch through the Leanback launcher. Fire OS 7 and Android-based Fire OS 8 are targets. Vega OS uses a different application platform. Android UI host tests cannot establish TV firmware, real Keystore, browser, codec, remote, font scaling or 4K behavior. See QA.md for this checkpoint's evidence.

LAN discovery, cross-device QR setup, camera stream protocols beyond HLS, real-time subscriptions, controls, energy and room-specific screens are deferred. Adaptive quality is based on the selected stream's Media3 tracks. Camera integration-specific substreams and go2rtc endpoints have no generic quality mapping here.

Technical references:

- [Home Assistant authentication](https://contributors.home-assistant.io/core/internals/auth-api/)
- [Home Assistant WebSocket API](https://developers.home-assistant.io/docs/api/websocket/)
- [Home Assistant camera WebSocket implementation](https://github.com/home-assistant/core/blob/dev/homeassistant/components/camera/__init__.py)
- [Android Media3 HLS](https://developer.android.com/media/media3/exoplayer/hls)
- [Amazon Fire OS versions](https://developer.amazon.com/docs/fire-tv/fire-os-overview.html)

The separate device acceptance workflow and local AVD instructions are in [DEVICE-QA.md](DEVICE-QA.md). It exercises a moving live stream, persistent credentials and dashboard preferences through the TV launcher.
