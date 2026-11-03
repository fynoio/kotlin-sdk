# Fyno In-App SDK (Kotlin / Android)

Headless-first in-app inbox SDK. The core module has **no UI and no Compose
dependency**; an optional Compose module provides a drop-in notification centre.

## Modules

| Module | Purpose |
|---|---|
| `fyno-inapp-core` | Socket transport, typed models, reducer/store, encrypted cache, lifecycle. Exposes `StateFlow<InAppState>` + `SharedFlow<InAppEvent>`. No Compose. |
| `fyno-inapp-compose` | Optional `FynoNotificationCenter()` built on core. |
| `sample` | Demo app with two product flavors demonstrating both modes. |

## The two modes

The mode is a **compile-time choice of dependency**, not a runtime boolean, so
apps that build their own UI never ship the SDK's UI code.

```kotlin
// Mode 1 - SDK renders the inbox
implementation("io.fyno:fyno-inapp-core:<v>")
implementation("io.fyno:fyno-inapp-compose:<v>")

// Mode 2 - headless; you render everything from state
implementation("io.fyno:fyno-inapp-core:<v>")
```

Verified on the built APKs — the headless APK contains zero references to the
SDK's UI package:

```
headless  size=8.9M  compose-UI-refs=0    core-refs=436
withUi    size=9.6M  compose-UI-refs=193  core-refs=475
```

## Usage

```kotlin
val inApp = FynoInApp.create(
    context = applicationContext,
    config = FynoInAppConfig(
        workspaceId = "...", integrationId = "...",
        userId = "...", signature = signatureFromYourBackend,
        endpoint = "https://inapp.fyno.io",
    ),
)
inApp.connect()

// State (headless mode renders from this)
lifecycleScope.launch {
    inApp.state.collect { s -> badge.text = "${s.unreadCount}" }
}

// Events - includes silent messages, which never enter the inbox
lifecycleScope.launch {
    inApp.events.collect { e ->
        if (e is InAppEvent.MessageReceived) handle(e.message)
    }
}

inApp.markAsRead(msg); inApp.deleteMessage(msg)
inApp.markAllAsRead(); inApp.deleteAllMessages()
inApp.loadNext(); inApp.refresh(); inApp.updateLastSeen()
```

## Persistence and cleanup

Cached so a cold start is not a blank inbox. **Only notification content is
cached** — never credentials.

- AES-256-GCM via a non-exportable **Android Keystore** key.
- Key alias and filename derived from `SHA-256(workspaceId|userId)`, so two
  accounts on one device cannot read each other's inbox.
- Stored in `noBackupFilesDir`; app sets `allowBackup=false` plus explicit
  backup/device-transfer exclusion rules.
- Unreadable or tampered cache is discarded, never partially surfaced.

`disconnect()` vs `reset()` are deliberately different:

| | `disconnect()` | `reset()` (logout) |
|---|---|---|
| Socket | closed | closed, listeners removed |
| Cache | **kept** | **key destroyed, file overwritten + deleted** |
| State | connection only | zeroed to `InAppState()` |
| Reusable | yes | no — create a new instance |

`reset()` destroys the Keystore key *before* deleting the file, so an
interrupted purge still leaves the residual bytes cryptographically dead.

## Handshake and origin

Native Android sends no browser `Origin` header, so the server's origin check
hit `undefined.includes(...)` and the handshake failed. The SDK now sends the
host app's package name as `origin`:

```
headers: { "origin": "com.customer.app", "x-fyno-signature": "..." }
auth:    { user_id, WS_ID, Integration_ID, x-fyno-signature,
           platform: "android", app_id: "com.customer.app",
           origin: "com.customer.app" }
```

It is derived from `context.packageName` inside `FynoInApp.create()`, so the host
app does not supply it. Register that package name as an allowed origin for the
integration server-side.

### Watch out: `applicationIdSuffix`

`context.packageName` returns the **applicationId**, which includes any
`applicationIdSuffix`. A `.debug` build type or a suffixed flavor therefore sends
`com.customer.app.debug` while the registered origin is `com.customer.app`, and
the handshake is rejected.

AGP rewrites the merged manifest's `package` attribute to the applicationId, so
the original namespace is **not** recoverable from the manifest at runtime:

```
merged manifest package="io.fyno.inapp.sample.headless"   <- rewritten
activity  android:name="io.fyno.inapp.sample.MainActivity" <- namespace survives here
```

So the SDK resolves the origin in three tiers:

| Priority | Source | Use |
|---|---|---|
| 1 | `FynoInAppConfig.origin` | app computes it at runtime |
| 2 | manifest `<meta-data>` | **preferred** — declarative, no Kotlin needed |
| 3 | `context.packageName` | correct when no suffix is applied |

Declare it in the manifest:

```xml
<application>
    <meta-data android:name="io.fyno.inapp.ORIGIN" android:value="com.customer.app" />
</application>
```

The sample's `headless` flavor keeps `applicationIdSuffix = ".headless"` on
purpose, so it reproduces the problem and demonstrates the fix:

```
runtime context.packageName : io.fyno.inapp.sample.headless
manifest ORIGIN meta-data    : io.fyno.inapp.sample        <- what is sent
```

Blank values at any tier fall through rather than being sent — a blank origin
reproduces the original server-side crash.

**Rejected alternative:** deriving the namespace from the launcher activity's
class name. It survives the merge (above), but in multi-module apps the launcher
activity routinely lives in a feature module with an unrelated package, and a
fully-qualified `android:name` defeats it — it would silently send a plausible
but wrong origin.

`origin` / `app_id` are for integration lookup only. A package name is trivially
spoofable and is never treated as a credential; the HMAC remains the authenticator.

## Transport wiring

`FynoInApp.connect()` registers inbound handlers before opening the socket, so
`SocketIoTransport` buffers them and binds them when the socket is created.
Binding directly (`socket?.on(...)`) silently discarded every inbound listener,
because the socket does not exist yet at registration time — connection state
still updated (it is held in a field), so the socket looked healthy while no
message, page or status update ever arrived.

`connect()` also runs again on every foreground transition, so transport-level
listeners are registered once and guarded against duplicate binding.

`SocketIoTransportBindingTest` covers this against the real transport, not a
fake: reintroducing the bug fails 3 of its 4 tests.

## State and pagination

- **`updateLastSeen` emits a bare `true`**, not an object — the server expects a
  scalar there. `markAll:read` and `markAll:delete` emit with no arguments.
- **Page 1 is fetched on `connectionSuccess`, not when the socket opens.** An
  open socket does not mean the server has finished authenticating the session;
  a `get:messages` sent before `connectionSuccess` is silently ignored and never
  retried. A 3s fallback covers a server that never emits it.
- **Page 1 is fetched once per connection.** Both the transport reaching
  Connected and the server's `connectionSuccess` trigger it, so a server that
  does not emit `connectionSuccess` still populates — deduplicated so a server
  that does emit it produces one request, not two. The flag resets on disconnect
  so a reconnect resyncs.
- **Lazy loading.** Both UIs request the next page when the list scrolls within
  3 items of the end; the old "Load more" button is gone. `loadNext()` latches
  `isLoadingMore` (previously checked but never set), so a fast scroll cannot
  fire the same page repeatedly.
- **Pages append, never replace.** Duplicate ids across pages are dropped.
- **`markAllAsRead()` only flips read state.** It never removes messages.
- **Only a solicited page may replace the list.** Every `get:messages` the SDK
  sends is counted; a `messages:state` arriving with no request outstanding is an
  unsolicited broadcast and is **merged by id**, never used as a replacement.
  This is the real fix for "mark all as read emptied the UI": the server answers
  `markAll:read` with a broadcast describing the now-empty *unread* set, and an
  earlier value-based guard (`totalCount > 0`) did not catch it because the
  payload reported `totalCount: 0`. Counts for broadcasts are recomputed locally.
- **The server's echoed `page` is not trusted.** The SDK tracks the page it asked
  for; a server that omits `page` would otherwise pin state at page 1 and make
  `loadNext()` request page 2 forever.

### Connecting once

Three separate causes of duplicate connections and doubled events, all fixed:

1. `connect()` called `wireHandlers()` every time, so a second call registered
   every inbound handler twice and each event fired twice. Now wired once.
2. In `Automatic` lifecycle mode, `connect()` opened the socket *and* attached a
   `ProcessLifecycleOwner` observer — which replays `onStart` immediately when
   the app is already foregrounded, opening a second connection. The observer
   now owns connecting in Automatic mode.
3. `SocketIoTransport.connect()` only skipped when `connected()` was true, which
   is false during the handshake. A concurrent attempt now short-circuits.

## UI design

Designed against the `ui-ux-pro-max` checklist. Decisions that matter:

- **Vector icons only.** Every glyph is a Material vector — no emoji, which are
  font-dependent and can't be themed or tinted. `material-icons-extended` is
  ~15MB in a debug build and **1.4MB after R8** (measured on the sample: 17M
  debug → 1.4M release), so keep `isMinifyEnabled = true` for release.
- **Design tokens** in `FynoTheme`, with light and dark defined together rather
  than one inverted from the other. Dark uses desaturated tonal variants.
  Override by wrapping the centre in your own `MaterialTheme`.
- **Touch targets ≥48dp** on every control; body text 16sp, nothing below 12sp,
  and all sizes scale with the system font setting.
- **Unread is never signalled by colour alone** — a dot, a tinted row and a
  heavier title, so it survives colour-blindness and greyscale.
- **Skeleton rows on first load**, not a blocking spinner; they reserve the row
  shape so nothing shifts when data lands.
- **Distinct empty states** for "all caught up" and "nothing matches these
  filters", the latter with a Clear filters action.
- **Offline strip** when the socket drops, so cached content isn't mistaken for
  live content.
- **Destructive confirmation** before Clear all, in the error colour and
  separated from the primary action.
- **Motion** is 200–220ms with fade + a short rise on row entry; no animation
  blocks input.

## The bell (SDK-provided entry point)

The parent app drops one composable into its own UI; tapping it opens the
notification centre.

```kotlin
TopAppBar(
    title = { Text("Your App") },
    actions = { FynoNotificationBell(client) },
)
```

The Activity is declared in the SDK's own manifest, so host apps add nothing.
To open it without the bell:

```kotlin
FynoCenterHost.open(context, client)
```

- Unread badge driven by SDK state, capped at `maxBadgeCount` ("99+").
- A dot badge when messages arrived but the centre has not been opened
  (`hasUnseenNotifications`); opening it calls `updateLastSeen()`.
- Custom icon via the `icon` slot — the default is a bell glyph, so the SDK
  pulls in no icon dependency:
  ```kotlin
  FynoNotificationBell(client, icon = { Icon(painterResource(R.drawable.bell), null) })
  ```
- Opens `FynoNotificationCenterActivity` — its own screen, with system back and
  predictive-back working normally, rather than a sheet over your UI.
- Message, button, quick-reply and attachment callbacks pass through to the
  centre.

The `withUi` sample is exactly this: an app screen with the bell in its top bar.

## Rich message content

`NotificationContent` carries `attachments`, `buttons` and `quickReplies`,
parsed tolerantly (`attachments`/`media`, `buttons`/`actions`,
`quick_replies`/`quickReplies`; attachment entries may be bare URL strings or
objects, with type taken from an explicit mime type or inferred from the URL).
Entries missing a URL or label are dropped rather than rendered blank.

The Compose module renders them — images inline via Coil, other attachments as
chips, buttons as outlined buttons, quick replies as suggestion chips — through
`FynoRichContent()`, or individually via `FynoAttachments()`,
`FynoMessageButtons()` and `FynoQuickReplies()`.

```kotlin
FynoNotificationCenter(
    client = client,
    onButtonClick = { msg, button -> openUrl(button.actionUrl) },
    onQuickReply = { msg, reply -> sendToYourBackend(reply.payload) },
)
```

### Media viewer

Tapping an attachment opens it **inside the app** — a full-screen viewer over a
scrim with a close button, not an external intent:

- **Images**: pinch-to-zoom and pan, with loading and error states.
- **Video / audio**: inline `VideoView` with standard transport controls.
- **Documents**: rendered in a `WebView` with JavaScript disabled (it displays
  remote content the app did not author). An optional "open externally" action
  is available via `onOpenExternally`.

Failures show what went wrong instead of a blank box — a common cause is media
served over plain HTTP, which is blocked by `usesCleartextTraffic="false"`.

Pass `onAttachmentClick` to `FynoNotificationBell` or `FynoNotificationCenter`
to handle attachments yourself instead.

**Quick replies are reported to the host app, not sent over the socket.** There
is no agreed socket event for submitting a reply, so the SDK does not invent one
— give us the event name and payload shape and it becomes a one-line addition.

## Filtering

Two independent dimensions, matching the server contract:

| Dimension | Applied | API |
|---|---|---|
| Tag | **server-side** — `get:messages` with `filter: "<tag>"` | `setTagFilter("payments")` / `setTagFilter(null)` |
| All / Unread | **client-side**, over loaded messages | `setReadFilter(ReadFilter.Unread)` |

They compose: selecting a tag refetches page 1 for that tag, and All / Unread
then apply within it. `state.visibleMessages` is what the UI renders.

**The server's `filter` argument carries a tag, not a read state.** Sending
`filter: "all"` matched no tag, so every page came back empty and nothing ever
loaded. When no tag is selected the field is now omitted entirely:

```
-> get:messages {"page":1,"limit":20}                      // all tags
-> get:messages {"page":1,"limit":20,"filter":"payments"}  // one tag
```

`setReadFilter` sends nothing, so switching All/Unread cannot empty the list.
Changing the tag keeps the current messages visible until the new page lands.

Unread counts come from the server and cover the whole inbox; the Unread *list*
only covers loaded pages, which the UI states.

`MessageFilter` and `FilterEncoder` have been removed — they modelled filtering
as one dimension with a server-encoded read state, which is not how the server
works.

## Errors and diagnostics

Socket failures used to surface as a bare message with no cause. Now:

- **Warnings and errors always reach logcat** (tag `FynoInApp`), regardless of
  `debugLogging` — an SDK that goes silent in production is why these were hard
  to diagnose. Only verbose DEBUG output is gated.
- **`connect_error` reports the actual reason**, not just a fatal/transient
  classification; Exceptions, JSON bodies and strings are all unwrapped.
- **Disconnects carry Socket.IO's cause** (`io server disconnect` vs
  `transport close` / `ping timeout`), so a server kick no longer looks like a
  network drop. A server-side kick raises a visible error.
- **`InAppError` carries `event` and `code`**, so a failure names the operation
  that caused it: `SERVER on get:messages [503]: ... (retryable)`.
- **Dropped emits are reported.** Tapping "mark all read" while offline used to
  do nothing silently; it now raises a retryable error.
- **Stale errors are cleared** on reconnect and on a successful page load.

### Tracing the raw socket contract

With `debugLogging` or `diagnosticsEnabled` on, the SDK registers Socket.IO's
`onAnyIncoming` / `onAnyOutgoing` and logs **every** event in both directions,
including ones it does not handle:

```
-> outbound [get:messages] {"filter":"all","page":1,"limit":20}
<- inbound  [messages:state] {"messages":[...],"totalCount":42}
```

This is the fastest way to find a payload-shape mismatch — if an expected event
never appears, or arrives under a different name or shape, it shows up here.

### In-app log panel

Set `diagnosticsEnabled = true` and read `client.diagnostics`:

```kotlin
val logs by client.diagnostics.collectAsStateWithLifecycle()
```

A bounded 64-entry ring buffer, newest first, exposed as a separate `StateFlow`
rather than a field on `InAppState` — otherwise every log line would recompose
the inbox and re-trigger the cache write path. Both sample flavors render it:
`FynoDiagnosticsPanel()` in `withUi`, a hand-rolled panel in `headless`.

**Every diagnostic string is passed through `Redactor` first**, which strips the
signature — a 401 body can echo the rejected header back verbatim. Notification
titles and bodies are never written to logs or diagnostics.

## Security decisions

- The `signature` is **memory-only** and never persisted; the host app
  re-supplies it on each `create()`. There is no field for an integration
  token — that must never ship in an APK.
- `FynoInAppConfig.toString()` redacts the signature (unit-tested).
- Cleartext endpoints are rejected at construction; `usesCleartextTraffic=false`.
- Notification titles/bodies are never logged. `FynoLog` logs identifiers only,
  and only when `debugLogging = true`.
- Transport is WebSocket-only, skipping the XHR-polling handshake where the
  server's browser-Origin check lives.
- Auth failures disable reconnection rather than retrying a bad signature.
- `platform` / `app_id` are sent for integration lookup only and are documented
  as spoofable — the HMAC remains the authenticator.

## Build and test

```bash
./gradlew :fyno-inapp-core:testDebugUnitTest     # 110 tests
./gradlew :sample:assembleWithUiDebug            # SDK-rendered UI
./gradlew :sample:assembleHeadlessDebug          # app-rendered UI
```

### Choosing the flavor in Android Studio

The sample has two variants. `withUiDebug` is marked `isDefault = true`; without
that Android Studio selects the alphabetically-first flavor, which is `headless`.

To switch: **View → Tool Windows → Build Variants**, then set the `sample`
module's Active Build Variant to `withUiDebug` or `headlessDebug`. Both share an
applicationId, so installing one replaces the other.

Requires **JDK 17–21** — AGP does not support JDK 26. Set `org.gradle.java.home`
in `local.properties` (gitignored) if your default JVM is newer.

### Verification status

- 110 JVM unit tests pass: reducer transitions, inbound socket wiring, transport
  handler binding, logout/disconnect cleanup, cache serialization, GCM framing,
  config/diagnostic redaction, handshake origin, and three-tier origin
  resolution (Robolectric).
- Both APK flavors build; the headless/UI split is verified with `dexdump`.
- **Not yet run on a device or emulator** — this machine has no AVD and no
  system image installed. Android Keystore cannot execute off-device, so
  Keystore key generation and the real file cache are verified by construction
  and by JVM-equivalent crypto tests, not by an on-device run.

## Open server-contract items

These are unresolved **server-side** and are stubbed deliberately:

1. **Tag filtering** — no wire encoding exists, so it runs client-side over
   loaded pages and the UI says so. Supply a `FilterEncoder` to move it
   server-side. See "Filtering by tag".
2. ~~**Native origin handling**~~ — **implemented, pending live-server
   confirmation.** The SDK sends the app package name as the `origin` header and
   mirrors it into the auth payload. Verified that engine.io-client 2.1.0's
   WebSocket transport does apply `extraHeaders` to the OkHttp upgrade request
   (it seeds a case-insensitive `TreeMap` from `extraHeaders` in `doOpen()` and
   calls `addHeader` for each) — so the header does leave the device. Not yet
   confirmed against a running Fyno server. Confirm whether the server reads
   `handshake.headers.origin` or `handshake.auth.origin`; the SDK sends both.
3. **Quick-reply submission** — no socket event is defined for sending a reply,
   so selections are handed to the host app instead.
4. **Tag-based replacement** (`notifyTagUpdate`) is parsed but not acted on: a
   new message with an existing tag does not replace the older one.
5. **`expireAt` is parsed but not enforced** — expired messages are not hidden
   or purged locally.
6. **Cursor pagination** — `direction !== 'next' || direction !== 'prev'` is a
   tautology (always true), so `prev` is dead; and `previos` is misspelled.
   The SDK uses page-based pagination for now; `loadNext()` keeps the public
   API stable when the transport switches to cursors.
