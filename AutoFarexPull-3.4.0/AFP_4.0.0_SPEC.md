# AutoFarexPull 4.0.0 — Tactical Survival Specification

Status: implementation in progress. This document is the acceptance checklist for the 4.0.0 branch. A checked item must not be marked complete until compiled and tested in-game by the maintainer.

## Baseline and release rules

- Base branch: `feature/afp-3.8.10-spymode-anchor-fix`.
- Preserve verified 3.8.x behavior: LAN/Relay Host+Client, encrypted peer sessions, SpyMode, Anchor, Discover, smart inventory, Mod Menu metadata and existing settings.
- Version target: 4.0.0, Minecraft 1.21.11, Fabric, Java 21.
- No GitHub Actions build is required; release candidate is built manually by the maintainer.
- Every feature must have an independent setting, with sensible defaults and persisted configuration.
- Existing Relay clients (3.8.x / protocol v1) must continue to connect after Relay v2 deployment.

## Core reliability

### Host settings layout
- Fix the displaced Host settings heading: “Настройки поведения экземпляра AFP в роли Host”.
- Verify all settings labels, controls, scrolling and resizing.

### Location Watchdog
- Track full XYZ and dimension continuously while the Host is active.
- Detect unexpected position changes and classify: small drift, likely teleport, dimension change, unavailable world/player state.
- For small drift, attempt safe pathfinding back to the last trusted location.
- If walking fails, use the last verified working /home. If no verified home exists, discover candidates through server command suggestions and test them.
- Verify every recovery by observing actual position/dimension change.
- Re-check immediately after teleport. If the location is lost again, begin another recovery cycle.
- After three consecutive failed recovery cycles, notify the team of a suspected base attack and include the observed reason; do not claim an attack as fact without evidence.

### Shared /home cooldown discovery
- Initially probe /home and parse server cooldown responses.
- Cache per-server cooldown locally and announce candidate values to online AFP Hosts.
- On joining, query peers and use a quorum/majority of unique trusted peers; ignore duplicate votes and stale reports.
- If a supposedly respected cooldown is rejected, ask peers whether they also observe rejection. If a majority confirms, parse the new cooldown and retry with a one-second safety increment until accepted.
- Broadcast the accepted value. Relay carries opaque authenticated events only; the application layer validates source, freshness, server scope and votes.

## Reconnect and lobby recovery
- Persist the previous server address and last trusted server/dimension/location.
- On disconnect, retry the same server after 10 seconds until connected or manually stopped.
- Detect whether the player returned to the expected world/location.
- If placed in a lobby, inspect inventory items and interact with likely server-selector items; remember successful item/slot and target server.
- If the remembered selector fails, try /hub and known aliases, then test other selector entries.
- Detect jail/captcha/queue/maintenance messages and report state rather than blindly looping.
- If the correct server is reached but the old location is absent, try verified /home recovery.
- Persist a successfully identified selector route; invalidate it only after a verified mismatch.

## Post-Pull healing
- After a successful pull, Host aims at the exact requesting player and reports the rescue event.
- Client reports max HP; Host uses it as target and re-queries if the observed value is suspiciously stale.
- Find splash Regeneration II potions and heal until target HP is reached or a bounded timeout/failure occurs.
- Creative-mode probing is opt-in and permission-aware. Probe candidate commands, verify actual gamemode change, and share a successful command only as an untrusted hint; each Host must independently validate permissions.
- If Creative is available, refill potion stock under configurable limits. Switch to Survival before throwing potions and restore the prior mode after the operation.
- Never assume a command succeeded solely because it was sent.

## Stasis Pearl Monitor
- Client reports candidate pearl coordinates and trajectory when a pearl is thrown.
- Treat a pearl as a stasis candidate only when multiple configured signals agree (throw direction, near prior rescue/stasis area, descent then upward bubble motion, stable X/Z and repeated bounce).
- Wait for a stable pearl and send exact coordinates only to the authorized Host/session; do not broadcast exact coordinates to unrelated rooms.
- Host verifies the exact pearl entity and adjacent blocks, not merely any pearl in a chunk.
- If Host cannot see the relevant chunk, query trusted nearby AFP Hosts that report visibility, then request exact verification from a suitable observer.
- Re-evaluate after every pull and after every client-reported stasis throw.
- Account for logout pearl disappearance and dimension/server mismatch. Stop monitoring a disconnected owner's pearl; do not confuse hub presence with presence in the target dimension.
- A client pull request remains accepted even if Host cannot currently see the player (vanish/visibility limitations); visibility failure only affects pearl verification.
- States: READY, EMPTY, UNKNOWN. Missing visibility/data must produce UNKNOWN, not a false EMPTY.
- Show a centered, appropriately sized dark-red bold warning “Ваш эндер жемчуг не находится в стазис камере!” and repeat every minute while confirmed missing. Settings control overlay, interval and sound.

## Squad Status — /afp playersinfo
- Available to every authenticated connected client.
- GUI cards with player head, nickname, HP, stasis pearl state, totem count and armor condition.
- Search by nickname; separate Online and Offline lists.
- Armor categories and colors: Отлично (bright green), В норме (yellow), С повреждениями (orange), Плохо (bright red), Сломана (dark red), Нету (white).
- “Сломана” persists until a replacement armor set is detected or three minutes elapse.
- Each player controls whether their telemetry is shared; stale/offline values are labelled as last known.

## Tactical HUD
- Top-right five-bar indicator reuses the vanilla multiplayer server-list connection icon texture.
- Show measured client-to-host ping below it.
- Host states READY/BUSY/OFFLINE are separate from transport connectivity.
- Notify and play a vanilla sound on state transitions: busy, ready, disconnect, reconnect.
- Configurable position, visibility, refresh interval and sounds.

## Panic Lockdown
- Host detects damage and nearby block-break events where the client/server exposes reliable attribution.
- Broadcast panic to all online authorized clients in the same server scope.
- Include player nickname and event type only when attribution is reliable; otherwise report “unknown source”.
- Ignore ordinary block breaking by authenticated teammates; teammate damage to Host still triggers alarm.
- Deduplicate bursts, rate-limit alerts and provide manual /afp panic.
- Relay bus payloads must be authenticated/encrypted by AFP and scoped to the same server; Relay does not infer or store the event.

### Panic Lockdown — Relay v2 event bus implementation added (uncompiled)

- Relay v2 now exchanges ephemeral X25519 public keys between online Host connections registered to the same SHA-256 server scope. Keys are held only in Relay memory and are removed when a Host disconnects, changes scope, or sends `SCOPE|CLEAR`.
- Each Host-to-Host event is encrypted separately for its recipient using an X25519 shared secret and AES-256-GCM. Event ID, origin room, recipient room and server-scope hash are authenticated as AEAD additional data.
- Relay accepts targeted events only from an authenticated protocol-v2 Host connection, routes only to the named online Host in the same scope, enforces per-origin event rate limits, a 64-recipient cap per event and bounded payload size, and does not persist event content or public keys.
- The Java client refreshes its server scope while Host is active, decrypts incoming messages, validates the explicit event-type allowlist (MANUAL, DAMAGE, BLOCK_BREAK, WATCHDOG, GENERAL), sender room, timestamp (30-second freshness window), and the locally calculated server-scope hash, then fans the alert out only to its own authenticated AFP clients.
- Received events are not re-published, preventing cross-room event loops. Duplicate origin-room/event-ID pairs are suppressed. Legacy protocol-v1 clients and existing encrypted room sessions are unchanged.
- Local panic alerts (manual panic, Host damage, attributed nearby block breaks, and the existing watchdog panic notifications) are also published to other online Hosts in the same Relay server scope when E2E peer keys are available. If no peers are available, local alert delivery remains unchanged.
- This is implementation progress only. It has not been compiled or tested against a live Render Relay. Final validation must include two independent Host rooms on the same Minecraft server, a third Host on a different server scope, reconnect/scope-change behavior, replay/rate-limit checks, and v1 client compatibility.
- Trust boundary: the current ephemeral public-key exchange relies on the authenticated TLS Relay to associate public keys with Host rooms. AES-GCM authenticates ciphertext and protects it from passive Relay inspection, but does not prevent an actively malicious Relay from substituting keys. Do not describe this as protection from a malicious Relay; a pinned/signature-backed Host identity layer would be needed for that stronger guarantee.

## Anti-AFK
- Monitor prolonged inactivity and warn before configured thresholds.
- Do not imitate human input or attempt to bypass server anti-cheat/AFK rules.
- Only allow explicit, server-permitted keepalive actions, individually configurable and disabled by default.

## Rescue History — /afp history
- GUI cards for players who connected to this Host.
- Store rescue timestamp, trigger reason, rescued player's observed position/dimension, outcome and diagnostic failures.
- Persist locally in the Minecraft config directory with bounded retention and clear/export controls.
- Clearly distinguish exact observed rescue coordinates from the Host's current location.

## Sounds
- Use only built-in Minecraft sound events (no custom sound assets).
- Configurable event sounds and volume/pitch for pull, success/failure, connection transitions, panic, missing stasis, UI interactions and recovery.

## Discover
- Fix discovery so a client can find the same Host even when it is in singleplayer or on a different server IP.
- Do not filter the Relay directory based on the client's current server address.
- Keep LAN and Relay entries distinct, preserve room isolation and coarse proximity privacy.

## Relay v2
- Keep the existing Supabase room registry schema; no destructive migration.
- Keep protocol v1 endpoints and frames fully functional for 3.8.x clients.
- Add protocol discovery, heartbeat timeout and an opaque host-to-host event bus.
- Hosts register a client-side SHA-256 server-scope identifier; never send raw IP, exact XYZ, passwords or pearl coordinates as Relay metadata.
- Event payloads are opaque, size/rate limited, ephemeral and not persisted.
- Application layer must authenticate, validate, deduplicate and quorum-check events before acting.
- Old clients must not be forced to upgrade simultaneously.

## Settings acceptance
Every feature above receives its own setting(s), grouped into General, Client, Host, HUD, Recovery, Stasis, Squad, Alerts and Privacy where appropriate. Settings must persist across restart and not silently overwrite existing 3.8.x values. Provide explicit defaults, validation bounds and a reset-to-default option.

## Engineering progress (not release acceptance)

The following code has been added to the 4.0.0 branch but is **not yet compiled or verified in-game**:

- Tactical HUD prototype: encrypted per-peer PING/PONG heartbeat, measured round-trip latency, READY/BUSY status, five-bar signal rendering, OFFLINE timeout, visibility setting and persisted config. Later implementation notes below record the vanilla server-list icon texture, position/refresh controls and transition sounds.
- Post-pull healing prototype: pauses the Host's return navigation after an accepted remote rescue, finds the requesting player, checks fresh reported max HP with entity fallback, locates splash Regeneration II potions in the main inventory, swaps them into a hotbar slot, aims at the player and throws within bounded limits. Later implementation notes add configurable limits, server-suggested Creative probing/refill, encrypted untrusted command hints and safe A* distance/line-of-sight approach. In-game validation remains outstanding.
- Relay v2 transport remains generic and ephemeral. Application-level consumers now exist for Panic Lockdown, shared cooldown quorum, Creative command hints and two-stage remote stasis observer verification; all require live multi-Host validation.

Do not mark any of these items complete until a manual Gradle build succeeds and the maintainer verifies the behavior in-game.

### Latest implementation progress (still uncompiled)

- Tactical HUD now uses the vanilla multiplayer server-list ping sprites, supports four screen corners, configurable 1/2/5/10-second refresh, READY/BUSY/OFFLINE transitions, chat notifications on state changes (including disconnect/reconnect) and vanilla note-block pling sounds. Sound and HUD controls remain independently persisted.
- Added safe Anti-AFK inactivity reminders on Host: default OFF, configurable 5/10/15/30-minute threshold. It observes movement, view rotation and normal input; it never simulates input or attempts to bypass server AFK/anti-cheat enforcement.
- Hardened post-pull inventory handling: healing waits while another GUI/container is open and uses the player inventory handler's actual slot mapping when swapping potions.
- These are implementation milestones only. Manual Gradle compilation and in-game validation are still required; none of these features is accepted as release-complete yet.

### Additional 4.0.0 implementation progress (not release acceptance)

- Squad Status now draws actual online player skins using Minecraft's player-skin GUI renderer; offline players retain a safe placeholder head.
- Added per-client Squad telemetry sharing control (health, max HP, totems and armor). The preference persists locally, is sent on authenticated connect and can be changed live. Turning sharing off clears the Host's cached telemetry for that player rather than continuing to display stale private values.
- Manual `/afp panic` command broadcasts to authenticated clients in the same Host room and now also publishes an encrypted, same-server-scope Relay event when eligible Host peers are online. Runtime multi-Host validation remains outstanding.

### Follow-up corrections

- Tactical HUD now renders the vanilla server-list ping/unreachable GUI sprites rather than approximated bars. The Host advertises its heartbeat interval in each ping frame, so the Client's OFFLINE timeout scales with the selected 1/2/5/10-second refresh instead of incorrectly dropping to OFFLINE during a 10-second refresh cycle.
- Squad Status uses the online player's actual cached Minecraft skin texture where available.
- Squad telemetry sharing is independently controlled by each client and defaults to enabled for feature compatibility; disabling it immediately clears that player's cached squad telemetry on Host.

- Squad privacy control also governs stasis status/coordinate telemetry. When sharing is disabled, Host clears both squad metrics and cached pearl data; when re-enabled, the client resumes publishing.

### /home cooldown discovery progress (not release acceptance)

- Added client chat/game-message parsing for common English and Russian cooldown responses, including seconds/minutes forms.
- Parsed cooldowns are cached by a SHA-256 server fingerprint in the local config directory. Home Recovery respects an unexpired cached cooldown and, when the server rejects an in-flight `/home`, waits for the reported duration plus a one-second safety margin and retries the same home rather than cycling to a different home.
- Cross-Host cooldown quorum/gossip is implemented in the later `Shared /home cooldown quorum query` section using the authenticated encrypted Relay bus; it remains uncompiled and untested.
- Host-observed cooldowns are also shared with authenticated clients in the same AFP room using the encrypted peer channel. Each receiving client verifies the server fingerprint before caching; clients cannot submit cooldown values that the Host blindly trusts.
- Host broadcasts observed cooldowns to authenticated clients in the same room and uses the Relay quorum query described below to synchronize cache observations across unique Host rooms. Receivers validate server fingerprints and quorum freshness.
- Post-pull healing now explicitly requests fresh max-HP telemetry from the rescued client when the last report is older than five seconds; requests are rate-limited and respect the client's telemetry-sharing preference.

### Creative refill progress (opt-in, uncompiled)

- Added a separate Host setting for Creative-based potion refill; it defaults OFF. The stock target is configurable (4/8/16).
- If enabled and no Regeneration II splash potions remain, AFP probes `/gamemode creative`, verifies the actual player mode changed, issues a bounded `/give` for `strong_regeneration`, verifies inventory count increased, then requests Survival and waits for the mode change before throwing. If permission or item delivery is denied, it skips refill; it does not assume a command succeeded from sending it.
- If the task ends after a successful Creative probe, it makes a final Survival restoration attempt when the original mode was Survival. In-game verification is still required, especially on servers with custom command aliases or command restrictions.

### Rescue History GUI progress (uncompiled)

- `/afp history` now opens a searchable, scrollable card view with timestamp, player, trigger reason, observed rescued-player position (or `unknown` when the player was not visible), Host position, stasis target block, dimension, and outcome/diagnostic text.
- Added in-screen Export, Clear, and Close controls. Storage remains local and bounded to 200 rows.
- New rows distinguish the rescued player's observed position from the Host position and stasis target. The reader remains compatible with both the original six-field log format and the intermediate seven-field format, so existing local history files are not discarded.

### Panic Lockdown detection progress (implementation added; uncompiled)

- Existing Host health polling remains the damage signal. On a health decrease, AFP checks Minecraft's recent DamageSource and names the attacker only when it resolves to a visible PlayerEntity; otherwise it explicitly reports an unknown/environmental source. A 3-second global cooldown limits repeated health-loss notices. This does not claim that every health loss is an attack.
- Added a separate persisted Host setting for nearby block-break alerts. It defaults ON for compatibility with the enabled Panic Lockdown master setting and can be disabled independently in Host settings.
- Detection uses Minecraft's server-sent block-breaking progress packet. AFP records only final-stage (progress 9) events, and only within 16 blocks of the Host's current session anchor in the same dimension. If the entity resolves to a visible PlayerEntity, its name is reported; if the actor cannot be resolved as a player, the alert says “unknown source” and never guesses a nickname.
- The alert is emitted only if a matching subsequent block-update packet reports that the block became air within 2.5 seconds. The message describes the packet's player attribution as an association with the breaking animation, not proof of malicious intent.
- Authenticated AFP teammates are excluded from ordinary block-break alerts by matching their authenticated room nickname. Host damage alerts are not suppressed for teammates, as required.
- Pending candidates are bounded to 64 entries; alerts are deduplicated per player/block and globally rate-limited. If two different players are associated with the same pending block before its update, that candidate is marked ambiguous and suppressed. No attribution is invented when the breaker entity is not a visible player or when the packet sequence cannot be correlated.
- This client-side method cannot reliably attribute explosions, pistons, bulk/multi-block changes, or servers that omit block-breaking progress packets. Those cases intentionally produce no player accusation. Cross-host panic alerts use the encrypted Relay event bus described above; multi-Host runtime validation remains outstanding.
- Not compiled or tested in-game. Packet ordering, server-specific visibility and false-positive behavior require manual testing.

### Vanilla sound system progress (uncompiled)

- Added a dedicated **Звуки** settings tab with a master switch, individual toggles for pull, success, failure, connection, Panic Lockdown, stasis warning, UI and Home Recovery, plus global volume (25/50/75/100%) and pitch (75/100/125/150%) cycles.
- Sound preferences are persisted in the existing AFP settings file and load with backward-compatible defaults.
- Added vanilla-only sound cues to rescue start/success/failure, connection/re-authentication, Panic Lockdown (including clients receiving panic notices), stasis warning and Home Recovery. Settings tab navigation and its controls use the UI cue.
- Sound playback is scheduled onto the Minecraft client thread. The existing Tactical HUD sound toggle remains separate and unchanged.
- Sound identifiers were checked against Yarn 1.21.11+build.6 documentation; runtime and Gradle validation remain pending.

### Minecraft server reconnect groundwork (uncompiled)

- AFP remembers the last external multiplayer server name and address in the existing settings file while the player is actually connected. Singleplayer is excluded.
- When Minecraft presents its disconnected screen, AFP can automatically retry that exact server every 10 seconds using the normal `ConnectScreen` flow. A failed attempt returns to the disconnected screen and is retried after the interval.
- Added a persistent `Minecraft Reconnect` toggle in General settings. It defaults ON for the requested recovery workflow. The feature does not trigger from the main menu, does not act in singleplayer, and does not attempt arbitrary selector-item interactions.
- This was the initial reconnect groundwork. Later sections document lobby/state detection, guarded selector discovery, menu matching, saved-route selection, `/hub`/`/lobby` fallback and post-selection verification. Full runtime validation remains outstanding.
- The reconnect groundwork now also persists the last trusted block position, dimension and server address. On rejoin to that same server it restores the prior trusted location before accepting the new position; a large displacement or dimension mismatch is left for the existing Location Watchdog/Home Recovery path. The trusted point is refreshed after a verified Home Recovery, not merely because the player spawned somewhere else.

### Reconnect state detection progress (implementation added; uncompiled)

- Added a dedicated Recovery settings tab with an independently persisted toggle for server-state detection.
- Incoming English/Russian chat and game messages are classified as lobby/hub, queue, captcha/verification, jail/restriction, maintenance/restart, or successful join. Notifications are transition-based and rate-limited to avoid chat spam.
- The trusted-location rejoin check also reports an unexpected location/dimension after reconnect, without blindly interacting with inventory selectors or issuing server commands.
- This is the detection/reporting stage; subsequent selector, route matching, `/hub` fallback and post-selection verification sections extend the workflow. Not compiled or tested in-game.

### Lobby selector discovery progress (implementation added; uncompiled)

- When reconnect state indicates a lobby or trusted-location mismatch, AFP scans the player's inventory at a bounded interval for likely server/mode selector items using item IDs and display names in English/Russian.
- Candidate slot/name/ID details are reported once per changed inventory signature; a separate persisted Recovery setting enables/disables this discovery.
- This stage is intentionally read-only: AFP does not click, swap, drop or use inventory items. Remembered-route validation and safe selector interaction remain separate follow-up work. Not compiled or tested in-game.

### Guarded selector probing progress (implementation added; uncompiled)

- Selector probing is restricted to clearly labelled English/Russian selector items (server/game/mode/lobby/play terms); generic compass/clock/nether-star items are no longer treated as selectors by item type alone.
- AFP only probes a recognized selector already present in the hotbar. It temporarily selects that slot, sends one normal main-hand use interaction, and restores the original selected slot after the probe. It never moves, swaps, drops or consumes arbitrary inventory items.
- A handled-container GUI opened by the selector confirms the selector item and its item ID/name/hotbar slot are persisted locally. If use directly returns the player to the exact previously trusted server, dimension and location, that route is also persisted and the reconnect state is marked CONNECTED.
- Candidate attempts are bounded per lobby episode; a GUI is left open for the next recovery stage rather than clicking an unknown menu entry. The Recovery toggle restores the original hotbar selection if disabled during a probe.
- Remaining: safely interpret selector menu entries, identify and choose the previous game server, then verify the trusted location; add /hub aliases as a fallback. Not compiled or tested in-game.


### Selector menu inspection progress (implementation added; uncompiled)

- After a previously identified selector opens a handled-container screen, AFP reads the menu title and up to 54 non-empty menu slots, recording each visible entry's handler slot index, display name and item ID.
- The snapshot is reported once per changed menu contents and retained only for the current client session. AFP does not click, shift-click, drag, swap or otherwise activate any menu entry.
- This is the read-only menu-inspection stage; subsequent saved-server route matching, one-shot selection and trusted-location verification sections extend it. Not compiled or tested in-game.


### Saved-server selector route matching progress (implementation added; uncompiled)

- Selector menu entries are compared against the previously saved Minecraft server name and address using normalized text.
- AFP will issue one ordinary left-click only when exactly one non-player-inventory menu entry contains an explicit saved-name or saved-address match. Zero matches or multiple matches cause no selection; ambiguous matches are reported and left for manual handling.
- The selected entry label, menu title and handler slot are persisted locally for diagnostics and route continuity. This does not claim that a proxy's backend server is identified when the saved Minecraft address/name does not appear in the menu.
- The selection is one-shot per lobby episode; AFP does not repeatedly click an unverified entry. Successful return to the saved server and trusted location still requires separate post-selection verification. Not compiled or tested in-game.

### Stasis pearl verification hardening (implementation added; uncompiled)

- A locally configured stasis point is considered observable only while its chunk is loaded and the saved trapdoor/button/lever block is still present. A missing or replaced mechanism produces UNKNOWN rather than a false EMPTY warning.
- Candidate pearl recognition still requires the configured stasis area, descent and bubble-column evidence, and stable horizontal position; it now additionally requires at least two vertical-velocity direction changes while inside/adjacent to the bubble column before reporting READY.
- Candidate identity changes, horizontal displacement and confirmed disappearance reset the bounce evidence so a previous pearl cannot lend evidence to a new entity. Changing `/afp stasisat` also clears the previous candidate, bounce history and warning timer, so evidence from an old chamber cannot carry over.
- If no owned pearl is currently inside the chamber but a pearl is still loaded near its owner outside the chamber, the state remains UNKNOWN during flight instead of immediately raising a missing-pearl warning.
- Host-side peer verification now also checks that the exact saved stasis mechanism remains valid and that a READY candidate is within the bounded chamber radius before looking for the exact owner/entity near the reported coordinates.
- This is a conservative detection improvement only. It has not been compiled or validated against live server pearl physics; threshold tuning and logout/chunk-visibility behavior remain part of in-game acceptance.

### Guarded hub/lobby command fallback (implementation added; uncompiled)

- If a uniquely matched saved-server menu route fails its 12-second trusted-location verification, AFP requests the server's root command completions using a unique completion request ID.
- The response is accepted only for the matching outstanding request. Command completion IDs are shared across Home Recovery and reconnect requests so concurrent TAB requests cannot consume each other's responses.
- AFP recognizes only exact root suggestions `hub` or `lobby`; it prefers `hub`. It does not infer aliases, parse arbitrary server commands, or try `spawn`, `server`, or other guessed commands.
- At most one command is sent for the current lobby episode. After sending, AFP waits up to 12 seconds and requires the original trusted server address, dimension and position before marking CONNECTED.
- After the one command, AFP permits one selector retry only when the server explicitly confirms a hub/lobby transfer in a recognized response message or the player changes dimension. Ordinary player movement alone is not treated as proof of a hub transfer. The retry reuses the remembered selector first and clears only per-episode probe state. If the transition is not confirmed, selector probing remains stopped. A second failed route does not trigger another hub command.
- If the command does not restore the trusted location, no second command is sent. On the same trusted server in Host mode, the existing Home Recovery may be started; otherwise AFP stops for manual recovery. A missing TAB response or missing exact command suggestion also stops safely without sending chat commands.
- The command-suggestion mixin routes each packet to both Home Recovery and reconnect handlers; each handler validates its own request ID and pending state.
- This remains uncompiled and untested in-game. Server-specific completion behavior and command permissions must be validated during the final manual test pass.

### Post-selection route verification progress (implementation added; uncompiled)

- After the unique saved-server menu entry is clicked, AFP starts a bounded 12-second verification window.
- A route is accepted only when the current server address, saved dimension and previous trusted location are all confirmed. Only then is reconnect state marked CONNECTED.
- If the same server is reached but the old position/dimension is still missing, Host mode hands the saved target to the existing verified Home Recovery routine. A successful Home Recovery now marks the reconnect state CONNECTED and persists the verified location.
- If the route cannot be verified, AFP reports LOCATION_MISMATCH and does not issue blind /hub commands, repeat menu clicks, or guess server aliases. Non-Host sessions are left for manual recovery rather than invoking a Host-only Home Recovery routine.
- This is an implementation milestone only. The existing Home Recovery and the new route-verification integration remain uncompiled and untested in-game.

### Anti-AFK reminder hardening (implementation added; uncompiled)

- Retains the existing opt-in Host-side inactivity reminder and configurable 5/10/15/30-minute interval.
- Movement, rotation and held movement/action keys reset the inactivity timer.
- While any Minecraft screen is open (inventory, chat, container, menu, etc.) or the player is sleeping, reminders are suspended and the activity baseline is refreshed. This avoids warnings while the player is intentionally using a GUI or sleeping.
- The feature is reminder-only: it does not synthesize keyboard/mouse input, move the player, send artificial activity packets, or attempt to evade server AFK/anti-cheat systems.
- Not compiled or tested in-game. Maintainer should verify reminder timing, GUI suspension and persistence of the existing settings.

### Shared /home cooldown discovery (implementation added; uncompiled)

- A Host now shares a cooldown only after observing an actual server rejection of a /home command and parsing an explicit bounded duration. Estimated or inferred cooldowns are never published.
- The observed per-server expiry is still cached locally and sent to the Host's authenticated AFP clients using the existing COOLDOWN frame.
- The same observation is additionally published to other Host rooms through the existing authenticated Relay event bus. The event is encrypted separately for each recipient Host using the existing X25519/AES-GCM channel; no cooldown data is written to Relay storage.
- Receiving Hosts accept only events from the current server-address fingerprint, with a timestamp inside a 30-second freshness window and an expiry no more than 24 hours ahead. Event IDs are deduplicated; stale, replayed, malformed, mismatched-server and out-of-range events are ignored.
- Accepted cooldowns merge by taking the later observed expiry, are persisted in the existing local per-server cache, and are forwarded to that Host's connected AFP clients. Relay-received events are not re-published, preventing loops.
- This shares observed server-side restrictions; it does not bypass a server cooldown or claim majority consensus. The actual server response remains authoritative.
- Relay server routing is unchanged: its existing authenticated Host scope and encrypted BUS transport route events only between Host sessions that registered the same server scope. No coordinates or player location data are included.
- Not compiled or tested against a live Render Relay. Verify multi-Host propagation, same-server isolation, reconnect behavior, expiry, and rejection of stale/replayed events during integration testing.

- Added an independent Host settings toggle `Общий cooldown /home` (default ON, persisted as `recovery.homeCooldownSharing`). OFF stops LAN/Relay sharing, peer queries/reports and remote cache application while retaining the local server-observed cooldown cache and Home Recovery behavior.

### Location Watchdog failure debounce (implementation added; uncompiled)

- Hardened Home Recovery failure observations so repeated dimension/world-state callbacks cannot count the same failed recovery every client tick. Those observations are rate-limited to one per 8-second window.
- Sudden displacement and dimension changes are detected by the separate last-observed-position/dimension trigger. Gradual movement away from the Host anchor is not treated as an instant teleport; it enters the bounded A* return path documented below.
- This debounce is a false-positive/spam guard only; teleport detection and recovery still require an in-game test after compilation.
- Not compiled or tested.


### Host settings heading alignment (implementation added; uncompiled)

- The Host tab description is now centered relative to the settings screen, matching the page's heading alignment instead of being left-anchored to the button column.
- No controls, coordinates, settings keys, or Host behavior were changed.
- Not compiled or visually tested at different GUI scales/resolutions.


### Post-Pull Healing configurable safety limits (implementation added; uncompiled)

- Added persisted Host controls for the maximum healing task duration (15/25/40 seconds; default 25) and maximum Regeneration II splash-potion throws (4/8/12; default 8).
- The healing task now reads these configured limits rather than fixed constants. Existing 3.8.x configs remain compatible through bounded defaults when the new keys are absent or malformed.
- Creative refill remains independently opt-in and its stock target remains independently configurable.
- Not compiled or tested in-game. Verify settings persistence, screen layout, restoration of selected slot/view, and bounded stop behavior.

- Creative refill now snapshots the original vanilla mode (Creative, Spectator, Adventure or Survival) from the player's abilities, switches back to confirmed Survival before throwing healing potions, and requests restoration of that exact original mode after the operation rather than always forcing Survival. Restoration reuses the same TAB-verified `gamemode`/`gm` alias that successfully enabled Creative; restoration itself still needs live permission/runtime verification.

### Shared cooldown Relay hash-scope correction (implementation added; uncompiled)

- Corrected a mismatch between two intentionally different identifiers: the Relay routing scope is SHA-256 of the canonical multiplayer server address, while the local cooldown-cache fingerprint is SHA-256 of a namespaced server identifier.
- New Relay cooldown events use `AFP_HOME_COOLDOWN_V2` and carry both hashes separately. Receivers require the Relay scope to match the locally registered scope and the cache fingerprint to match the current Minecraft server before merging.
- The receiver retains guarded compatibility for V1 cooldown events by validating their single fingerprint against the current local cache fingerprint. The Relay's authenticated same-scope routing remains required.
- This fixes a condition where V1 events could be rejected because the two distinct hashes were compared as though they were identical. Not compiled or tested against live Render.


### Location Watchdog recovery retry backoff (implementation added; uncompiled)

- Added a 10-second retry backoff after a failed Home Recovery. Dimension mismatches wait for the backoff before starting another Home Recovery; successful trusted-home verification clears it.
- Gradual anchor drift now uses the existing bounded A* pathfinder with 18/12/6-block waypoint fallback, existing door handling and no block breaking. It pauses for GUIs/vehicles, uses a conservative swim fallback in water, and escalates after three consecutive path failures to a non-attributing alert plus verified Home Recovery.
- Sudden teleports remain handled by the last-observed-position detector, so ordinary walking away from the anchor is not mistaken for an instantaneous teleport. Reaching the trusted anchor clears path failures and backoff.
- Not compiled or tested in-game; validate doors, stairs, water, blocked routes, intentional walking, sudden teleports, dimension changes and repeated Home Recovery failures.

- Follow-up correctness adjustment: a dimension mismatch is treated as the trigger for recovery, not counted as a failed recovery cycle. The backoff is applied only after an actual failed Home Recovery. When a saved home is verified, its observed XYZ and dimension become the new trusted Host anchor and the retry backoff is cleared, preventing immediate re-triggering against the stale pre-teleport anchor.


### Shared /home cooldown quorum query (implementation added; uncompiled)

- Relay v2 Hosts now snapshot the unique online Host-room identities registered under the same server scope and issue an encrypted cooldown-state query when peers become available (at most once per minute).
- Each receiving Host validates the sender's server scope and per-server cache fingerprint, then returns its current unexpired observed cooldown (or an explicit no-data vote) only to the requesting Host room over the existing end-to-end encrypted bus.
- The requester accepts at most one report per expected Relay room, validates freshness, query ID, target room, server scope, server fingerprint and bounded expiry, then waits for the bounded collection window. A strict majority of the snapshotted unique online Host rooms must report an unexpired positive cooldown before it can update the local cache. Exact expiry timestamps are not compared: Hosts can receive the same server rejection at different times, so the latest expiry among positive confirmations is retained.
- No quorum means no remote cache update. Existing locally observed server rejections remain authoritative for that Host; this gossip step only synchronizes cached observations. Reports contain no coordinates, player names, passwords or raw server addresses. They are encrypted per recipient and are not persisted by Relay.
- This implements the join-time / periodic peer query, majority validation, and a fresh quorum round after an explicit server rejection during Home Recovery. The retry waits for the bounded report window; a majority can extend the deadline, while missing quorum falls back to the locally observed server cooldown rather than looping or bypassing the server. Not compiled or tested against live Render; test duplicate rooms, missing peers, stale/replayed reports, server-scope changes and Hosts that have observed the same cooldown at different times.
- A server-fingerprint change cancels any in-flight quorum and resets the query timer, so a newly joined Minecraft server is queried immediately rather than inheriting the previous server's 60-second polling delay.
- When a Host receives a fresh explicit server cooldown rejection during Home Recovery, it restarts the quorum round immediately after caching and broadcasting that server-observed expiry. Home Recovery waits for the short peer-collection window before retrying; a successful majority can extend the retry deadline to the latest expiry among positive confirmations. If no quorum arrives, the locally observed server cooldown plus its one-second safety margin remains authoritative and recovery proceeds without waiting indefinitely.


### Post-Pull Healing server-suggested Creative probing (implementation added; uncompiled)

- When opt-in Creative refill is enabled and no Regeneration II splash potions remain, AFP first requests the server's root command suggestions. It considers only explicitly suggested `gamemode` or `gm` roots, then requests that command's argument suggestions and proceeds only if `creative` is explicitly offered.
- The selected command is still only a candidate: AFP sends it only after the user-enabled refill path is entered, then waits for the actual client gamemode state to change before issuing `/give`. Potion inventory count is checked after the give request, and Survival restoration is verified before any potion is thrown. Failure to receive suggestions, a missing command, a missing `creative` argument, or an unconfirmed mode change safely skips refill.
- Suggestion request IDs share the existing global completion sequence with Home Recovery and Reconnect, preventing TAB response collisions. After an actual Creative mode change is observed, the successful command root is shared to online Hosts in the same Relay server scope as an encrypted, ephemeral hint. A receiving Host still requires its own TAB root and `creative` argument suggestions and independently verifies its own gamemode change before using `/give`. Not compiled or tested against server-specific command completion behavior.


### Squad Status broken-armor persistence (implementation added; uncompiled)

- Client-side armor telemetry now marks a piece as broken only when a previously equipped, damageable armor item disappears at its final durability point. The `Сломана` category persists while the broken slot remains empty, clears when that slot is re-equipped, and expires after three minutes.
- The Host's offline Squad Status view also stops presenting an old `Сломана` report after three minutes without fresh telemetry; the stale armor condition becomes UNKNOWN while the player remains clearly labelled OFFLINE.
- A removed armor stack still found in any player inventory slot is treated as manually unequipped rather than broken. If a final-durability item is manually dropped out of inventory at the exact same moment it disappears, the client cannot distinguish that from a break with certainty. Not compiled or tested in-game; validate all four armor slots, replacement detection, death/rejoin, and telemetry timing.


### Settings per-tab reset controls (implementation added; uncompiled)

- Added a two-step confirmation control to each `/afp settings` tab: Общие, Клиент, Хост, Восст. and Звуки. It restores that tab's documented defaults, persists the changes and recreates the screen so every label/control reflects the reset value.
- Resetting the Client tab re-enables squad telemetry sharing for an authenticated session; resetting Host clears active watchdog failure/backoff state and releases SpyMode sneak input. Existing Relay address reset remains its own explicit control, and reconnect attempts/interval retain their existing dedicated reset.
- Room codes, passwords, saved server identity, trusted coordinates, and other session credentials are intentionally not erased by a settings reset. Not compiled or visually tested at different GUI scales.


### Squad Status live refresh (implementation added; uncompiled)

- The `/afp playersinfo` screen now refreshes while it remains open: Host mode rebuilds the view from current peer telemetry once per second, while Client mode requests an updated snapshot from its authenticated Host once per second.
- The Host schedules `PLAYERSINFO` responses onto the Minecraft client thread before reading world/entity state, avoiding direct world access from the encrypted peer reader thread. Online/offline state, freshness labels, armor condition and locally verifiable pearl state are refreshed together.
- Closing the screen stops periodic requests. Not compiled or tested with multiple clients or high-latency Relay connections.


### Stasis pearl remote observer verification (implementation added; uncompiled)

- When the Host cannot load the client's reported stasis chunk or the candidate pearl chunk, it can ask online Relay v2 Hosts registered to the same Minecraft server scope for an observer with those chunks loaded. The discovery request exposes dimension, chunk indices and chamber Y-level only, not full XYZ. A responder is considered suitable only when it has the required chunk(s) loaded and is within a conservative 4-block radius of the approximate chamber center (the actual chamber may be up to 11.4 blocks from its chunk center).
- An available observer is selected from the authenticated same-scope Host rooms. Only then does the requester send the exact stasis block and candidate pearl coordinates, encrypted end-to-end to that one observer. The observer checks the actual stasis block, bubble-column context and exact pearl entity/owner; READY requires a bubble column adjacent to the candidate, while EMPTY requires a bubble column in the stasis column. For EMPTY, the observer scans the chamber only when within 16 blocks (so entity tracking is plausible) and preserves UNKNOWN when any pearl owner cannot be resolved. Local EMPTY verification uses the same bubble-context and 16-block proximity guards.
- The response contains only READY/EMPTY/UNKNOWN and is accepted only from the selected observer, for the matching query, current server scope/fingerprint, dimension, peer identity, stasis point and unchanged client pearl report. Queries and remote results expire quickly; requests are throttled per player and globally to stay within Relay event limits. Stale, duplicate, wrong-server, wrong-dimension and mismatched-peer replies are ignored.
- Exact coordinates are not sent to Relay as plaintext or broadcast to unrelated server scopes. The observer bus is ephemeral and bounded; no remote result is trusted without the observer's own world/entity check. Not compiled or tested with multiple Hosts; validate chunk visibility, negative chunk coordinates, disconnects, and moving pearl candidates.
- Repeated client telemetry frames do not discard a still-valid observer result when the status, dimension, server fingerprint and stasis point remain unchanged; READY candidate movement is tolerated only within a two-block squared-distance window, matching the response freshness check.


### Post-Pull Healing safe approach (implementation added; uncompiled)

- When the rescued player is outside splash range or blocked from a clear throw line, the Host uses the existing bounded A* pathfinder to approach. It tries progressively shorter 18/12/6-block waypoints, uses existing door handling, replans when the target moves or progress stalls, and requires a clear block line to the player's eye position before throwing.
- The approach never breaks blocks, never swaps inventory while navigating, and never throws through an obstruction. It releases movement keys when waiting, reaching a waypoint or finishing. If no safe route/clear throw position is found after bounded retries, healing stops and the Host returns rather than forcing an unsafe throw.
- The overall healing timeout and configured potion/time limits remain in force. Not compiled or tested in-game; validate open/closed doors, water, elevation changes, moving targets, obstacles, SpyMode and movement-key restoration.
- The overall time/throw limit is checked even while a GUI is open. If the limit expires during a container or other screen, healing actions stop immediately and inventory/slot cleanup waits until the player screen is safely available again.


### Reconnect verified selector-route reuse (implementation added; uncompiled)

- Selector route labels are now persisted only after the selected entry restores the trusted server/dimension/location directly, or after Home Recovery successfully restores that trusted location. Failed route attempts do not overwrite the remembered route.
- If a later selector menu has no unique saved server-name/address match, AFP may fall back only to the previously stored route label and only when the menu title matches the previously verified menu. Duplicate labels remain ambiguous and cause no click. This supports proxy menus whose backend server address is hidden without guessing unrelated entries.
- Not compiled or tested against real proxy menus; verify changed menu ordering, duplicate labels, stale old-version route labels and Home Recovery success/failure.

### Source-audit corrections (implementation added; uncompiled)

- Lobby selector recovery now releases its menu lock when an unmatched menu is closed, marks failed selector items, and continues through other explicitly named selector items after a verified route mismatch. If the server does not offer an exact `/hub` or `/lobby` suggestion, AFP does not guess a command and proceeds to other discovered selectors.
- Remembered lobby menu routes are now scoped to the trusted Minecraft server address, preventing a route learned on one server from being reused as a fallback on another server.
- AFP settings content controls now support mouse-wheel scrolling and reflow their visible positions when the screen is resized; fixed tabs and footer controls remain stationary.
- Location Watchdog no longer announces a suspected attack merely because three A* walking replans failed. That event now falls back to Home Recovery; team escalation is reserved for three independently observed failed Home Recovery cycles. A missing saved-home suggestion failure is included in that failure counter.
- Stasis monitoring now sends a separate encrypted `PEARL_TRAJECTORY` peer frame with candidate position, descent/bubble flags, vertical velocity, stability duration, bounce count and candidate UUID. The Host validates this report alongside the existing pearl status and exact entity/chamber checks. Remote observers are selected using the exact stasis block rather than a chunk-center approximation, return the verified pearl UUID, and the requesting Host compares it with the client's candidate UUID; legacy clients without the optional frame retain the previous status path.
- These are source-level corrections only. Manual Gradle compilation, UI testing at multiple GUI scales, selector-proxy testing, stasis trajectory testing, and multi-Host Relay validation remain required before release acceptance.
