# StatsPlugin

## DISCLAIMER: This project was vibe coded.

A PaperMC plugin that exposes real-time server stats (TPS, MSPT, heap, CPU,
online players with position/health/ping/etc.) over a WebSocket. Built on
embedded Spring Boot + Jetty, packaged as a single shaded jar.

Updates are pushed every server tick interval (1 second by default). New
clients receive a full snapshot on connect; every subsequent message is a
delta containing only fields that actually changed, so a busy server with
ten idle clients pushes only a few hundred bytes per second.

---

## Features

- WebSocket endpoint at `/ws/stats` — push-based, no polling required.
- Snapshot-then-delta protocol: clients hold a local mirror of server state,
  bandwidth scales with churn, not with client count.
- Server health: TPS (1m/5m/15m), MSPT, JVM heap (used / committed / max),
  process & system CPU load, available cores, plugin uptime, Paper version.
- Players: online count, max slots, and per-player UUID-keyed map with name,
  ping, world, coords, yaw/pitch, health, max health, food, level, XP,
  gamemode, op flag.
- `/statsplugin` (`/statsp`, `/spstats`) command registered via Paper's
  Brigadier `LifecycleEventManager` — prints Spring/Jetty status, active
  client count, and live stats in chat.
- Optional HTTP Basic auth on the WebSocket handshake.
- Configurable bind address, port, push interval, and auth credentials.

---

## Requirements

- **PaperMC** 26.1.2+ (older versions of the Bukkit command system are not
  supported — this plugin registers commands via Brigadier).
- **Java 25+** on the server. The Paper API for 26.1.2 requires Java 25.
- A TCP port for the WebSocket. Default is `8123`. Make sure it's open in
  *both* your cloud provider's security rules and the host firewall.

---

## Building from source

```bash
git clone https://github.com/sstadi1357/stats-plugin.git
cd stats-plugin
./gradlew :plugin:shadowJar
```

The shaded jar lands at `plugin/build/libs/stats-plugin.jar` (~21 MB —
includes Spring Boot, Jetty, and Jackson).

The build uses the Gradle wrapper, so you don't need to install Gradle
manually; it just needs JDK 25 on your PATH.

---

## Installing

1. Copy `plugin/build/libs/stats-plugin.jar` into your Paper server's
   `plugins/` directory.
2. Start the server once so it generates `plugins/StatsPlugin/config.yml`.
3. Stop the server, edit the config (see below), start it back up.
4. Open the configured TCP port in your cloud security list and host firewall.

A `deploy.bat.example` is included for pushing the jar over `scp` from a
Windows dev machine — copy it to `deploy.bat`, edit the SSH key path and
remote target, then run it after each `./gradlew shadowJar`.

---

## Configuration

`plugins/StatsPlugin/config.yml`:

```yaml
server:
  host: 0.0.0.0           # bind address; 127.0.0.1 = localhost only
  port: 8123              # TCP port the WebSocket listens on

auth:
  enabled: false          # set true to require Basic auth on the handshake
  username: admin
  password: change-me-please

push-interval-ticks: 20   # 20 ticks = 1 second
```

| Key                   | Default          | Notes                                              |
|-----------------------|------------------|----------------------------------------------------|
| `server.host`         | `0.0.0.0`        | Use `127.0.0.1` to expose only on localhost.       |
| `server.port`         | `8123`           | TCP. Must be open in cloud firewall + host firewall. |
| `auth.enabled`        | `false`          | See note below — browsers can't send WS auth headers. |
| `auth.username`       | `admin`          | Only used when `auth.enabled: true`.               |
| `auth.password`       | `change-me-please` | **Change this** before enabling auth.            |
| `push-interval-ticks` | `20`             | 20 = 1s. Set to `10` for 2 Hz, `40` for 0.5 Hz.    |

### A note on auth

The browser WebSocket API has no way to send custom headers, so HTTP Basic
auth cannot be used directly from a browser-based dashboard. Options:

- Private / LAN dashboard - leave `auth.enabled: false`.
- Public dashboard - put a small backend in front (e.g. a Cloudflare
  Worker or a 30-line Node proxy) that holds the credentials and exposes a
  filtered WebSocket to browsers.
- Non-browser clients (Discord bots, scripts, `wscat`) - enable auth and
  send `Authorization: Basic base64(user:pass)` on the upgrade.

---

## Accessing the stats

### Quick smoke test

```bash
npm i -g wscat
wscat -c ws://<host>:<port>/ws/stats
# with auth: -H "Authorization: Basic $(printf user:pass | base64)"
```

You'll see one big `{"type":"snapshot",...}` line immediately, then small
`{"type":"delta",...}` lines once per second.

### Wire protocol

Every frame is a JSON text message with this envelope:

```json
{ "type": "snapshot" | "delta", "data": { ... } }
```

- `snapshot` — full state, sent once when a client connects. Use it as the
  authoritative baseline.
- `delta` — sent on every subsequent tick; `data` contains only the fields
  that changed since the previous broadcast. A value of `null` means
  *delete that key* (this is how player disconnects are signalled — the
  player's UUID-keyed entry becomes `null`).

To merge a delta into your local state: walk the object; for each key, if
the value is `null`, delete the key; if it's an object and the destination
is also an object, recurse; otherwise replace.

Full payload schema, examples, and worked merge cases are in
[CLIENT.md](CLIENT.md), including ready-to-run Python and Node.js client
templates.

### Building a frontend

The endpoint is just a WebSocket emitting JSON, so any frontend stack works.
The recommended approach for a browser dashboard:

1. Open a `WebSocket` to `ws://<host>:<port>/ws/stats`.
2. Keep a `state` object in memory. On `snapshot`, replace it; on `delta`,
   merge.
3. Render from `state` — your UI updates roughly once per second.

A minimal browser-side merge function:

```js
function merge(dst, src) {
  for (const [k, v] of Object.entries(src)) {
    if (v === null) {
      delete dst[k];
    } else if (typeof v === "object" && !Array.isArray(v)
               && typeof dst[k] === "object" && dst[k] !== null) {
      merge(dst[k], v);
    } else {
      dst[k] = v;
    }
  }
}
```

Browser caveats:
- A page served over `https://` can't connect to `ws://` (mixed content). To
  serve the dashboard over HTTPS, put a TLS terminator (Caddy, nginx, OCI
  load balancer) in front of the plugin and have the dashboard connect to
  `wss://`.
- Browsers can't send `Authorization` headers on WS handshakes; either
  disable auth or proxy through a backend that adds the header.

See [CLIENT.md](CLIENT.md) for the full schema and worked examples.

### In-game

`/statsplugin` (aliases: `/statsp`, `/spstats`) prints the current Spring
state, the WebSocket URL, active client count, TPS, MSPT, and player count
in chat. Requires the `statsplugin.use` permission (op by default).

---

## In-game command

| Command       | Aliases             | What it does                                       |
|---------------|---------------------|----------------------------------------------------|
| `/statsplugin`| `/statsp`, `/spstats` | Prints plugin health summary (Spring state, WS endpoint, sessions, TPS, MSPT, player count). |

---

## Project layout

```
.
├── plugin/                     # Gradle module — the Paper plugin source
│   ├── build.gradle            # Spring Boot + Jetty deps, shaded jar setup
│   └── src/main/
│       ├── java/org/example/statsplugin/    # Plugin source
│       └── resources/{plugin.yml, config.yml}
├── CLIENT.md                   # WebSocket protocol + schema + client examples
├── README.md                   # This file
└── deploy.bat.example          # Optional Windows scp deploy script template
```

---

## Troubleshooting

- **`/statsplugin` does nothing** — Paper 26.x dropped legacy command
  registration. Make sure you're running this build, not an older one;
  commands here are registered through Paper's Brigadier
  `LifecycleEventManager`.
- **WebSocket "connection failed" from browser** — check, in order:
  1. `Test-NetConnection -ComputerName <host> -Port <port>` from your
     machine; `TcpTestSucceeded: True` is required.
  2. `ss -tlnp | grep :<port>` on the server — should show a Java listener.
     If empty, the plugin isn't bound there; check
     `plugins/StatsPlugin/config.yml` and `logs/latest.log`.
  3. Host firewall (`sudo firewall-cmd --list-ports`).
  4. Cloud provider's security list / NSG.
  5. Page is served over `https://` but connecting to `ws://` (mixed content) —
     either use `http://` for the page or put TLS in front of the plugin.
- **Spring fails to start** — check `logs/latest.log` for stack traces. The
  port may already be in use by another plugin (dynmap defaults to 8123,
  bluemap to 8100, etc.).
- **Plugin loads but no data on the socket** — confirm `/statsplugin` shows
  `Spring context: running`. If it says `booting...` for more than ~30s,
  the boot thread is stuck; check the log.

---

## License

MIT (or whatever you publish under — add a `LICENSE` file).
