# Test evidence

Only disposable test data and synthetic household media are used.

| Test surface | Result | Not established |
| --- | --- | --- |
| JVM and Robolectric, API 28 and 30 | Six tests passed in checkpoint 10a3aa9, including dashboard navigation, state handling, and server identity isolation. | Hardware Keystore, OEM browser, actual D-pad behavior or video output. |
| Disposable Home Assistant Core 2026.10.4 with desktop Chromium | S256 authorization, refresh, and read of a YAML dashboard passed. | On-TV browser pairing or the user's own server. |
| Official Android TV API 28 software emulator | Boot and installation of both the client and the separate approval fixture succeeded. The D-pad reached fixture approval. An instrumented journey later stopped with an emulator system crash. | Completed D-pad journey, persistent settings, or Android video rendering. |
| Host FFmpeg | The live synthetic fixture decoded to 20 distinct frame hashes at checkpoint 10a3aa9. | Android Media3 decoding, first-frame latency or stop-on-background on a TV. |
| Physical Fire TV, Android TV and Google TV | Not tested. | Compatibility, video performance and 4K readability. |

See [device QA](DEVICE-QA.md) for reproduction. A release must have a stable signing identity, signature and checksum verification, validated in-place updates, and recorded on-TV acceptance evidence. An unsigned build or a viewing demo is not a release.
