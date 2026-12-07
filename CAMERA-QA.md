# Camera resilience acceptance gate

This change monitors changing video presentation timestamps and the first rendered frame. It hides the live indicator after three seconds without a new frame, covers the old video with a warning and requests a fresh Home Assistant HLS URL after eight seconds without progress, on playback failure or on end of stream. Initial playback has a 25-second first-frame deadline after player creation. Retry delays increase from 2 seconds to at most 30 seconds. Leaving the camera or backgrounding the activity stops the player and cancels scheduled retries; an already-running bounded API request may finish, but its result cannot restart playback. The display stays awake only on the selected camera page.

This is not proof of capture freshness: an upstream server that retransmits an old image with new timestamps or plays buffered historical frames can still look healthy. The watchdog does not compare pixels, because a static scene is legitimate, and does not guarantee a Ring subscription or unlimited vendor streaming.

## Required device acceptance (not yet run)

- On a fresh synthetic TV AVD, confirm the normal moving HLS stream and the LIVE badge.
- Interrupt segment delivery for at least 15 seconds, keeping the UI foregrounded. Confirm the warning covers old frames, LIVE disappears, and the player requests a new stream URL with bounded backoff.
- Restore delivery; confirm the warning clears only after a new player renders frames.
- End a stream normally and repeat; verify reconnect.
- Repeat while pressing Back and Home during a reconnect; confirm no new playback starts and HLS traffic ceases.
- Test at least 60 minutes with interruptions on actual Fire TV and representative Ring/Reolink streams; record recovery time, video freshness limits, network and CPU/memory use. Do not mark the release ready before these tests.
- Verify that a legitimately motionless scene with advancing frame timestamps does not trigger a restart.

No release APK, private addresses or camera footage are included.
