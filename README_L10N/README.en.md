# McRemote

**🌐 Languages:** [日本語 (SSOT)](../README.md) | **English**

The server-side plugin for [mc-remote](https://mc-remote.com/) (Minecraft Remote). It runs on a Paper server and applies commands sent from Clients such as Scratch and Python to the Minecraft world.

🏠 **Official Website**: [mc-remote.com](https://mc-remote.com/)

> [!NOTE]
> **🌐 Language Policy**
> This repository maintains its canonical root [README.md](../README.md) in Japanese as the Single Source of Truth (SSOT) for system design, while localized README editions (`README_L10N/README.<locale>.md`) are rolling out anchored on reviewed English. Multi-language contributions in Issues and Pull Requests are always welcome — see our [Language Policy](https://github.com/Naohiro2g/mc-remote-knowledge/blob/main/LANGUAGE_POLICY.md) for details.

---

## What Is mc-remote?

mc-remote is an open-source suite of tools for "learning how to learn" while manipulating a Minecraft world through coding. From Build Code written in Scratch, Python, and other languages, you can place blocks and move players on a Minecraft server.

By using Geyser/Floodgate as helper plugins, both Minecraft App (Java Edition) and Bedrock Edition can join. In addition, ViaVersion / ViaBackwards allow players to connect regardless of Java Edition version.

- Server plugin (McRemote, this repository)
- Clients for each language (Scratch, Python, Java, etc.)
- WireScope for observing traffic over the wire
- Server deployment and operations package (mc-remote-stack)

For getting started, concepts, and the roadmap, visit the official website: <https://mc-remote.com/>

### Role of McRemote

McRemote is a plugin running on a Minecraft server (Paper) and acts as the mc-remote Server that accepts connections from Clients in each language. Build Code on an mc-remote Client sends commands to McRemote over a separate connection from Minecraft itself (a TCP port, default `25575`). McRemote applies those commands to the Minecraft server world and returns the results.

Minecraft Server (Paper)　----------------　Minecraft App (Java Edition, Bedrock Edition)

mc-remote Server (McRemote)　--------　mc-remote Client (Scratch, Python, etc.)

First, you can casually try the Sandbox Server set (Minecraft - Scratch) introduced on the official website before considering installing the plugin on your own server: <https://mc-remote.com/#lan>

---

<a id="self-hosted-quickstart"></a>

## Running on Your Own Server (Quickstart with Python)

This workflow is the same as the [Quickstart in minecraft-remote-api](https://github.com/Naohiro2g/minecraft-remote-api/blob/main/README_L10N/README.en.md#quickstart-up-and-running-in-3-minutes), changing `address` from a Sandbox Server to your own server.

Prerequisite: A Paper server for a supported Minecraft version listed on the McRemote plugin release is running on a PC on your LAN, a rented VPS, or similar.

### Step 1: Place the plugin and start the server

Download the JAR file for the release you want from [Releases](https://github.com/Naohiro2g/McRemote/releases), place it in your server's `plugins/` directory, and start the server.

### Step 2: Connect from the mc-remote Python Client

Set the connection target in your Client code to your own server (port `25575`) and run the code.

### Step 3: Pair the Client

Authentication is enabled by default. When a Client connects, McRemote generates a Pair Code and returns it to the Client. Run the `/mcremote pair NNN-NNN` Pairing Command displayed by the Client as an in-game chat command to authenticate the connection.

If you do not enter it within 2 minutes, the Pair Code expires, so obtain a new code and try again. Once Pairing succeeds, authentication remains valid for 2 hours. When it expires, Pairing is required again.

If using Scratch, proceed to the [Scratch LAN guide](https://mc-remote.com/lan/scratch/).

---

## Recommended Plugins

The [Recommended Plugins page (Japanese)](../docs/recommended-plugins_ja.md) introduces LuckPerms, ViaVersion / ViaBackwards, Geyser / Floodgate, DirectionHUD, WorldEdit, DiscordSRV, and BlueMap.

## Choosing Java for the Server

Use **Eclipse Temurin** as the Java distribution, and we recommend the latest patch of each series. Configure the required Java series per server folder using the latest version of [mise](https://mise.jdx.dev/lang/java.html).

| Paper | Java |
| --- | --- |
| 1.21.11 | Temurin Java 21 |
| 26.3 | Temurin Java 25 |

After installing mise and configuring your shell, run the following in the server folder:

```sh
mise use java@25  # Paper 26.3. In a Paper 1.21.11 folder, use java@21
mise exec -- java -version
mise exec -- java -jar paper.jar nogui
```

`mise.toml` stores `java = "25"` (or `"21"`). Check for patch updates about once a month, and explicitly update and restart during server maintenance when stopped with `mise upgrade java`. Running `mise use` repeatedly may reuse an already-installed version.

For installation, checking with `mise ls java`, Bash completion, and cleaning up existing environments, see the [Java & mise Guide (Japanese)](../docs/java-mise_ja.md).

## Configuration

The configuration file is `plugins/McRemote/config.yml`. It is generated with default values on first startup. If you change configuration values, restart the server to apply them.

- A TCP port (`api_port`, default `25575`) is used for mc-remote communication. **Please pay attention to security when opening the port.**
- The `LuckPerms` plugin is especially recommended for groups or large numbers of players. However, if you use it, you must grant connecting players the `mcr.online` or `mcr.offline` permission, as well as the `mcr.build.range` and `mcr.build.blocks` meta values. **Be careful: if you install it without configuring these, mc-remote will not work.** For details, see [How to Use LuckPerms (Japanese)](../docs/recommended-plugins_ja.md#luckperms).
- `auth.enforcement` defaults to `true`. `false` is a temporary bypass for diagnosing authentication issues or migration testing. Because **connections will be allowed without authentication**, use it only in test environments.
- If the credential store is missing at startup, the plugin automatically creates a new storage area and logs a notice to the server log. In this case, previous tokens become unusable and Pairing is required again. If stored data is corrupted or IDs do not match, authentication stops and the cause is logged.

### Configuration Options

Connection and permissions:

| Option | Default | Meaning |
| --- | --- | --- |
| `api_port` | `25575` | TCP port the Client connects to. Separate from the Minecraft game port |
| `luckperm_permissions.online` | `mcr.online` | LuckPerms permission node allowing building, etc. from a Client while the player is in the game (`online`) |
| `luckperm_permissions.offline` | `mcr.offline` | LuckPerms permission node allowing building, etc. from a Client while the player is not in the game (`offline`) |
| `luckperm_permissions.build.range` | `mcr.build.range` | LuckPerms meta key for reading each player's Build Range |
| `luckperm_permissions.build.blocks` | `mcr.build.blocks` | LuckPerms meta key for reading each player's max blocks per operation |
| `default_build_range` | `1000` | Build Range (blocks) used when LuckPerms is absent, etc. Allows building up to this distance along both X and Z axes from the Build Origin |
| `default_build_blocks` | `32768` | Target blocks per operation when LuckPerms is absent. Explicit values in an existing config, including `0`, are preserved |
| `supported_mc_versions` | Generated from JAR declaration | `hello` uses the supported versions list bundled in the JAR. This setting does not change advertisement. Existing values are preserved, and a startup warning is logged if it differs from the declaration |
| `hud.enabled` | `true` | Displays the coordinate and time HUD in-game |
| `hud.toggle_on_swap` | `true` | Initial value for HUD mode switching via off-hand swap input on join. Can be overridden by the player's own command until logout |

`mcr.build.blocks` is the maximum number of target blocks specified in a single `world.setBlock` / `world.setBlocks` operation. `setBlocks` counts the volume of the inclusive cuboid, including blocks that are already identical.
Effective meta including LuckPerms inheritance and context is read upon connection, and changes take effect on reconnection. When LuckPerms is present, an unset meta means `0` (block editing prohibited). When LuckPerms is absent, `default_build_blocks` from config (distribution default `32768`) is used. A meta value of `0`, a negative value, or an invalid integer also prohibits editing.

Exceeding the limit is rejected with the existing `build_denied` reason without modifying only part of the region.

For example, you can configure limits per group as follows:

```text
/lp group visitor meta set mcr.build.blocks 256
/lp group member meta set mcr.build.blocks 32768
```

This meta does not increase work budgets. The default per-request work limit is `32768`, and the default per-connection per-tick work limit is `4096`. `setBlocks` applies work in chunks that fit within the default tick budget and makes subsequent operations on the same connection wait. Requests with an `id` return `result:null` after the entire operation finishes, and `connection.flush` sent after FAST notifications also waits until completion. If there is no budget at all before starting, requests with an `id` fail with `backpressure` and FAST notifications are deferred. If budget runs out after execution begins, progress is preserved and execution waits.

Because partially completed work remains on mid-operation failure or disconnection, avoid automatic full-operation retries. For explicit authentication bypasses not bound to a token, this player meta is not applied and the existing work budgets apply.

Authentication (`auth`):

| Option | Default | Meaning |
| --- | --- | --- |
| `auth.enforcement` | `true` | Whether to require a token for connections. `false` is strictly for temporary bypasses (see above) |
| `auth.pair_code_ttl_seconds` | `120` | Validity period of a Pair Code (seconds) |
| `auth.session_token_ttl_seconds` | `7200` | Validity period of a session token issued by Pairing (seconds) |
| `auth.max_sessions_per_uuid` | `16` | Number of concurrent connections a single player can hold |
| `auth.credential_store_path` | `credential-store/snapshot.json` | Path for saving credentials. Relative paths are resolved from `plugins/McRemote` |
| `auth.revocation_authority_path` | `credential-revocations` | Path for saving revocation records. Do not nest with the path above |
| `auth.max_long_lived_credentials_per_uuid` | `16` | Maximum number of long-lived credentials per player. Separate from the concurrent connection limit |

Credentials are saved on all OSes using the SQLite JDBC provided by Paper. It uses the DB at `auth.credential_store_path` with `.sqlite` appended (default `credential-store/snapshot.json.sqlite`) and `authority.sqlite` inside a separate directory at `auth.revocation_authority_path` with `-sqlite` appended (default `credential-revocations-sqlite/authority.sqlite`). Legacy JSON files are not read, migrated, deleted, or backed up. When upgrading from the legacy file format, a new authentication domain is created, so you will need to pair again. Existing valid SQLite DBs continue to be used.

Do not place your Minecraft server folder inside cloud-synced folders such as OneDrive.

On Java 25, a warning may appear when loading the SQLite native library. Loading succeeds without extra flags, and passing `java --enable-native-access=ALL-UNNAMED ... -jar paper.jar` suppresses this warning.

Each DB and its `-wal` file form a single recovery unit. Do not copy only a live DB; take consistent backups. When restoring only a snapshot, not rolling back the authority is the condition to prevent revoked tokens from becoming valid again. An explicit reset preserves the old SQLite state inside each DB and creates a new domain.

Runtime limits: Caps on the amount of work and connections the plugin holds at once. These are not protocol constants. Adjust them based on server load.

Connection, receive, and pairing limits are also enforced before authentication. If connection count, rate, input size, wait time, or pending pairs exceed their limits, the TCP connection is closed. No new authentication error or token is returned, and no automatic retry is performed. Connection counts and rates are server-wide values, including connections behind Bridge.

Connection and pairing limits are not configured individually; instead, an internal table is selected from Paper's effective `max-players` at startup. 16 or less selects the 16-player profile, 17–24 selects 24-player, and 25–32 selects 32-player. At 33 or above, the 32-player limits are used and a notice that it is outside the expected range is logged at startup. The player count setting does not guarantee build throughput performance.

The values below are finite provisional values to be calibrated through trial runs.

| Limit | 16 players | 24 players | 32 players |
| --- | ---: | ---: | ---: |
| Total connections (including post-hello) | 64 | 96 | 128 |
| Concurrent pre-hello connections | 32 | 48 | 64 |
| Connection attempts per 1-second accept window | 80 | 112 | 144 |
| `pairBegin` requests per 1-second window | 20 | 28 | 36 |
| `pairPoll` requests per 1-second window | 64 | 96 | 128 |
| Pending pairs | 32 | 48 | 64 |

Regardless of player count, each input line is capped at 64 KiB in UTF-8 (excluding newline), and per-connection input queue storage is capped at 1 MiB. Storage per line is estimated as `40 + 2 × UTF-16 length` bytes. These also apply after `hello`.

Pre-hello input idle timeout is 30 seconds, and the absolute deadline until `hello` succeeds is 180 seconds, which is not extended by continuous input or pairing. If `auth.pair_code_ttl_seconds` is longer than 120 seconds, the absolute deadline is automatically extended to that value + 60 seconds. This timeout is not applied to waiting for input after `hello` succeeds.

The previous 10 individual config keys are removed at startup, and the removed keys and switch to the internal table are logged. After changing Paper's `max-players`, restart the server. The startup log prints the selected profile and effective values, and while running, statistics with changes are logged every 30 seconds.

`rejected` shows counts by reason since the previous summary, `*_peak` shows peak values since startup, and `queue_waits` shows input queue wait counts. Normal disconnects are not counted toward limit rejections, and IPs, UUIDs, tokens, or input payloads are not included in summaries. Remaining stats are also logged on shutdown. When the input queue reaches its count or byte limit, the receiver waits and applies TCP backpressure. Before `hello`, the absolute deadline also applies to this wait.

| Option | Default | Meaning |
| --- | --- | --- |
| `connection.command_queue_capacity` | `1024` | Number of accepted, unexecuted commands queued per connection |
| `connection.response_queue_capacity` | `64` | Number of unsent responses queued per connection. Overflowing this disconnects the Client (never silently dropped) |
| `events.ring_capacity` | `256` | Number of events buffered per connection |
| `events.ring_bytes` | `262144` | Maximum total bytes of buffered events |
| `events.poll_default` | `64` | Number of events returned when `events.poll` does not specify a count |
| `events.poll_limit` | `64` | Maximum number of events `events.poll` returns at once. Larger Client requests are clamped to this value |
| `entities.handle_capacity` | `256` | Number of entity handles that can be issued per connection |
| `entities.nearby_max_radius` | `64` | Maximum radius (blocks) specifiable in `world.getNearbyEntities`. Can be lowered, but cannot be raised above 64 |
| `entities.nearby_max_entities` | `64` | Maximum number of entities returned at once by `world.getNearbyEntities`. Can be lowered, but cannot be raised above 64 |
| `particles.max_count` | `1000` | Maximum particle count per `spawnParticle` call |
| `work.per_request` | `32768` | Maximum work units per command. Per-connection, per-player, and global tick budgets are also enforced separately |
| `work.per_session_tick` | `4096` | Maximum work units per connection per tick |
| `work.per_player_tick` | `8192` | Maximum work units per player per tick |
| `work.global_per_tick` | `32768` | Maximum work units across the entire server per tick |
| `sound.per_connection_per_tick` | `16` | Number of sounds playable per connection per tick (`world.playSound`, `world.playBlockSound`). Exceeding returns `backpressure` |
| `sound.global_per_tick` | `64` | Number of sounds playable across the entire server per tick |
| `lightning.connection_cooldown_ticks` | `20` | Minimum interval (ticks) between consecutive lightning strikes from the same connection |
| `lightning.player_cooldown_ticks` | `20` | Minimum interval (ticks) between consecutive lightning strikes for the same player |
| `lightning.global_per_tick` | `2` | Number of lightning strikes across the entire server per tick |
| `lightning.rolling_window_ticks` | `20` | Window period (ticks) used to count the limit below |
| `lightning.global_per_window` | `8` | Number of lightning strikes across the entire server within the window above |

Any `work.per_request` value specified in an existing `config.yml` is preserved. To use the default value `32768`, this key must either be unset or updated to `32768`.

If `b5:` / `b7:` entries remain in an older `config.yml`, **McRemote logs an error and stops the entire Paper server**. Automatic migration or legacy key aliasing is not performed. When updating from b7 or earlier, see [Migrating from Legacy b5/b7 Config](#migrating-from-legacy-b5b7-config).

## Coordinate & Time HUD

When you join the game, a boss bar at the top of the screen displays the following line:

```text
Absolute X Y Z / Relative X Y Z / #Direction# / tick / hh:mm
```

| Field | Feet | Target |
| --- | --- | --- |
| Absolute coordinates | `#e6c78a` | `#e6a117` |
| Relative coordinates | `#e68ac7` | `#e617a1` |
| Direction text | Hue matching gaze direction | Hue matching gaze direction |
| `#` around direction | Hue matching gaze direction | Hue matching gaze direction |
| tick | `#2bd9bc` | `#2bd9bc` |
| Clock | `#2bd92b` | `#2bd92b` |
| Separator ` / ` | `#999999` | `#999999` |

Text colors are loaded from `hud.colors` on server startup. Below are the distribution defaults. Missing fields in an existing config are filled in at startup. You can customize them by editing `colors:` under `hud:`.

```yaml
hud:
  colors:
    relative_target: {h: 320, s: 90, b: 90}
    relative_legs: {h: 320, s: 40, b: 90}
    absolute_target: {h: 40, s: 90, b: 90}
    absolute_legs: {h: 40, s: 40, b: 90}
    direction_mark: {s: 75, b: 100}
    direction: {s: 40, b: 90}
    tick: {h: 170, s: 80, b: 85}
    time: {h: 120, s: 80, b: 85}
    separator: {h: 0, s: 0, b: 60}
```

The coordinate hues are 40 degrees for absolute and 320 degrees for relative. Target uses 90% saturation and legs use 40%, highlighting the targeted block in a vivid color. Explicit colors in an existing config are preserved.

`h` is hue `0–360` degrees (360 equals 0), `s` is saturation `0–100%`, and `b` is brightness `0–100%`. Decimals are allowed. `absolute` / `relative` stand for absolute / relative, and `target` / `legs` stand for targeted block / feet. `tick` and the `time` clock can be configured independently. `separator` applies to all four ` / ` delimiters.

Direction wraps `#` around the compass direction, such as `#北#` / `#NE#`. Only `#` is bolded, while the direction letters themselves are normal weight in both Japanese and English. There are 8 compass directions, and the color of both the direction letters and `#` varies continuously with horizontal gaze direction: North is H=0 (red), East is 90 (yellow-green), South is 180 (cyan), and West is 270 (purple). Saturation and brightness can be tuned independently via `direction` for the direction letters and `direction_mark` for the surrounding `#`. Since H is always derived from gaze direction, only S/B are configured. Colors also update every 10 ticks.

For example, `direction: {s: 20, b: 100}` gives pale near-white letters, while `direction_mark: {s: 100, b: 100}` keeps the symbols vivid. Even the pale letters retain a slight tint whose hue shifts with direction. Any existing `direction` value carries over to the letters, and missing `direction_mark` is filled with the independent default `S=75/B=100`.

Omitted fields fall back to defaults. If a non-numeric or out-of-range value is found, the startup log reports the option name and resets that entire color entry to its default. Restart the server to apply color changes.

Feet coordinates are the block coordinates containing your feet, not the floor block you are standing on. Target raycasts up to 16 blocks ahead using block collision shapes and shows the hit block itself. Liquids themselves and entities are ignored.

Relative coordinates subtract the Build Origin of your active connection on all three X/Y/Z axes. If there is no connection or origin, or if the origin is in a different world, `[ - - - ]` is shown. When no block is targeted, the absolute section shows `[-]`; the relative section also shows `[-]` if an origin is valid, or `[ - - - ]` if no origin is usable. Previously targeted blocks are not kept.

With multiple connections, the first accepted active connection is used initially, and when the selected connection closes, display shifts to the next remaining active connection. Changes to the Build Origin are also reflected in the HUD.

Direction shows horizontal gaze across 8 compass points: `北・北東・東…` when the Minecraft App locale is Japanese, and `N・NE・E…` otherwise. Updates run every 10 ticks (normally ~0.5s). The ones digit of the tick count is zeroed to compute the 24-hour clock `hh:mm` (`0` tick is `06:00`, `6000` ticks is `12:00`).

`/mcr` can be used as a short alias for `/mcremote`.

| In-game Command | Action |
| --- | --- |
| `/mcr hud off` / `on` | Hide / show your HUD |
| `/mcr hud toggle` | Toggle between feet and targeted block coordinates |
| `/mcr hud legs` / `target` | Switch directly to feet / targeted block coordinates |
| `/mcr hud toggle-on-swap on` / `off` | Map your off-hand swap input to HUD toggle / restore normal swap |
| `/mcr hud status` | Check visibility, target mode, and `toggle-on-swap` state (`on`/`off`) |

`toggle` does not toggle HUD visibility `on`/`off`; it switches between feet and target mode.

After execution, it displays status values in lowercase `on`/`off` matching the command input, such as `HUD: on / feet / toggle-on-swap: on`.

The default off-hand swap key is `F`. By default, while your HUD is visible, swapping is cancelled and toggles between feet and target instead. `Shift` is not used. Running `/mcr hud toggle-on-swap off` or hiding the HUD restores normal swapping. Inputs already cancelled by another plugin are ignored. Players can also rebind swap to another key in their Minecraft App.

`hud.toggle_on_swap` in `config.yml` (default `true`) is the initial state upon joining. Changing it via command affects only yourself and resets to the initial value on logout or server restart. An existing config value of `false` is preserved. Visibility and target mode are also temporary settings that reset to `on` and feet on logout or restart. Restart the server after editing the config file.

To disable the McRemote HUD server-wide, set `hud.enabled: false`. If you also use DirectionHUD, choose which display you prefer as needed.

## Key APIs

- Stream-local `dimension` / `origin` and structured `block` set/get
- Paired player `position` / `pose` / `direction`
- Bounded event poll and opaque entity handles
- Particles (color/block selection, visible to all or self), entity spawning, height queries
- Nearby entity search, position / pose / direction get/set, and removal
- Lightning strikes, sound playback at a position or from a block
- Sign `get` / `replace` / single-line `update`
- Catalog, Pairing, and session / long-lived credentials
- Notifications and `connection.flush` barrier

Available methods can be checked in the [Public API Reference](https://mc-remote.com/api/).

For exact parameter, result, and error contracts, see the [protocol SSOT](https://github.com/Naohiro2g/mc-remote-knowledge/tree/main/10-protocol).

## Updating and Rolling Back

Before updating, stop the server, back up the active JAR and `plugins/McRemote/config.yml`, and back up the world. When replacing with a new JAR, make sure only one McRemote JAR is present in `plugins/` before starting. Also align your Clients to a version compatible with the target release. Credential storage is preserved.

Issues in beta releases are normally fixed in the next beta. If you need to roll back to a previous version within the same Minecraft version, use the backed-up JAR and that version's config, and align your Client version as well. Reverting only the JAR does not revert config changes, nor does swapping the JAR undo world changes. After rolling back, verify startup, authentication, and representative operations. For verification status per release, see the [release gate records (Japanese)](https://github.com/Naohiro2g/mc-remote-knowledge/blob/main/00-hub/release-gate-notes_ja.md).

### Migrating from Legacy b5/b7 Config

From `2321.0.0rc2` onward, Paper stops completely if legacy config entries remain. The startup log lists the remaining legacy keys and the new key names. While the server is stopped, back up `plugins/McRemote/config.yml`, move old values to the new keys below, and delete the `b5:` / `b7:` sections. If new keys already exist, verify and set your desired values on the new keys.

| Legacy Key | New Key |
| --- | --- |
| `b5.connection_queue_capacity` | `connection.command_queue_capacity` |
| `b5.connection_response_queue_capacity` | `connection.response_queue_capacity` |
| `b5.event_ring_capacity` | `events.ring_capacity` |
| `b5.event_ring_bytes` | `events.ring_bytes` |
| `b5.event_poll_default` | `events.poll_default` |
| `b5.event_poll_limit` | `events.poll_limit` |
| `b5.entity_handle_capacity` | `entities.handle_capacity` |
| `b5.max_particle_count` | `particles.max_count` |
| `b5.max_work_per_request` | `work.per_request` |
| `b5.session_work_per_tick` | `work.per_session_tick` |
| `b5.player_work_per_tick` | `work.per_player_tick` |
| `b5.global_work_per_tick` | `work.global_per_tick` |
| `b7.lightning.connection_cooldown_ticks` | `lightning.connection_cooldown_ticks` |
| `b7.lightning.player_cooldown_ticks` | `lightning.player_cooldown_ticks` |
| `b7.lightning.global_per_tick` | `lightning.global_per_tick` |
| `b7.lightning.rolling_window_ticks` | `lightning.rolling_window_ticks` |
| `b7.lightning.global_per_window` | `lightning.global_per_window` |

Empty `b5:` / `b7:` sections or unlisted legacy keys inside those sections will also halt startup. Configs already migrated by `rc1` with no remaining legacy sections work as-is. After editing, start Paper and verify McRemote activation, connection, and basic read/write operations.

## Constraints and Safety

- Across beta releases, the protocol minor version and available methods may change. Keep your Client and plugin protocol versions aligned.
- World mutations are not undoable transactions. Back up important worlds and verify your Build Origin and Build Range before connecting.
- Notifications do not return individual results. Use `connection.flush` when you need deterministic ordering guarantees.
- Never commit tokens, credential stores, private hosts, or FTP settings to the repository.
- `reloadPlugin`, `live`, and deploy tasks modify your local server or external environments. Keep them separate from regular build/test tasks.

## Development

The plugin version, Minecraft / Paper API versions, and toolchain are owned by [`gradle.properties`](../gradle.properties).

The protocol version used in `hello` is owned by [`ProtocolInfo.PROTOCOL`](../src/main/java/club/code2create/mcremote/ProtocolInfo.java).

The SSOT for system design and wire contracts lives in [mc-remote-knowledge](https://github.com/Naohiro2g/mc-remote-knowledge).

```sh
./gradlew build
```

For temporary compatibility compiles against another Paper API, follow the target verification instructions and pass `-PmcJavaVersion`, `-PpaperApiVersion`, and `-PpluginApiVersion` to `compileJava`. A successful compile alone does not mean it has been tested on that Minecraft version or added to supported versions.

Local server tasks use environment-specific server directories:

```sh
./gradlew runServer
./gradlew stopServer
./gradlew restartServer
```

### Smoke Test

`scripts/smoke_test.py` connects using only the Python standard library and verifies a round-trip of `hello`, build context, block set/get, and catalog error. Run it after starting a server with an isolated development config where `auth.enforcement: false`.

```sh
python3 scripts/smoke_test.py \
  --host 127.0.0.1 --port 25575 \
  --dimension overworld --ox 200 --oy 0 --oz 200
```

On success, it prints `PASS` at the end. This smoke test mutates the live world and by default places 4 blocks upward from absolute coordinates `(200,0,200)` in `minecraft:overworld`. Run it on a disposable development world or remove those 4 blocks afterward.

For pairing and a representative player position/pose round-trip in an environment where you can approve a Pair Code in-game:

```sh
python3 scripts/player_test.py --host 127.0.0.1 --port 25575
```

Use verification scripts within this checkout. The default protocol value is read from `ProtocolInfo.PROTOCOL` by `scripts/protocol_version.py`, so per-script updates are not needed.
When verifying a different version, you can pass `--protocol`. For `live_auto.py`, `live_human.py`, and `sign_live_auto.py`, specify `--expect-mc` explicitly according to the verification instructions.
If the connected server's `hello.mc_version` differs, the test fails fast without running the suite.

## License

Issues and contributions are accepted on the [GitHub repository](https://github.com/Naohiro2g/McRemote). See [LICENSE](../LICENSE) for licensing details. This project originated from [wensheng/JuicyRaspberryPie](https://github.com/wensheng/JuicyRaspberryPie).

## Bundled Libraries

To store credentials, McRemote uses [SQLite JDBC](https://github.com/xerial/sqlite-jdbc) provided by Paper. McRemote's JAR does not bundle SQLite JDBC or native libraries.
