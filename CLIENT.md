# StatsPlugin Client Guide

How to consume the real-time stats stream from a Discord bot (or any other
WebSocket client). The plugin pushes a JSON message every server tick interval
(1 second by default).

---

## Connection

| Setting   | Value                                             |
|-----------|---------------------------------------------------|
| URL       | `ws://<server-ip>:<port>/ws/stats`                |
| Default   | `ws://129.146.6.154:8123/ws/stats`                |
| Auth      | **None** — endpoint is open                       |

The endpoint is unauthenticated: anyone who can reach the host on the configured
port gets a live stats feed. That's fine for a personal/private dashboard, but
anyone scanning the IP can read your server's player list, positions, and
performance. Don't expose this on the public internet unless you accept that.

---

## Wire Protocol

Every frame is a JSON text message with this envelope:

```json
{ "type": "snapshot" | "delta", "data": { ... } }
```

### `type: "snapshot"`

A full state dump. Sent **once** to each client immediately after the WebSocket
handshake succeeds. Treat this as the authoritative baseline — keep it as your
local state object.

### `type: "delta"`

Sent on every subsequent tick. `data` contains **only the fields that changed**
since the previous broadcast.

Merge rules:

- A leaf value replaces the same path in your local state.
- A nested object means "merge recursively" — only sub-fields present in the
  delta are touched; existing sub-fields keep their values.
- A value of `null` means **delete that key** from your local state. This is
  how player disconnects are signalled (the player's UUID-keyed entry is set
  to `null`).

So your client always holds a fully-materialised `state` object and the wire
traffic is dominated by tiny deltas — typically just `timestamp`, the
fast-moving CPU/heap numbers, and any per-player coordinates that changed.

---

## Snapshot Schema

```json
{
  "timestamp": 1747680312345,
  "uptimeMs": 73421,
  "paperVersion": "26.1.2-63-711c5de (MC: 26.1.2)",
  "minecraftVersion": "26.1.2",

  "health": {
    "tps": [20.0, 19.97, 19.98],
    "msptAverage": 12.34,
    "heapUsedBytes": 1234567890,
    "heapCommittedBytes": 2147483648,
    "heapMaxBytes": 4294967296,
    "processCpuLoad": 0.1234,
    "systemCpuLoad": 0.4521,
    "availableProcessors": 4
  },

  "players": {
    "online": 2,
    "max": 20,
    "list": {
      "069a79f4-44e9-4726-a5be-fca90e38aaf5": {
        "name": "Notch",
        "ping": 42,
        "world": "world",
        "x": 123.45,
        "y": 64.0,
        "z": -67.89,
        "yaw": 180.0,
        "pitch": 0.0,
        "health": 20.0,
        "maxHealth": 20.0,
        "food": 20,
        "level": 5,
        "xp": 0.3421,
        "gameMode": "SURVIVAL",
        "op": false
      }
    }
  }
}
```

### Field reference

**Top level**
- `timestamp` (long, ms since epoch) — wall-clock at the moment the snapshot
  was built on the main server thread.
- `uptimeMs` (long) — milliseconds since the plugin enabled (not since the JVM
  started).
- `paperVersion` (string) — the full Paper build descriptor.
- `minecraftVersion` (string) — e.g. `"26.1.2"`.

**`health`**
- `tps` (array of 3 doubles) — TPS averaged over 1m / 5m / 15m. Healthy is
  ~20.0.
- `msptAverage` (double, ms) — average milliseconds per tick. Anything ≥50
  means TPS is dropping below 20.
- `heapUsedBytes`, `heapCommittedBytes`, `heapMaxBytes` (long) — JVM heap, in
  bytes.
- `processCpuLoad`, `systemCpuLoad` (double, 0.0–1.0 or -1.0 if unavailable) —
  CPU usage for the server JVM and the whole machine respectively.
- `availableProcessors` (int) — `Runtime.availableProcessors()`.

**`players`**
- `online` (int), `max` (int).
- `list` — object keyed by **player UUID** (not name). Each entry:
  - `name` (string), `ping` (int, ms), `world` (string).
  - `x`, `y`, `z` (double, blocks).
  - `yaw`, `pitch` (double, degrees).
  - `health`, `maxHealth` (double, hearts × 2).
  - `food` (int, 0–20), `level` (int), `xp` (double, 0.0–1.0 — progress to
    next level).
  - `gameMode` (string: `"SURVIVAL" | "CREATIVE" | "ADVENTURE" | "SPECTATOR"`).
  - `op` (bool).

---

## Example: applying a delta

Snapshot (initial):

```json
{ "type": "snapshot", "data": {
  "health": { "tps": [20.0, 20.0, 20.0], "msptAverage": 8.5, ... },
  "players": { "online": 1, "list": {
    "uuid-A": { "name": "Alice", "x": 0, "y": 64, "z": 0, ... }
  }}
}}
```

A few ticks later — Alice moved one block on X, and Bob joined:

```json
{ "type": "delta", "data": {
  "timestamp": 1747680313456,
  "health": { "msptAverage": 9.1 },
  "players": {
    "online": 2,
    "list": {
      "uuid-A": { "x": 1.0 },
      "uuid-B": { "name": "Bob", "x": 5, "y": 64, "z": 5, ... }
    }
  }
}}
```

A tick after that — Bob disconnected:

```json
{ "type": "delta", "data": {
  "timestamp": 1747680314567,
  "players": { "online": 1, "list": { "uuid-B": null } }
}}
```

---

## Discord bot — Python (`discord.py` + `websockets`)

```python
import asyncio
import json
import os

import discord
import websockets

WS_URL   = "ws://129.146.6.154:8123/ws/stats"
DISCORD_TOKEN = os.environ["DISCORD_TOKEN"]
STATUS_CHANNEL_ID = 123456789012345678  # your channel

intents = discord.Intents.default()
client = discord.Client(intents=intents)

state = {}  # current full server state, kept in sync via deltas

def merge(dst: dict, src: dict) -> None:
    """Apply a delta `src` into `dst` (null means delete)."""
    for k, v in src.items():
        if v is None:
            dst.pop(k, None)
        elif isinstance(v, dict) and isinstance(dst.get(k), dict):
            merge(dst[k], v)
        else:
            dst[k] = v

async def stats_loop():
    while True:
        try:
            async with websockets.connect(WS_URL) as ws:
                async for raw in ws:
                    msg = json.loads(raw)
                    if msg["type"] == "snapshot":
                        state.clear()
                        state.update(msg["data"])
                    else:  # "delta"
                        merge(state, msg["data"])
                    # Now `state` is fresh — do whatever you want with it.
        except Exception as e:
            print(f"stats socket disconnected: {e}; retrying in 5s")
            await asyncio.sleep(5)

@client.event
async def on_ready():
    client.loop.create_task(stats_loop())

@client.event
async def on_message(message):
    if message.content.startswith("!stats"):
        if not state:
            await message.channel.send("Server stats not received yet.")
            return
        tps = state["health"]["tps"][0]
        online = state["players"]["online"]
        max_p = state["players"]["max"]
        await message.channel.send(
            f"TPS: {tps:.2f} | Players: {online}/{max_p}"
        )

client.run(DISCORD_TOKEN)
```

The `state` dict is always up to date — the WebSocket loop runs forever in the
background. Your slash commands / on_message handlers just read from `state`
and answer instantly without polling the Minecraft server.

---

## Discord bot — Node.js (`discord.js` + `ws`)

```javascript
import { Client, GatewayIntentBits } from "discord.js";
import WebSocket from "ws";

const WS_URL = "ws://129.146.6.154:8123/ws/stats";

let state = {};

function merge(dst, src) {
  for (const [k, v] of Object.entries(src)) {
    if (v === null) {
      delete dst[k];
    } else if (typeof v === "object" && !Array.isArray(v) && typeof dst[k] === "object" && dst[k] !== null) {
      merge(dst[k], v);
    } else {
      dst[k] = v;
    }
  }
}

function connectStats() {
  const ws = new WebSocket(WS_URL);

  ws.on("message", buf => {
    const msg = JSON.parse(buf.toString());
    if (msg.type === "snapshot") state = msg.data;
    else merge(state, msg.data);
  });

  ws.on("close", () => setTimeout(connectStats, 5000));
  ws.on("error", err => console.error("stats socket error:", err.message));
}

const client = new Client({ intents: [GatewayIntentBits.Guilds, GatewayIntentBits.GuildMessages, GatewayIntentBits.MessageContent] });
client.once("ready", () => { connectStats(); });
client.on("messageCreate", msg => {
  if (msg.content === "!stats" && state.health) {
    msg.channel.send(`TPS ${state.health.tps[0].toFixed(2)} | Players ${state.players.online}/${state.players.max}`);
  }
});
client.login(process.env.DISCORD_TOKEN);
```

---

## Ideas

- **Live presence channel** — update a `#server-status` channel topic every
  30s with player count and TPS.
- **Performance alerts** — fire a webhook when `health.msptAverage` exceeds
  some threshold (e.g. 100 ms) for N consecutive deltas.
- **Player join/leave feed** — diff `players.list` keys against the previous
  delta; a new key is a join, a `null` value is a leave. Post to a feed
  channel.
- **Embed leaderboard** — keep a rolling map of UUID → max level / time
  online and post the top-N as an embed.

---

## Testing the endpoint without a bot

`wscat` is the quickest way to confirm the stream is healthy:

```bash
npm i -g wscat
wscat -c ws://129.146.6.154:8123/ws/stats
```

You should see one big `{"type":"snapshot",...}` line immediately, then small
`{"type":"delta",...}` lines once per second.
