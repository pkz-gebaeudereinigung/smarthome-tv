# TV QA gate

The manually dispatched **TV emulator acceptance** workflow runs on standard public Ubuntu 24.04 GitHub-hosted runners. Select api28, api30, api36 or all. Each job requests the Android TV system image for that API. The 28 and 30 images use x86, and the 36 image uses x86_64. Job conditions exclude private repositories. There are no signing secrets, deployment steps or publication jobs.

## Reproduce

Use a disposable AVD. The test changes its default URL handlers. Install Android platform 35, Build Tools 34.0.0, platform-tools and a TV image. Put adb and JDK 17 on PATH. The workflow contains the exact SDK and boot commands. Once Android has booted:

```sh
python -m venv .venv
. .venv/bin/activate
pip install -r mock/requirements.txt Pillow==11.3.0
python qa/fixture-check.py
scripts/check
qa/run-avd
```

Android requires APKs to carry an installation signature. Gradle produces unsigned app builds. The emulator script signs disposable copies of the two debug APKs in a temporary directory and deletes the directory on exit. No certificate, keystore or install-signed APK is uploaded.

The optional qa-browser Gradle module is a separate fixture-only intent handler. It can approve one form on the emulator's host alias and return to the exact TV loopback callback. It provides deterministic D-pad approval on AVDs that lack a browser and does not ship inside the TV app. A successful test exercises the real client, Android Keystore, app switching and HTTP callback. OEM browser and actual Home Assistant login interoperability require independent testing.

## Acceptance

The script opens the app's launcher activity, enters the synthetic server address, confirms cleartext LAN use and presses OK to authorize. It favorites a dashboard, saves its view, force-stops the process and launches it again. The fixture must observe a new refresh exchange, and both the selected start view and favorite must survive. The in-app Home action must restore the selected view.

Opening the camera overview must issue zero media-segment requests. Selecting the camera requests a moving live H.264 HLS feed. The production player sets its accessibility description only after Media3 calls onRenderedFirstFrame on the currently shown player view. The ADB test requires that marker, a change in the central region of two display captures, fetched media segments, and additional live playlist polling. It tests Back and system Home independently, allowing 1.5 seconds for in-flight work before requiring six seconds with unchanged segment and playlist counters. Screenshots contain synthetic content only. The job stores the measured results and captures for three days.

The host FFmpeg check independently decodes the fixture and verifies motion. A passing host check alone does not satisfy the Android rendering gate.

## Security review

- The callback listener binds before the external intent. It accepts a single matching Host, exact callback route, one state, and one nonempty code. Each connection and the total attempt have bounded read time and size. Malformed requests leave the pending valid attempt available. S256 and the exact client ID are required. API calls reject redirects. The mock exercises the grant over local sockets.
- The refresh credential uses AES-GCM under Android Keystore with the configured origin as associated data. The access cache and navigation preferences are origin-scoped. The previous single-server preferences migrate only alongside an existing credential. Local logout clears the selected credentials and navigation.
- Native dashboard rendering uses authenticated get_panels before lovelace/config and authenticated state data. A missing panel fails closed. Unknown cards show their type as text. The shipping app contains no WebView, JavaScript bridge, service-call commands or camera URL entry. Favorites and start-view changes affect the app only.
- HLS media uses a separate request factory with no bearer header. Every manifest, segment and key goes through the configured origin guard. LAN address resolution and default certificate validation remain active. The camera snapshot bearer is attached only to the fixed proxy path. The user's external browser controls its own subresource requests during login.
- Explicit HTTP is unencrypted on the LAN. The local synthetic test cannot establish the trustworthiness of an arbitrary LAN, a private certificate authority, a TV's hardware-backed Keystore or a third-party browser.

See QA.md for measured results and the remaining device gates.

## Disposable Core and external Chromium

The separate `qa/core-check.py` integration test requires an installed Chromium, host Python with Playwright and a disposable Home Assistant Core 2026.10.4 virtualenv. Core requires Python 3.14.2 or newer for this version. For example, using uv in a development workspace:

```sh
uv venv --python 3.14 /tmp/smarttv-core-venv
uv pip install --python /tmp/smarttv-core-venv/bin/python homeassistant==2026.10.4 home-assistant-frontend==20260930.5
python -m pip install playwright
SMARTTV_QA_HASS=/tmp/smarttv-core-venv/bin/hass python qa/core-check.py
```

The test requires unused loopback ports 18124 and 38745. It starts Core with a temporary config, suppresses suggested integration onboarding, creates a random disposable owner through the local onboarding endpoint, and opens the production client's authorization URL in an isolated Chromium profile. Browser network routes are restricted to the two loopback authorities. The Kotlin test performs the PKCE exchange and refresh, checks authenticated get_panels and opens a configured YAML view. The temporary account, instance and profile are discarded. Optional unrelated integrations may be unavailable in this minimal Core installation.

## Media provenance

The checked-in JPEG and MPEG-TS fixture is generated entirely from FFmpeg's `testsrc2` filter at 320 by 180 pixels and 10 frames per second. It contains no camera input, audio, or household information. The project fixture is covered by the repository license.
