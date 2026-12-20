# AutoFarexPull 4.0.0 — Relay v2

> **Release status:** 4.0.0 is still under development. Do not switch the production Render service to this branch until the mod and Relay candidate have passed build and in-game validation. Relay v2 preserves the 3.8.x protocol for backward compatibility.

## Deployment

Render service:
- Branch: `feature/afp-4.0.0-tactical-survival`
- Root Directory: `AutoFarexPull-3.4.0/render-relay`
- Build Command: `npm install`
- Start Command: `npm start`
- Runtime: Node.js 20+

Keep the existing environment variables:
- `SUPABASE_URL`
- `SUPABASE_SECRET_KEY`

The existing `afp_rooms` Supabase table remains compatible. Relay v2 does not require a database migration.

## Backward compatibility

Relay v2 deliberately preserves the v1 WebSocket contract:
- `/relay?role=host...`
- `/relay?role=client&room=...`
- `/relay?role=discover`
- `READY|...`, `PING` / `PONG`, `JOIN|...`, `LEAVE|...`, `DATA|...`, `C|...`, `H|...`, `STATUS|...`
- Existing LAN and room discovery endpoints.

Clients that do not send a `protocol` query parameter are treated as protocol v1. Relay accepts both protocol v1 and v2. Existing 3.8.x room sessions continue to connect without a client update. Older protocol-v2 clients that send the former `SCOPE|<sha256>` form still retain normal room transport, but do not register an E2E bus key and therefore do not participate in cross-Host bus events until updated.

## v2 additions

- `GET /protocol` reports relay version, supported protocol versions, compatibility flags and capabilities.
- `GET /health` includes the relay/protocol version while retaining its existing fields.
- WebSocket heartbeat timeout closes dead connections after 20 seconds without a PONG.
- Host-only `SCOPE|<sha256>|<base64-x25519-public-key>` registers an opaque server-scope identifier and an ephemeral E2E public key. `SCOPE|CLEAR` removes the Host from its previous scope.
- Relay exchanges public keys only among online Hosts in the same scope using `KEY_IN|<room>|<public-key>` and `KEY_OUT|<room>`.
- Host-to-Host events use targeted `BUS|<event-id>|<target-room>|<base64-ciphertext>` messages. Relay forwards only to the named online Host in the sender's current scope as `BUS_IN|<origin-room>|<event-id>|<base64-ciphertext>`.
- AFP derives a per-peer key with X25519 and encrypts/authenticates each event with AES-256-GCM. The event ID, sender room, recipient room and server-scope hash are authenticated as additional data.
- The bus is ephemeral: public keys exist only in memory, and no payload, event ID, coordinates, cooldown values, or telemetry are written to Supabase or disk.
- The bus is rate-limited per originating Host event, capped at 64 recipients per event, and capped at 4 KiB per encrypted event. Legacy protocol-v1 clients continue to use the unchanged room transport and do not participate in the Host bus.

The application layer must authenticate/validate event contents before acting on them. Relay treats bus payloads as opaque transport data; it does not interpret player coordinates, home cooldowns, inventory, or panic reports.

The current X25519 public-key exchange relies on the authenticated TLS Relay to associate each ephemeral public key with its authenticated Host room. AES-GCM protects event confidentiality and integrity from passive Relay inspection and in-transit modification; this design does not claim protection against an actively malicious Relay that substitutes public keys. A future pinned/signature-backed Host identity layer would be required to remove that trust assumption.

## Privacy and trust

- Scope IDs should be derived client-side from a canonical server identity and hashed before sending.
- Never send raw server IPs, player XYZ coordinates, pearl coordinates, passwords, or secrets in scope metadata.
- Event payloads containing sensitive game state must be encrypted and authenticated by AFP before using the bus.
- Do not treat a single Host's report as authoritative for shared cooldown data; the AFP application layer performs quorum validation.
- Relay v2 does not make server-side anti-cheat or reconnect automation decisions.

## Compatibility note

Deploying Relay v2 before updating every mod client is safe for the legacy v1 room/discovery flow. New v2-only bus features become active only when the corresponding AFP 4.x client code is deployed.
