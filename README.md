# Even G1 Android SDK

[![CI](https://github.com/kylemontague/even-g1-android/actions/workflows/ci.yml/badge.svg)](https://github.com/kylemontague/even-g1-android/actions/workflows/ci.yml)

Minimal, zero-BLE-dependency **Android Kotlin SDK for Even Realities G1 smart glasses** — a
faithful Kotlin/coroutines port of [kylemontague/even-g1-web](https://github.com/kylemontague/even-g1-web)
(Web Bluetooth TypeScript SDK) onto the Android Bluetooth LE stack.

It abstracts dual-arm Nordic UART Service (NUS) BLE discovery, left-first ACK sequencing,
8-second keepalive heartbeats, UTF-8-safe multi-packet framing, 576x136 1-bit BMP image
encoding, microphone LC3 audio frames, and TouchBar/sensor decoding into a clean,
coroutine-based API.

## Features

- **Dual-arm orchestration** — pairs left and right temples independently, tracks per-arm
  connection state, and sequences left-arm ACKed writes before right-arm writes.
- **Rich display strategies** — static notices (`0x71`), interactive paginated notes with
  TouchBar paging (`0x51`), teleprompter scrolling (`0x31`/`0x51`), 576x136 1-bit BMP
  images (`0x15`/`0x20`/`0x16`), native notifications (`0x4B`), persistent Quick Notes
  (`0x1E`), turn-by-turn navigation (`0x0A`), native firmware teleprompter (`0x09`),
  and live streaming text (`0x52`/`0x53`).
- **Display geometry & device settings** — virtual display height/depth (`0x26 0x08`),
  dashboard visibility (`0x26 0x07`), time/weather sync (`0x06`), head-up angle (`0x0B`),
  head-up mode (`0x08`), double-tap action (`0x26 0x06`), wear detection (`0x27`),
  long-press forwarding (`0x26 sub 0x07`), and hardware countdown (`0x07`).
- **Microphone stream observer & hardware events** — inbound `0xF1` LC3 audio frames via
  `startMicrophone()` plus single/double/triple temple taps, long-press start/end, head
  tilt, wear state, case/charging state, battery reports with firmware revisions, serial
  numbers, and raw BLE payloads.
- **Hardened transport** — serialized GATT write queue per arm, opcode-verified ACK
  matching, UTF-8 boundary-preserving packet chunking, and bounded pagination helpers.

## Modules

| Module    | Description                                                         |
| --------- | ------------------------------------------------------------------- |
| `even-g1` | The SDK library (pure Kotlin protocol core + Android BLE transport)  |
| `sample`  | Tabbed demo utility: scan/connect/pair, then test every SDK feature  |

## Requirements

- Android API 26+ (minSdk 26), JDK 17, Android Gradle Plugin 8.2.x.
- Runtime permissions: `BLUETOOTH_SCAN` + `BLUETOOTH_CONNECT` (API 31+), or
  `ACCESS_FINE_LOCATION` (API <= 30).
- The glasses must be in BLE pairing mode (fold left temple first, place in the charging
  case plugged into USB-C power, wait 5s, then open the case lid) and not held by the
  official Even app.

## Quick start

```kotlin
val g1 = EvenG1Client(context)

// Observe dual-arm connection state and hardware events
lifecycleScope.launch {
    g1.events.collect { event ->
        when (event) {
            is G1Event.Tap -> log("tap ${event.side} x${event.count}")
            is G1Event.Battery -> log("${event.side} battery ${event.percent}%")
            else -> {}
        }
    }
}

// Scan + connect both arms (detects _L_ / _R_ from the advertisement name)
g1.pairArm(ArmSide.LEFT)
g1.pairArm(ArmSide.RIGHT)

// Display content
g1.showStaticText("Meeting starts in 5 minutes.")
val pager = g1.showPaginatedText(longArticleText)   // taps turn pages
pager.next(); pager.prev(); pager.destroy()

val scroller = g1.showScrollingText(
    script,
    ScrollingTextOptions(
        lineIntervalMs = 1800,
        headerLine = G1Protocol.createCountdownHeader(totalMs = 10 * 60_000),
    ),
)
scroller.pause(); scroller.resume(); scroller.stop(clear = true)

// Device commands
g1.setBrightness(24)
g1.setSilentMode(true)
g1.requestBattery()
g1.clearScreen()
g1.disconnect()
```

### Images

The SDK converts native Android image sources for you — no manual Bitmap step needed:

```kotlin
// Drawable resources and vector drawables directly
// (scaled/fitted onto the 576x136 canvas, dithered, streamed)
g1.showBitmap(R.drawable.my_logo)

// Any drawable object (layer-lists, adaptive icons, ...)
g1.showBitmap(myDrawable)

// Photo-picker / camera Uris, decoded with inSampleSize downsampling
g1.showBitmap(photoUri, BmpSendOptions(dither = true))

// Snapshot any view or card layout
g1.showBitmap(myCardView)

// Or draw directly on a ready 576x136 canvas
// (encoding and streaming handled by the SDK, off the main thread)
g1.showCanvas { canvas ->
    canvas.drawText("Hello G1", 24f, 60f, paint)
}

// Plain Bitmaps, pixel buffers, and raw 1-bit BMP bytes also work
g1.showBitmap(myBitmap)
g1.showBitmap(pixelArray)
g1.showBitmap(g1BmpBytes)
```

Both arms receive the stream concurrently (with independent ACK waits) and the BLE
connection is boosted to `CONNECTION_PRIORITY_HIGH` for the transfer, roughly halving
total send time versus sequential streaming.

### Bitmap animation (experimental)

`startBitmapAnimation` plays a sequence of frames e-ink style — each frame is
streamed to both arms concurrently, held on screen for its duration, then the
next frame streams. Frames accept anything `showBitmap` accepts via
`BmpImageSource` (bitmap, resource, drawable, Uri, view, pixels, raw BMP bytes,
or a canvas draw-lambda):

```kotlin
val animation = g1.startBitmapAnimation(
    listOf("G", "Am", "F", "C").map { chord ->
        BitmapAnimationFrame(
            image = BmpImageSource.OfCanvas { canvas ->
                canvas.drawText(chord, 288f, 110f, chordPaint)
            },
            label = chord,
        )
    },
    BitmapAnimationOptions(frameDurationMs = 900, loop = true),
)

animation.pause()
animation.resume()
animation.next()
animation.goTo(2)

// Song-synced live replacement (e.g. the actual chord sequence)
animation.setFrames(newChordFrames)

animation.stop(clear = true)
```

Playback is observable: pass `onFrame` in the options or collect
`animation.frameChanges` to drive app UI from the frame index/label.

### Notifications, quick notes, navigation

```kotlin
g1.sendNotification(G1Notification(title = "Standup", message = "Room 4B in 5m"))
g1.setQuickNote(1, "Gate", "Terminal 2 B14")

val nav = g1.startNavigation(
    NavigationInfo(
        direction = NavigationDirection.RIGHT,
        turnDistance = "120m",
        roadName = "Market Street",
        timeRemaining = "14 min",
    ),
)
nav.update(nextInfo)
nav.arrive("Arrived")
```

### Microphone (LC3 frames)

```kotlin
val mic = g1.startMicrophone(onData = { chunk -> processLc3(chunk.seq, chunk.data) })
// mic.audio is a SharedFlow of raw 0xF1 frames (200 bytes = 10 x 20-byte LC3 frames)
mic.stop()
```

For decoded PCM, use `Lc3StreamDecoder` — it works out of the box: the SDK
vendors [google/liblc3](https://github.com/google/liblc3) (Apache-2.0) as a native
library built via the NDK, so no extra dependency or codec wiring is needed:

```kotlin
val decoder = Lc3StreamDecoder(
    g1,
    Lc3StreamDecoder.Lc3StreamConfig(mode = Lc3StreamDecoder.Lc3StreamConfig.Mode.ASSIST),
)
val stream = decoder.start(scope, onPcm = { chunk -> feedTranscriber(chunk.data) })
stream.stop()
```

To use a different decoder, implement the small `Lc3Codec` interface
(`configure` / `decode(frame, plc)` / `reset`) and pass it as the third
constructor argument. `NativeLc3Codec.isAvailable` reports whether the bundled
native codec loaded on the current runtime (it is `false` on JVM unit tests,
where the decoder falls back to raw-frame-only behaviour).

> If the glasses sit idle on the dashboard, clear and open a text screen first
> (`showStaticText("Listening...", StaticTextOptions(mode = TextDisplayMode.STREAMING))`)
> so the firmware wakes the mic gain path.

The framing pipeline is allocation-free: a flat `ByteArray` ring buffer slices
exact 20-byte LC3 frames, PCM accumulates in primitive `FloatArray`s, and one
frame buffer is reused across decodes — no per-byte or per-frame allocations on
the ~200-byte/100ms notification stream.

### Observability (hook into any Android UI)

Everything device-side is exposed as Kotlin Flows, so you can collect it straight into
`lifecycleScope`, Compose state, or ViewModels:

```kotlin
// Aggregated hardware state (battery, silent mode, brightness, wear, charging,
// display position). Populate with g1.syncState() or individual queries.
lifecycleScope.launch {
    g1.deviceState.collect { state ->
        batteryLabel.text = "L ${state.leftBattery ?: "-"}%  R ${state.rightBattery ?: "-"}%"
    }
}

// Which arms are connected
g1.connectedSides.collect { sides -> /* update UI */ }

// Controllers expose their live state too:
scroller.lineChanges.collect { change -> /* visible line window */ }
teleprompter.progress.collect { p -> /* percent + elapsed/remaining */ }
liveCaptions.textState.collect { text -> /* mirror captions in-app */ }
navigation.infoState.collect { info -> /* current trip card */ }
```

Controllers also accept new content while running — no stop/restart cycle needed:

```kotlin
pager.updateText("Newly loaded note")       // re-paginates and re-renders
scroller.updateText("Updated script")       // re-wraps and restarts the loop
teleprompter.updateText("New section")      // native 0x09 text update
live.update("Streamed AI reply")
```

## Demo app

The `sample` module is a tabbed playground that mirrors the web SDK's desktop
playground, reorganized into phone-sized pages (programmatic UI, no XML layouts):

| Tab          | What you can do                                                                 |
| ------------ | ------------------------------------------------------------------------------- |
| **Connect**  | Scan (15s), pair each discovered arm with one tap, reconnect saved arms, disconnect, read battery, unpair |
| **Text**     | Static notices, tap-to-turn paginated text, teleprompter scrolling (optional 10-min countdown header), live captions (append/replace), clear screen |
| **Image**    | Render demo art or a bar chart on a 576x136 canvas and stream it as BMP packets with live progress |
| **Alerts**   | Native notification cards, the four quick-note slots, notification auto-display mode |
| **Settings** | Brightness + auto, silent mode, head-up angle/mode, dashboard visibility, display height/depth, wear detection, long-press, double-tap action, time sync, and device queries |
| **Nav**      | Turn-by-turn card: start, update direction/distance/road, arrive, stop |
| **Mic**      | Open the glasses microphone and watch inbound LC3 frame stats (packets, bytes, seq gaps) |
| **Events**   | Rolling log of taps, wear state, ACKs, battery reports, readbacks, and every demo action |

Install and run it with:

```bash
./gradlew :sample:installDebug
```

### Protocol-level access

All packet builders and the inbound decoder are public and dependency-free
(`G1Protocol`, `G1Bmp`, `G1Text`, `InboundDecoder`), so you can use them headlessly —
e.g. in JVM unit tests or custom transports.

## Build & test

```bash
./gradlew :even-g1:testDebugUnitTest   # protocol/text/BMP/decoder unit tests
./gradlew :sample:assembleDebug        # demo app
```

CI (`.github/workflows/ci.yml`) runs the unit tests and assembles the sample app on
every push and pull request.

## Distribution

Depend on the library module directly in a multi-module Android project, or via
[JitPack](https://jitpack.io/#kylemontague/even-g1-android) (JDK 17 configured in
`jitpack.yml`) once a release tag exists:

```groovy
implementation 'com.github.kylemontague.even-g1-android:even-g1:<tag>'
```

The unit tests cover text wrapping/chunking, `0x4E`/`0x4B`/`0x04` framing, BMP encoding
and CRC32-XZ packetization, teleprompter/live-text/navigation packet layout, and inbound
event decoding — mirroring the `test/` suite of the web SDK.

## Mapping to even-g1-web

| even-g1-web                                                | even-g1-android                                             |
| ---------------------------------------------------------- | ----------------------------------------------------------- |
| `new EvenG1Client(options)`                                 | `EvenG1Client(context, scope, Options(...))`                |
| `pairArm(side)`                                             | `pairArm(side)` (suspends; scans + connects)                |
| `reconnect()`                                               | `connect(side, device)` (Android remembers bonded devices)  |
| `on('connectionChange')`                                    | `connectionState: StateFlow<G1ConnectionState>`             |
| `on('tap')`, `on('battery')`, ...                           | `events: SharedFlow<G1Event>`                               |
| `showStaticText` / `showPaginatedText` / `showScrollingText`| same names, suspend funs / controllers                      |
| `startTeleprompter` / `startLiveText` / `startNavigation`   | same names                                                  |
| `showBitmap(canvasOrImage)`                                 | `showBitmap(bitmap / pixels / rawBmpBytes)`                 |
| `startMicrophone` + `Lc3StreamDecoder`                      | `startMicrophone` + `Lc3StreamDecoder` (LC3→PCM built in via liblc3) |
| `writeMode: 'withResponse'`                                 | `Options(writeWithResponse = true)`                         |

## License

MIT — ported from [even-g1-web](https://github.com/kylemontague/even-g1-web) by Kyle
Montague; see [LICENSE](LICENSE).

Bundles [google/liblc3](https://github.com/google/liblc3) (LC3 codec, Apache-2.0)
as a native library — see [even-g1/src/main/cpp/liblc3/LICENSE](even-g1/src/main/cpp/liblc3/LICENSE).
