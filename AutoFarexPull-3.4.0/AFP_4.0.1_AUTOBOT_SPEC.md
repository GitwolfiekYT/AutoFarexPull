# AutoFarexPull 4.0.1 — AutoBot Specification

Status: implementation plan for the `feature/afp-4.0.1-autobot` branch. A feature is not accepted until the maintainer completes a manual Gradle build and in-game tests.

## Implementation progress — implementation pass completed, validation pending

The branch now includes:
- Host-owned recording, persistent local skill library, metadata catalog sync, and subscription validation.
- An in-game `/afp autobot` screen with Host library controls and Client catalog/subscription controls.
- Client-side per-skill keyboard bindings stored locally and restored from config; bindings are polled locally rather than dynamically registered after Minecraft's key registry is initialized.
- Authenticated Client trigger frames; Host accepts a run only from a peer subscribed to that skill.
- Host-side sequential playback with a single-run lock, GUI/menu slot handling, and explicit BUSY responses.
- A MODEL BUSY phase that pauses competing AFP tick automations during recording, playback, and return.
- Return to the preserved Host anchor after playback: pathfinder for a nearby anchor, Home Recovery for farther/different-dimension returns. Playback is rejected if the Host has no trusted anchor.

Validation still required:
- Compile with the project's Gradle wrapper.
- Test Host recording and playback on a real server, including menu clicks and any chat commands used in a skill.
- Test Client subscription, custom key assignment, trigger authorization, LAN, and Relay.
- Test Home Recovery and pathfinder return behavior in the actual server environment.
- Test explicit Host stop during recording/playback/return and verify all synthetic keys are released.
- Confirm return timeout cleanup when the Minecraft world/connection remains unavailable.

Do not mark AutoBot released until build and in-game acceptance tests pass. The recorder captures movement/input, look, hotbar selection, handled-screen clicks, and a restricted whitelist of navigation commands (home/homes/warp/spawn/island/is). Authentication and arbitrary chat commands are intentionally not recorded.

## Product behavior

AutoBot is a Host-owned library of recorded action sequences. A Client never executes the sequence locally and never edits the Host's original skill. A Client subscribes to a skill and uses a locally assigned keybind to request its execution. The Host performs the recorded sequence on its own Minecraft instance.

## Host workflow

1. `/afp autobot` opens the AutoBot screen.
2. The screen identifies the active AFP role. Recording controls are available only while Host Mode is active.
3. Host selects **Record skill**. AFP enters `MODEL BUSY` and temporarily suspends competing AFP automation, including Location Watchdog/Home Recovery, HUB recovery/replay, Doctor preparation/healing, rescue navigation, SpyMode forced sneak, and automatic camera/input corrections.
4. The recorder captures reproducible gameplay actions: movement/input frames, view angles, selected hotbar slot/held-item identity, and supported handled-screen interactions.
5. Host selects **Stop recording**, names the skill, and saves it. The skill is added to the Host library.
6. Host can inspect and delete skills. Only Host can change the original library.

## Client workflow

1. `/afp autobot` opens the same AutoBot screen in Client mode.
2. The Client receives the skill catalog from its currently authenticated Host.
3. Client subscribes to individual skills and assigns a local keybind to each subscription.
4. Pressing a bound key sends an authenticated skill-ID request to Host. The Client does not receive or execute the action sequence.
5. Host validates the request against its own library and executes the matching sequence locally.

## Execution and recovery

- Host executes one skill at a time. While recording or executing, Host reports `BUSY` and competing automation must not alter movement, view, inventory, or interaction state.
- Repeated requests while a skill is already running must not start a second concurrent sequence.
- On completion or failure, all synthetic key states must be released.
- Host compares its position with the saved Host anchor. If it is within five blocks, AFP attempts a safe walk back using the existing pathfinder. If it is farther away, or safe walking cannot complete, AFP uses the last verified Home Recovery path. The original Host anchor must not be overwritten by the skill's temporary location.
- Host returns to `READY` only after recovery finishes or a bounded recovery failure is reported.

## Persistence and transport

- Host skill definitions and action sequences are stored locally under the Minecraft config directory in a dedicated AutoBot file, independently of the session settings. They survive `/afp stop`, game restarts, and reconnects. Host can explicitly delete them.
- Client subscriptions and keybind assignments are stored locally and are independent of Host data.
- The existing authenticated Host–Client peer channel carries catalog metadata and skill-ID trigger requests. The action sequence remains on Host and is not transferred to Clients.
- LAN and Relay use the same application-level peer frames. The existing Relay forwards opaque authenticated Host–Client payloads, so this feature does not currently require a Relay server, Supabase schema, Render environment-variable, or Render configuration change.
- New peer frames must be backward-compatible: old clients ignore unknown Host frames and old Hosts simply do not expose AutoBot catalog data.

## Safety and acceptance checks

- Recording is Host-only and requires a live player/world.
- Skill IDs are generated by AFP; Clients cannot submit arbitrary action data.
- Host accepts a trigger only from an authenticated connected peer and only for a skill in its own library.
- Validate payload lengths, action counts, numeric values, and skill IDs when loading or receiving data.
- Disconnects, world unloads, manual stop, and execution timeouts must release all synthetic keys and leave AFP in a recoverable state.
- Test LAN and Relay, multiple clients, simultaneous trigger requests, persistence across restart, deletion/catalog refresh, GUI interactions, blocked paths, dimension mismatch, and recovery fallback.
- Do not mark AutoBot complete until the maintainer confirms the manual build and in-game tests.
