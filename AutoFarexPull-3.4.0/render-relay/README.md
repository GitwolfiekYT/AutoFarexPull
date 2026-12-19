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

Clients that do not send a `protocol` query parameter are treated as protocol v1. Relay accepts both protocol v1 and v2. Existing 3.8.x clients therefore continue to connect without a client update.

## v2 additions

- `GET /protocol` reports relay version, supported protocol versions, compatibility flags and capabilities.
- `GET /health` includes the relay/protocol version while retaining its existing fields.
- WebSocket heartbeat timeout closes dead connections after 20 seconds without a PONG.
- Host-only `SCOPE|<sha256>` registers an opaque server-scope identifier.
- Host-only `BUS|<message-id>|<base64>` forwards an opaque, bounded event to other online Hosts registered to the same scope as `BUS_IN|<origin-room>|<message-id>|<base64>`.
- The bus is ephemeral: no payload, coordinates, cooldown values, or telemetry are written to Supabase or disk.
- The bus is rate-limited per Host and capped at 4 KiB per event.

The application layer must authenticate/validate event contents before acting on them. Relay treats bus payloads as opaque transport data; it does not interpret player coordinates, home cooldowns, inventory, or panic reports.

## Privacy and trust

- Scope IDs should be derived client-side from a canonical server identity and hashed before sending.
- Never send raw server IPs, player XYZ coordinates, pearl coordinates, passwords, or secrets in scope metadata.
- Event payloads containing sensitive game state must be encrypted and authenticated by AFP before using the bus.
- Do not treat a single Host's report as authoritative for shared cooldown data; the AFP application layer performs quorum validation.
- Relay v2 does not make server-side anti-cheat or reconnect automation decisions.

## Compatibility note

Deploying Relay v2 before updating every mod client is safe for the legacy v1 room/discovery flow. New v2-only bus features become active only when the corresponding AFP 4.x client code is deployed.
