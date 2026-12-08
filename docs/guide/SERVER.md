# Running a server

Installing Wormhole X-Treme, configuring it, and deciding who may do what. Each way to travel
has its own page: [gates](GATES.md), [rings](RINGS.md), [beaming](BEAMS.md) and
[mirrors](MIRRORS.md).

## Contents

- [Installing](#installing)
- [Compatibility](#compatibility)
- [Configuration](#configuration)
- [Permissions](#permissions)
- [Commands](#commands)
- [Sounds](#sounds)
- [Storage](#storage)
- [Upgrading](#upgrading)
- [Coming from another Wormhole X-Treme](#coming-from-another-wormhole-x-treme)
- [Economy](#economy)
- [Placeholders](#placeholders)
- [CoreProtect](#coreprotect)
- [WorldGuard](#worldguard)
- [Dynmap](#dynmap)
- [BlueMap](#bluemap)
- [squaremap](#squaremap)
- [Pl3xMap](#pl3xmap)
- [Metrics](#metrics)
- [Troubleshooting](#troubleshooting)

## Installing

Drop `WormholeXTreme-<version>.jar` from the
[latest release](https://github.com/khanjal/Wormhole-X-Treme/releases/latest) into `plugins/`
and start the server. Nothing else is needed: the plugin has no runtime dependencies, and
SnakeYAML comes from the server itself.

Vault and a permissions plugin such as LuckPerms are optional. To use permission nodes for gates you need both: the permissions plugin, and Vault to connect it to this plugin. Without both, the gate permissions fall back to simple mode. See [Permissions](#permissions) and [Economy](#economy).

## Compatibility

**Minecraft 1.20 through 26.3.** Both ends are measured rather than assumed.

| Minecraft | In CI | Note |
|---|---|---|
| 1.20 | yes | Floor — `CALIBRATED_SCULK_SENSOR`, named in the redstone trigger list, arrives here |
| 1.20.1 | yes | A commonly pinned version |
| 1.20.4 | yes | Compile target |
| 1.20.6 | yes | |
| 1.21.1 | yes | |
| 1.21.4 | yes | Boats split into one entity type per wood here |
| 1.21.8 | yes | Not an API boundary; tested because many servers run it |
| 1.21.10 | yes | |
| 1.21.11 | yes | The last 1.x |
| 26.1.2 | yes | Year-based version numbers start at 26.1 |
| 26.2 | yes | Adds Sulfur Caves |
| 26.3 | yes | Newest release. Paper and Purpur 26.3 are pre-release builds in CI; Spigot 26.3 is stable |

Versions between those points are expected to work and are not separately built; the matrix
covers the boundaries where the API actually moved.

**Playing it on a server.** A bot plays the plugin on a real Paper server at 1.20.4, 1.21.11 and
26.1.2, building gates, rings, beams and mirrors and using them. That is a local check run before
releases, not part of CI, and nothing enforces it. CI boots the built jar on a real server at every
Paper version in the table, and on Spigot 26.3, Purpur 26.3 and CraftBukkit 26.2 only. It boots it
again on Paper 1.20.4, 1.21.11, 26.2 and 26.3 beside whichever of LuckPerms, Vault, PlaceholderAPI,
CoreProtect and EssentialsX have a build for that version: all five on 1.20.4 and 1.21.11, fewer on
26.2 and 26.3. On Paper 1.20.4, 1.21.11 and 26.3 a further CI job, with no player, sends an item and
a pig through gates and through rings and makes a mirror. The versions in between are expected to work but are not played one by one, and
what a player's own client draws (the iris, the wormhole, previews) is checked by hand.

| Server | Support |
|---|---|
| Spigot | Primary target — the API compiled against |
| Paper | Supported. CI also builds and tests against Paper at every version above |
| CraftBukkit | Supported, but it has no action bar. Ring countdowns and mirror names do not show above the hotbar there, and the plugin logs that once |
| Purpur, Pufferfish | Best effort. CI builds and tests against Purpur's newest |
| Folia | Not supported — different scheduler model |

The jar is Java 17 bytecode. **Minecraft 1.20.5 and later need the server on Java 21, and 26.1
and later on Java 25** — that is the server's requirement, not this plugin's.

How the version range is built and tested is in
[DEVELOPMENT.md](../DEVELOPMENT.md#minecraft-versions).

## Configuration

On first run the plugin creates `plugins/WormholeXTreme/config.yml`, written in groups under
`# --- Transport rings ---` headings, the big groups split under lighter `# -- Timing --` ones,
each setting with a sentence or two above it. It opens with a short "start here" list of the
settings most often changed and the group each is under. When an update adds settings, the
missing keys are appended to your file with their defaults and descriptions; existing values are
never overwritten, and a file you already have keeps its own layout rather than being reshaped
under you. To have the current layout, stop the server, move your `config.yml` aside, start it
once to write a new one, and copy your values across. Copy the whole `gate-material-groups:`
block too, and any notes of your own: the new file has only the example groups.

The groups, in the order the file has them, and where each is explained:

| Group | Sub-groups | Explained in |
|---|---|---|
| General | | [below](#pets) |
| Stargates | Opening and closing · Travel · Effects · Iris · Building, previews and server load | [below](#keeping-gates-from-staying-open) and [GATES.md](GATES.md) |
| Mirrors | Mirror views · Creatures and players in a view · Quantum mirrors | [MIRRORS.md](MIRRORS.md#settings) |
| Gate signs | | [GATES.md](GATES.md#signs) |
| Transport rings | Timing · Refusal outline · Placement and limits · New ring pairs | [RINGS.md](RINGS.md#ring-settings) |
| Beaming | Animation · Cooldown and cost | [BEAMS.md](BEAMS.md#settings) |
| Economy | | [Economy](#economy) |
| Stargate sounds | Dialling · Open wormhole · Iris | [Sounds](#sounds) and [GATES.md](GATES.md#sounds) |
| Transport ring sounds | | [RINGS.md](RINGS.md#sounds) |
| Beaming sounds | | [BEAMS.md](BEAMS.md#sounds) |
| Integrations | Protection and logging · Web maps · Placeholders, metrics and updates | [CoreProtect](#coreprotect) and [WorldGuard](#worldguard); [Dynmap](#dynmap), [BlueMap](#bluemap), [squaremap](#squaremap) and [Pl3xMap](#pl3xmap); [Placeholders](#placeholders) and [Metrics](#metrics) |

**Change settings in-game** with `/wormhole config`:

```
/wormhole config <setting>            show it, with its description
/wormhole config <setting> <value>    change it — no reload, no restart
/wormhole config sign                 search: every setting with "sign" in its name
/wormhole config -reload              read config.yml again, after editing or deploying it
```

Either spelling works: `gate-sound-kawoosh`, as `config.yml` has it, or `gate_sound_kawoosh`, as
tab completion shows it. A setting with a fixed set of values refuses a bad one and names the
options. Sound names are not checked, because a resource pack's sounds have to pass through.

**After editing `config.yml` while the server is running, run `/wormhole config -reload`.** The
plugin writes the file back from memory when it shuts down, or when a setting is changed with the
command, so an edit it has not reloaded is overwritten. The reload reads each setting the file
changes as startup reads it, then checks it the way the command would, and lists them. A value the
command would refuse is named and the old one kept; a setting the file leaves out keeps its value;
a file that cannot be read changes nothing and says why. A value written the way the command would
not store it, such as `slow` for a ring style, is reported as changed to the form the command uses.
YAML reads a bare `off`, `on`, `yes` or `no` as a switch: a bare `off` is `OFF` under `log-level`
and the default under `gate-iris-animation`, and under `gate-dial-spin` a bare `off`
is `NONE` and `on` is `TOP`; anywhere else, write such a word in quotes.
The reload does not write the file itself, apart from what turning
`gate-material-groups-autodiscover` on does, as with the command; edited material groups still
wait for a restart. It needs `wormhole.config`.

**A change applies from the next time it is used.** A wormhole already open closes on the timeout
it opened with, a cooldown already running ends when it was going to, and a gate's name sign keeps
its colours until it is next written. Settings do not wait for a restart, with these exceptions:

- `gate-material-groups` edited in `config.yml` (the groups are not settings; `config -reload`
  leaves them).
- `worldguard-enabled` turned on, when the flags were not registered at startup; turning it off
  applies at once.
- `update-check`, which is only asked at startup.
- A setting the command or the reload reports as saved but not applied: it applies at the next
  restart.
- A CoreProtect installed while the server runs.

Shape files do not need one: `/wormhole gate shapes reload` reads them again. Language files are
read again by `config -reload`.

### Pets

| Setting | Default | What it does |
|---|---|---|
| `pets-follow-owner` | true | A player's tamed wolves, cats and parrots within 12 blocks travel with them by gate, ring, beam or mirror, unless told to sit |

### Clickable chat

| Setting | Default | What it does |
|---|---|---|
| `clickable-chat` | true | A command named in chat can be clicked: after `gate build`, each preview action is a button, with hover text saying what it does, and a refusal that names a command links it. An action that needs more, such as `material`, fills in the chat box instead of running. False sends the same lines as plain text, which is all a CraftBukkit server gets anyway |

### Language

| Setting | Default | What it does |
|---|---|---|
| `server-language` | en | The language of messages sent to the console and command blocks (and, later, the log and text the server puts in the world), such as `de` or `pt_br`. Players see their own client's language, falling back to this, then English. Only some messages are translatable so far, and sign text stays English; see [TRANSLATING.md](TRANSLATING.md) |

### Keeping gates from staying open

| Setting | Default | What it does |
|---|---|---|
| `timeout-activate` | 30 | Seconds a lit gate waits for a destination before giving up |
| `timeout-shutdown` | 38 | Seconds an open wormhole stays open after it was last dialled; re-dialling restarts it. `0` keeps it open until something goes through |
| `max-open-seconds` | 300 | Longest a wormhole may stay open at all, from when it first formed, however often it is re-dialled. `0` to disable |
| `destination-shutdown` | false | The dial lever of the gate a wormhole arrives at shuts it, at both ends, for anyone allowed to work that lever. Players at the dialling gate are told the far end closed it. False leaves only the dialling gate's lever able to close it |

The cap is what stops anything that re-dials on a schedule, or a `timeout-shutdown` of `0`, from
holding a gate open forever.

### Arrival message

| Setting | Default | What it does |
|---|---|---|
| `show-gate-welcome-message` | false | A player coming out of a gate is told in chat which gate they arrived at, once; their pets and mount are not. Gates only: rings and beams name their destination whatever this is set to |

### What this costs a busy server

A few repeating tasks, none per gate built. Cost scales with how much
travelling is happening, not with how much has been built: three thousand gates cost the same
per tick as three, as long as the same number are open. The ones that scale with use:

- **Entity sweep** — once a second, one entity query per *open* gate.
- **Projectile tracking** — per tick, but only for projectiles in flight while a wormhole is
  open, and only for a couple of seconds after they are fired.
- **Ambient hum** — every 70 ticks, one sound per open gate.
  `gate-sounds-enabled: false` removes it.

There are also light timers for mirror views, the iris, the horizon ripple, thrown-item tracking,
build previews, the stats save and web maps. The plugin has no threads of its own beyond the update
check, bStats, web-map drawing and reading, sifting and writing mirror captures, plus the work
behind a window click.

Everything else is event-driven and answered by a hash lookup on the block position — including
`BlockPhysicsEvent`, which fires for every water flow and redstone update. A world with no gates
stops at the first lookup.

## Permissions

Permissions go through Bukkit's `player.hasPermission()`, but the plugin only consults nodes when
Vault is installed with a permission provider such as LuckPerms. Without one, the gate permissions
(use, build, remove, list, go and the like) fall back to simple mode
([below](#permission-backend-and-fallback)) and their nodes are ignored. Nodes the plugin checks
directly with Bukkit keep working: `wormhole.build.preview*`, `wormhole.list.mine`,
`wormhole.list.owner`, `wormhole.stats*`, `wormhole.export`, `wormhole.freya`, `wormhole.ring.*`,
`wormhole.beam.*`, `wormhole.gates.*`, `wormhole.build.mindistance.bypass`,
`wormhole.mirror.private` and `wormhole.update.notify`.

**An operator may do anything with a gate**, with or without a permissions plugin, and that
outranks a negated node. The exceptions are nodes checked directly with Bukkit, which an operator
can lose by negation: `wormhole.gates.unlimited`, `wormhole.build.mindistance.bypass` and
`wormhole.export`, as with the other nodes listed above as working without Vault.

**Gates**

| Node | Default | Allows |
|---|---|---|
| `wormhole.use.sign` | false | Using sign dialers |
| `wormhole.use.dialer` | false | Dialling a gate |
| `wormhole.use.<shape>` | true | Using a gate of one [shape](GATES.md): dialling from it by sign or dialler, shutting it from its lever, stepping its sign and working its iris. Named as `wormhole.build.<shape>` is (`wormhole.use.grand_gate`), so two shapes whose names differ only in case or punctuation share one. Everyone holds it, so it only narrows: set it false on a rank to keep that rank off the shape, and true on another to let it back. It is wanted as well as `wormhole.use.sign` or `wormhole.use.dialer`, never instead. Only the gate dialled from is checked, so a refused shape can still be arrived through, and walked into once open unless `wormhole-use-is-teleport` (default false) is on, which makes walking in check the node too. Its owner, operators, a gate with no owner and simple mode are not refused. A shape called `Sign`, `Dialer` or `Compass` has none |
| `wormhole.use.compass` | false | `/wormhole compass` |
| `wormhole.list` | false | `/wormhole list`, whole, by network or by `top`. `/wormhole gate list` needs `wormhole.config` |
| `wormhole.list.mine` | true | `/wormhole list mine`, your own gates, and completing only your own gate names for `/dial` and `/wormhole go` |
| `wormhole.list.owner` | op | `/wormhole list owner <player>`, anybody's gates |
| `wormhole.go` | false | `/wormhole go <gate>`, for gates on networks the player may use. `gate go` needs `wormhole.config` instead |
| `wormhole.build` | op | Finishing a gate, by building the frame and pressing the DHD, of every shape. `complete` and the other `gate` commands also need `wormhole.config`; `gate build` and its previews need `wormhole.build.preview` instead |
| `wormhole.build.<shape>` | op | Finishing gates of one [shape](GATES.md): its name in lower case, anything but a letter, digit or underscore made an underscore (`Grand Gate` is `wormhole.build.grand_gate`). Give it instead of `wormhole.build` to let a rank build only that shape; a shape called `Preview` or `MinDistance` has none, since those words are nodes above and below. Declared when the shapes load, so a permissions plugin lists them. Two shapes whose names differ only in case or punctuation share a node. `wormhole.build` still builds everything, so it cannot be held and one shape denied: leave it off the rank and grant the shapes. A `wormhole.build.*` grant now includes every shape's node, and so builds every shape |
| `wormhole.build-dhd.<type>` | true | Building a gate with one DHD type, `Plain` or `Sign` (its name in lower case): everyone has it unless it is set false. The old paired names are the ring and `dhd=Sign`, and through 2.x a ring with the `Sign` DHD (or any DHD type with a dial sign) is checked against the old name's nodes, as in 1.14: `wormhole.build.standardsigndial` / `wormhole.use.standardsigndial` (and `horizontalsigndial`), not the ring's own, plus this one. Disabling `standard` (`gate shapes disable standard`) also blocks `StandardSignDial` builds |
| `wormhole.build.preview` | op | `/wormhole gate build` and its [previews](GATES.md#previews), without `wormhole.config` |
| `wormhole.build.preview.share` | op | `gate preview share`, showing a preview to other players |
| `wormhole.build.preview.place` | op | `gate preview place`, building a preview for real |
| `wormhole.build.mindistance.bypass` | op | Building closer to another gate than [`min-gate-distance`](GATES.md#building-a-gate) allows |
| `wormhole.gates.max.<n>` | false | Owning at most `n` gates: the highest `n` a player holds replaces [`max-gates-per-player`](GATES.md#building-a-gate), more or fewer. Any whole number above 0; give it to a group |
| `wormhole.gates.unlimited` | op | Owning any number of gates, whatever `max-gates-per-player` or a `wormhole.gates.max.<n>` says. A group given `wormhole.*` or `*` by a permissions plugin that expands wildcards has it too |
| `wormhole.remove.own` | false | Nothing extra: a gate's owner may always take it apart by breaking it |
| `wormhole.remove.all` | op | Breaking any gate's blocks, which takes it apart, and building in its opening. The `remove` commands themselves need `wormhole.config` |
| `wormhole.config` | op | Settings, including `config -reload` and `lang export`, and managing any gate: `edit`, `regen`, `validate`, `import`, ownership. Also every `mirror` command. An owner may set their own gate's iris code without it. |
| `wormhole.mirror.private` | op | Seeing [private mirrors](MIRRORS.md#groups-hidden-and-private-mirrors) in a mirror's right-click list, and going through one to them |
| `wormhole.network.use.<network>` | false | Using gates on that network |
| `wormhole.network.build.<network>` | false | Building gates on that network |

**Rings**

| Node | Default | Allows |
|---|---|---|
| `wormhole.ring.build` | op | Creating and pairing rings |
| `wormhole.ring.use` | true | Travelling by a ring you are allowed on |
| `wormhole.ring.admin` | op | Using and managing any pair |
| `wormhole.ring.unlimited` | op | Owning more pairs than the quota |

Being on a private pair's allow list lets somebody travel by it, not recolour, rename, give away
or delete it.

**Beaming**

| Node | Default | Allows |
|---|---|---|
| `wormhole.beam.use` | true | `beam to`, `beam list` |
| `wormhole.beam.place` | true | Your own private places |
| `wormhole.beam.admin` | op | Public destinations and anyone's places; bypasses beam cooldown and cost |
| `wormhole.beam.admin.teleport` | op | `beam admin goto` and `send`. Not implied by `beam.admin`: curating destinations and relocating players are different powers. |

**Server**

| Node | Default | Allows |
|---|---|---|
| `wormhole.update.notify` | op | Being told on joining that a newer release is available (see `update-check` under [Metrics](#metrics)) |
| `wormhole.stats` | true | `/wormhole stats`, your own counts |
| `wormhole.stats.others` | op | `/wormhole stats <player>`, anybody's |
| `wormhole.export` | op | `/wormhole export sqlite`; the console may always run it |

Worth knowing:

- `beam`, `ring`, `go`, `list`, `compass`, `stats`, `export`, `idc` and `freya` answer to their
  own nodes, `gate build` and `gate preview` need `wormhole.build.preview`, and a gate's owner may
  run `gate edit <gate> idc` on it. Everything else under `/wormhole` needs `wormhole.config`,
  including every other `gate` subcommand, the `remove` commands and the other hidden flat commands.
  `/dial` is a separate command that needs `wormhole.use.dialer`.
- `wormhole.freya` (default true) belongs to the hidden `/wormhole freya` command.
- Nobody may build inside a gate's opening except those who could take the gate apart: operators,
  its owner, and holders of `wormhole.config` or `wormhole.remove.all`. `wormhole.build` does not
  carry it. A block left there is not part of the gate, so anyone can break it back out.
- One use cooldown applies to everyone: `use-cooldown-seconds`, switched on by
  `use-cooldown-enabled`.

### Permission backend and fallback

- `permissions-support-disable` (default `false`) — keep the gate permissions in simple mode,
  ignoring their nodes, even when a Vault permission provider is installed.
- With no provider found, the plugin runs in simple mode: basic use actions (signs, dialling,
  using a gate, `list` and `compass`) are open to everyone, and the rest stay with operators and
  gate owners. Whether a provider is there is looked at on startup, and again whenever `permissions-support-disable` is changed in-game.

## Commands

Everything is a subcommand of `/wormhole` (alias `/wx`). Run it with no arguments for the list;
tab completion fills in subcommands, gate names, networks and values.

**Words that start with `-` are options** — `-all`, `-clear`, `-none`, `-start` — and names never
do: a gate, mirror or beam destination cannot be called `-anything`. So wherever a name could go,
a dashed word is always the option and a bare word is always a name.

| Group | Covered in |
|---|---|
| `gate …` | [Gate commands](GATES.md#commands) |
| `ring …` | [Building](RINGS.md#building-a-ring-pair) and [ring settings](RINGS.md#ring-settings) |
| `beam …` | [Beam commands](BEAMS.md#commands) |
| `mirror …` | [Mirror commands](MIRRORS.md#commands) |
| `config …` | [Configuration](#configuration) |
| `lang export [code]` | [Translating](TRANSLATING.md): writes a starter `lang/<code>.yml`, never over one there |
| `compass` | Points your compass at the nearest gate; `compass reset` points it back at spawn |
| `export sqlite` | Writes your gates to a database the older plugins read, in a folder of its own; see [coming from another Wormhole X-Treme](#coming-from-another-wormhole-x-treme). Needs `wormhole.export` |
| `list [network\|mine\|owner <player>\|top]` | The gates on the network, or on none with `Public`; `mine` your own with `wormhole.list.mine`; `owner <player>` that player's, online or not, with `wormhole.list.owner`; `top` up to ten gates with the most trips, those with at least one, each with its count. `mine`, `owner` and `top` win over a network of the same name. Holding `wormhole.list` allows all of them, and completing `/dial` and `/wormhole go` offers every gate to a player with it, only their own to one with just `wormhole.list.mine`, and none to the rest |
| `stats [player]` | Lifetime trips through gates, ring trips and beams, and the gates they own now: yours, or a named player's, online or not, with `wormhole.stats.others`. The console names a player |

`compass` works without a compass in hand — the heading is stored against you. It says so when
nothing you carry will show it: a lodestone compass points at its lodestone, a recovery compass
at where you died.

`/dial <gate> [idc]` finishes dialling a gate that has no dial sign. See
[Dialling](GATES.md#dialling).

<details>
<summary>The old flat commands still work</summary>

`list`, `build`, `complete`, `remove`, `regen`, `refresh`, `go`, `force`, `owner`, `idc`,
`redstone`, `custom`, `portalmaterial`, `irismaterial`, `lightmaterial`, `wooshdepth`,
`shutdown_timeout`, `activate_timeout`, `cooldown` and `restrict` all still dispatch, so
command blocks and scripts keep working. They are just no longer listed.

`/wormhole cooldown` takes a number of seconds, or `true` or `false` to switch the use cooldown. `/wormhole restrict` reports that build
restriction was removed; building is governed by `wormhole.build` and `wormhole.config`.

</details>

## Sounds

Gates, rings and beams make noise, all configured the same way. Tables are on each page:
[gates](GATES.md#sounds), [rings](RINGS.md#sounds), [beaming](BEAMS.md#sounds).

- **Each subsystem has its own switch and volume** — `gate-sounds-enabled`,
  `ring-sounds-enabled`, `beam-sounds-enabled` — and any single sound set to `none` goes quiet.
- **Sounds are named, not picked from a list.** Anything the client knows works, including a
  resource pack's own sounds. An unrecognised name is silent, so a typo costs that sound and
  nothing else.
- **Volume is range.** `1.0` carries about sixteen blocks, `1.5` about twenty-four.

| Instead of | Try | For |
|---|---|---|
| `gate-sound-kawoosh` | `item.trident.riptide_3` | A longer rush instead of a single burst |
| `gate-sound-chevron` | `block.piston.contract` | A heavier clunk |
| `gate-sound-ambient` | `block.conduit.ambient` | A resonant hum instead of open water |
| `ring-sound-ring` | `block.amethyst_block.chime` | Crystalline rather than mechanical |

## Storage

```
plugins/WormholeXTreme/
├── config.yml
├── lang/*.yml          (optional, yours)
├── exports/<stamp>/    (what `export sqlite` wrote, one folder a run)
├── shapes/gate/*.shape
├── shapes/mirror/*.mirror
└── data/
    ├── gates/<name>.yml
    ├── captures/mirrors/*.view    (the far side of a mirror; retaken if lost)
    ├── rings/<world>.yml
    ├── beam.yml
    ├── mirror.yml
    ├── freya.yml                  (who keeps a companion; absent when nobody does)
    └── stats.yml
```

Back up by copying `data/`; edit anything in it by hand if you need to. There is no database to
install or configure. Gates are one file each; rings are one file per world, and a pair that
will not parse is logged and skipped while the rest of the world loads. `lang/` is never created by
the plugin: make it to hold your own chat messages, one file per client language, read over the
plugin's own. See [Translating](TRANSLATING.md).

`stats.yml` holds each player's counts under their UUID, written every five minutes when something
was counted and on shutdown. One that will not parse is logged, and counting starts again from
nothing. Before the next save writes over it, the unreadable file is copied to `stats.yml.bad`
(over any older one) and the log says so: mend that copy and put it back as `stats.yml`, with the
server stopped, to recover the counts.

The HSQLDB and SQLite backends of earlier versions are gone. Files an older build of this fork
kept in `WormholeXTremeDB/` are moved into `data/` on the first startup after the jar is
swapped. So are the mirror captures an earlier build kept in `data/mirror/captures/` and
`data/mirror-captures/`, which now live in `data/captures/mirrors/` from the first time they are needed; a file already at
the new place is never overwritten. The old folders are looked at once each time the server starts, so
restore a backup of captures into the new folders. A SQLite database from *another* fork is left where it is and read by `gate import`,
below.

## Upgrading

Stop the server, replace the jar in `plugins/`, start it again. Your gates, rings, beam
destinations and mirrors are read from `data/` as they stand, and the upgrade itself does not
rewrite them. Copy `data/` first anyway — `config.yml` and the shipped shapes can always be
written out again, and the gates people built cannot.

**Folders move themselves.** On the first startup, this fork's own files under
`WormholeXTremeDB/` are moved into `data/`, and shapes under `GateShapes/` into `shapes/gate/`,
including any still sitting in the old `GateShapes/3d/` and `GateShapes/2d/` subfolders, which
nothing has read for a long time. Nothing is deleted and nothing is overwritten: a file already at the
destination wins, because that is the copy being loaded, and the one left behind in the old
folder is inert. A move that fails is named in the log, so the one file to move by hand can be
found. Worth knowing before editing a gate file in the old folder and wondering why nothing
changed.

**`config.yml` keeps your edits.** Settings a release adds are appended to the file with their
defaults, so a new setting is visible rather than only documented; a setting that was renamed is
read from its old name and written back under the new one. Values you set are not touched, and a
file that no longer parses as YAML is left exactly as you left it rather than having every
default appended to the end of it. A setting a release removed is left in the file and ignored,
and the log names the removed settings your file still holds at startup.

**Shipped shapes update themselves unless you edited them.** At startup, a copy in
`shapes/gate/` that matches a version some release shipped is replaced with the jar's, and the old
one is kept as `<name>.shape.old`. A copy you edited is left alone and named in the log; to take
the new one, move yours aside and restart. Shapes you wrote yourself are never touched.

**Gates already standing keep their blocks.** A gate stores its own blocks rather than re-reading
its shape, so new shapes in a release do not rebuild a gate's frame. Its chevron light order is
the exception: it is rebuilt from the shape at every startup, and a gate whose frame no longer
fits its shape keeps the old order and is named in the log. A gate built before its shape gained
`[RD]` has no redstone markers and no wiring will fire it until
[`/wormhole gate regen <gate>`](GATES.md#an-older-gate-that-ignores-redstone), and
`gate-dial-spin` was once `true`/`false`, which are read as `top` and `none`.

Then check the log once. The migrations above stay silent when they have nothing to do, so
anything they do say is a file to move by hand, a shape or gate named for the reasons above, or
the note below about gates from another fork. The [CHANGELOG](https://github.com/khanjal/Wormhole-X-Treme/blob/main/CHANGELOG.md) opens each
release with what upgrading to it asks of you.

## Coming from another Wormhole X-Treme

Every build descended from the 2011 original kept its gates in
`WormholeXTremeDB/WormholeXTreme.sqlite`. This fork uses a file per gate, so swapping the jar
leaves a server full of gates the plugin cannot see.

**`/wormhole gate import`** brings them across and reports what came and what did not. A gate is
skipped rather than guessed at if its world is not loaded or its name is taken. Nothing is
written to the old database, so a failed import costs nothing and running it twice duplicates
nothing. If old gates are found on startup and you have none, the log says so once.

`WormholeXTremeDB/` keeps its name because that is how the import finds the database.

**`/wormhole export sqlite`** is the way back out, for going back to the original plugin or running
Dakto's WormholeXTreme on a second server. It needs `wormhole.export` and writes a new
`WormholeXTreme.sqlite` into `exports/<yyyyMMdd-HHmmss>/` (with `-2`, `-3` on a clash) under the plugin folder, never into
`WormholeXTremeDB` and never to your gate files; copy it into the other plugin's `WormholeXTremeDB`
yourself. Both plugins keep gates in that one table, so the file is written as gate version 8; a gate with a custom material is written as version 9 instead, with the
material by name, because Dakto's 1.1.8 misreads a version 8 number there and fails to enable; the
export lists those gates. The 2011 original does not read version 9, and only Dakto 1.1.8 has been
tried. Against a real Dakto 1.1.8 on Paper 1.20.4 and 1.21.11 every gate loaded with its name,
network, shape and location, and Dakto's `updategate -all` re-detected each one from its blocks.
The light and iris materials and the woosh depth were checked in Dakto; structure and portal
materials are covered only by this plugin's own round-trip test. A material name the loading server's
Minecraft version lacks (exported on 1.21.x, loaded on 1.20.x) was not tried.

What does not carry over, and is listed after each export rather than dropped silently:

- Transport rings, mirrors and windows, which the older plugins do not have.
- A gate on a shape they do not name (they know `Standard`, `Large`, `Small`, `Super`, `Minimal`,
  `Horizontal` and the `SignDial` form of each, `Pegasus` and `Destiny`). It is skipped.
- Per-gate settings with no field in the format: own use cost, dial spin, iris animation,
  chosen material group, frame material, dial sign target, and the owner's account id (they keep the
  name only). Each is counted.

**Exporting 2.0 gates.** A gate on a ring is written under the older name of its ring and DHD type: `Standard` and
`Horizontal` as themselves, with a `Sign` DHD as `StandardSignDial` and `HorizontalSignDial`. The shapes match the
original plugin's and Dakto's files cell for cell (a gate built before 2.0 on one of them keeps its fittings where
the file has them). A gate built in 2.0 from a ring and a DHD type has the DHD type's fittings, and the older
plugins' re-detection will not find them: a `Horizontal` has its iris lever under the button where theirs has it beside
it, so every 2.0 `Horizontal` is listed as having fittings moved; a `Standard` has them in the same places and is not.
`Minimal` and `MinimalSignDial` match the original's but not Dakto's (his activation cell is a block nearer the entry
cell, and he adds a name sign), so they are written for the original and listed as gates to regenerate or rebuild in
Dakto's. `Large` matches neither (the original has none and Dakto's is a 13 by 7 ring where this plugin's is 10 by
10), so a gate on it is skipped and named; a gate imported from Dakto's `Large` cannot be told from one built here, so
it is skipped too. `Grand` and `Massive` have no older name and are skipped and named, with a sign or without one, as
is any ring with a DHD of a custom type. `StandardSignDial` and `MinimalSignDial` in both older plugins have no cell for
the iris lever this plugin added, and no older shape has a cell for the redstone points, so a gate's are lost and listed. A gate
imported from an older database under a name this server has no shape of goes back under that name. Also counted: a
DHD that stands away from its ring's own spot (the older plugins re-detect a gate from there and would not find it),
one turned from the ring's facing, one whose place could not be checked because the gate's recorded blocks do not
cover its ring, and more than one DHD (not possible before a later 2.0 piece).

Importing the export again with `gate import` gives back the gates that came in that way.

Your server needs a SQLite driver for this. It is not shipped — thirteen megabytes for a one-time
import — but any server that *wrote* one of these databases already has one.

## Economy

Optional. Needs [Vault](https://www.spigotmc.org/resources/vault.34315/) and an economy plugin
such as [EssentialsX](https://essentialsx.net/).

| Setting | Default | What it does |
|---|---|---|
| `economy-enabled` | `false` | Nothing is ever charged while this is off. |
| `economy-use-cost` | `0.0` | Charged each time a player walks through a gate, unless the gate or its shape has a cost of its own: `gate edit <gate> cost`, then `USE_COST=` in the [shape file](GATES.md#shapes). |
| `economy-build-cost` | `0.0` | Charged when a player completes a gate. |

- No Vault or no economy provider means charges are skipped.
- A player who cannot afford the use cost is stopped and told.
- A player who cannot afford the build cost is told so and the gate is not built.

Beaming has its own cost settings; see [Beam settings](BEAMS.md#settings).

## Placeholders

Optional. Needs
[PlaceholderAPI](https://www.spigotmc.org/resources/placeholderapi.6245/), and gives any
plugin that reads placeholders -- a scoreboard, a tab list, a chat format -- eight values
from this one.

| Setting | Default | What it does |
|---|---|---|
| `placeholders-enabled` | `false` | Nothing answers while this is off. |

| Placeholder | What it is |
|---|---|
| `%wormhole_gates_total%` | How many gates exist. |
| `%wormhole_gates_open%` | How many have a wormhole open right now. |
| `%wormhole_gates_owned%` | How many the player looking at it owns. |
| `%wormhole_nearest_gate%` | The name of the gate nearest them. |
| `%wormhole_stats_trips%` | How many trips they have taken through gates, ever. |
| `%wormhole_stats_gates_built%` | How many gates they own now, the same number as `gates_owned`. |
| `%wormhole_stats_rings%` | How many trips they have taken by rings. |
| `%wormhole_stats_beams%` | How many times they have beamed. |

- **No PlaceholderAPI means nothing happens.** The startup log says so once, and every
  other part of the plugin carries on.
- **`gates_owned` counts gates recorded under either the player's UUID or their name**,
  so gates built before this plugin stored owners as UUIDs still count as theirs.
- **`nearest_gate` is empty for a player who is not online**, because there is nowhere
  to measure from. The counts still answer.
- **The `stats_` counts read `0` for a player with none yet**, and are kept as
  [`/wormhole stats`](#commands) shows them.
- **A placeholder that is not one of these is left exactly as you typed it**, which
  is how you spot a typo rather than finding a blank line.
- The expansion survives `/papi reload`.

## CoreProtect

Optional. With [CoreProtect](https://www.spigotmc.org/resources/coreprotect.8631/) installed, the
blocks this plugin places and removes while building and taking down gates and rings are logged
to it, so an admin can look them up and roll them back like anything else.

| Setting | Default | What it does |
|---|---|---|
| `coreprotect-enabled` | `false` | Nothing is logged while this is off. |

- **Logged:** a gate's name sign and the frame block put back behind one, its dial sign restyled
  to the gate's material, the teleport sign, the iris, dial and redstone levers and wires,
  `gate remove -destroy`, `gate regen`'s frame put back behind a sign and `-fill`,
  `gate preview -place`, and the slabs `ring create` takes up and `ring remove` gives back.
  Whatever a placed block replaced is logged too, so a rollback puts it back.
- **Not logged:** a running gate's water, lever states and horizontal iris, which change every
  time a gate opens and would drown a rollback log.
- **Who:** `ring create` and `ring remove` log the player who ran them; everything else is logged as
  `#wormhole`, so `/co rollback u:#wormhole` finds it.
- **No CoreProtect, or one too old to take block data** (API 9 or later is needed), means nothing
  happens; the log says so once. A CoreProtect that fails never stops a gate being built.
- **CoreProtect is looked for once**, the first time something is logged. One installed while the
  server is running is picked up at the next restart.

## WorldGuard

Optional. With [WorldGuard](https://enginehub.org/worldguard) installed, a region owner can say
where gates may be built and where they may be used, with two region flags.

| Setting | Default | What it does |
|---|---|---|
| `worldguard-enabled` | `false` | The flags are only added, and only checked, while this is on. Turning it off applies at once; turning it on takes a restart. |

| Flag | Refuses |
|---|---|
| `wormhole-build` | Finishing a gate any block of which, or its DHD, is in the region: the DHD press, `/wormhole complete`, `gate preview -place` and `gate build` by coordinates. |
| `wormhole-use` | Opening a gate in the region from its DHD, `gate dial` from it, and travelling through a wormhole with either end in it, on foot or riding. |

```
/rg flag spawn wormhole-build deny
/rg flag spawn wormhole-use -g nonmembers deny
```

- **A plain `deny` holds the region's own members and owners too.** Add `-g nonmembers`, as in the
  second line, to leave them free to build or use gates there.
- **A flag only takes away.** Permission nodes decide who may build or use a gate, the region
  decides where, and both have to allow it. A player without the node is told that, not about
  the region. Both flags default to allow, so turning this on changes nothing until a region
  sets one to `deny`.
- **Owning the gate is no way past a region,** and this plugin makes no exception for operators.
  WorldGuard's own region bypass, `worldguard.region.bypass.<world>`, is the one exemption;
  operators hold it by default.
- **Not refused:** shutting a gate down, its iris, and redstone dialling. Dialling *to* a gate in a
  denied region is not refused at the dial; the trip into it is.
- **Gates only.** Rings, beams and mirrors are not held to these flags.
- **No WorldGuard, or one that fails,** means nothing is refused; the log says so once. A region
  check that throws lets the player through.

## Dynmap

Optional. With [Dynmap](https://www.spigotmc.org/resources/dynmap.274/) installed, gates, transport
rings, public beam destinations and quantum mirrors are shown on its web map, each as a layer a
viewer can switch on and off.

![A Dynmap web map with the Wormhole layers: gates, a ring pair joined by a line, beam destinations and mirrors](../images/maps/dynmap-layers.png)

| Icon | Marks |
|---|---|
| ![gate, idle](https://raw.githubusercontent.com/khanjal/Wormhole-X-Treme/main/src/main/resources/dynmap/gate-idle.png) | A gate with no wormhole |
| ![gate, open](https://raw.githubusercontent.com/khanjal/Wormhole-X-Treme/main/src/main/resources/dynmap/gate.png) | A gate whose wormhole has formed |
| ![transport ring](https://raw.githubusercontent.com/khanjal/Wormhole-X-Treme/main/src/main/resources/dynmap/rings.png) | Each end of a ring pair |
| ![beam destination](https://raw.githubusercontent.com/khanjal/Wormhole-X-Treme/main/src/main/resources/dynmap/beam.png) | A public beam destination |
| ![quantum mirror](https://raw.githubusercontent.com/khanjal/Wormhole-X-Treme/main/src/main/resources/dynmap/mirror.png) | A quantum mirror, at its banner |

As of 2026-11, on 1.21.11 use Dynmap 3.8; its Spigot/Paper build is on [dynmap.us](https://dynmap.us) and
CurseForge, while Modrinth's newest Paper build, 3.7-beta-8, stops at 1.21.4. Dynmap had no build
for Minecraft 26.x then: there the map stays off, and the log says Dynmap was not found or is not
running.

| Setting | Default | What it does |
|---|---|---|
| `dynmap-enabled` | `false` | The Dynmap switch. Nothing is shown while this is off. |

Which layers are drawn is set separately, and is shared by any web map this plugin draws on:

| Setting | Default | What it does |
|---|---|---|
| `map-show-gates` | `true` | Gates, and the lines between dialled gates. |
| `map-show-rings` | `true` | Transport rings. |
| `map-show-beams` | `true` | Public beam destinations. |
| `map-show-mirrors` | `true` | Quantum mirrors. |
| `map-show-iris-gates` | `true` | `false` leaves off every gate with an iris code, for a PvP server that keeps where its gates stand a secret. A gate connected to a hidden one is shown idle, with no line. |

- **Shown:** each gate at its opening, with the opening drawn as an area and its network and owner
  in its popup, and its icon lit once a wormhole has formed through it; a line between two
  dialled gates once their wormhole has formed, when both are in the same world; both ends of
  each ring pair, with a line between them; each public beam destination; each quantum mirror
  at its banner. A mirror has no line, because which room it
  opens onto is chosen at it.
- **Never shown:** players' private beam places. Dynmap shows every marker to every viewer, so a
  private place on the map would be anybody's to find.
- **A layer switched off** is left off the map entirely, not shown as an empty checkbox.
- **Kept up to date** every five seconds, and straight away when a gate is built, removed or
  shut, or its wormhole forms. The map is drawn off the main thread, and only what changed is
  redrawn.
- **No Dynmap** means nothing happens; the log says so at startup, and again whenever a map
  setting is changed. So does a Dynmap that is installed but did not start, for instance one that
  does not support the server's Minecraft version; the map starts when Dynmap does. The log says
  the map is showing only once Dynmap is up.
- **These settings apply at once** with `/wormhole config`, like every other: the map is taken down
  and put back up with the layers now asked for. Dynmap is looked for at startup and again then.
- The layers and markers are not saved into Dynmap's own marker file: they are rebuilt from the
  plugin's state each time, so a gate removed while Dynmap was down does not linger. Only the
  icons are kept by Dynmap, and they are refreshed each time the map starts.
- Dynmap was the first map this talked to. Each map plugin is drawn on by a small class of its own,
  so the maps below show the same picture, and any of them can be switched on beside the others.

## BlueMap

Optional. With [BlueMap](https://bluemap.bluecolored.de) installed, the same gates, rings, public
beam destinations and quantum mirrors are shown on its web map, each as a marker set a viewer can
switch on and off, with the icons from the Dynmap table above.

| Setting | Default | What it does |
|---|---|---|
| `bluemap-enabled` | `false` | The BlueMap switch. Nothing is shown on BlueMap while this is off. |

The layers are the `map-show-*` settings under [Dynmap](#dynmap), shared by every map: a layer
switched off there is off on BlueMap too.

- **Every map of a world** gets the marks. BlueMap can show one world more than once, flat and in
  3D say, and each of them has the same sets.
- **A gate's opening** is drawn as a box from the bottom of the opening to its top, so it stands
  up in BlueMap's 3D view.
- **`/bluemap reload`** throws away every marker a plugin made. They are drawn again as soon as
  BlueMap is back, without waiting for anything on the server to change.
- **The icons** are written into each map's own assets each time BlueMap starts. Where one cannot be
  written, that map shows BlueMap's own marker icon instead.
- **No BlueMap** means nothing happens; the log says so at startup, and again whenever a map setting
  is changed. A BlueMap that is installed but did not start is reported the same way as Dynmap's.
- Written against the API that BlueMap 5.3 to 5.28 ship, the same in each.

## squaremap

Optional. With [squaremap](https://modrinth.com/plugin/squaremap) installed, the same gates, rings,
public beam destinations and quantum mirrors are shown on its web map, each as a layer a viewer can
switch on and off, with the icons from the Dynmap table above. squaremap runs on Paper, not Spigot.

| Setting | Default | What it does |
|---|---|---|
| `squaremap-enabled` | `false` | The squaremap switch. Nothing is shown on squaremap while this is off. |

The layers are the `map-show-*` settings under [Dynmap](#dynmap), shared by every map.

- **Every world squaremap maps** gets the layers, each showing that world's marks. A world it starts
  mapping after startup gets them within five seconds.
- **squaremap asks for the marks** each time it writes its map, on its own thread, so a change is
  handed over whole and shows at squaremap's next update.
- **`/squaremap reload`** keeps the layers; nothing needs redrawing.
- **No squaremap** means nothing happens; the log says so at startup, and again whenever a map
  setting is changed.
- Written against squaremap's API 1.3.12, the same in the squaremap builds for 1.20.4, 1.21.11 and
  26.1.2.

## Pl3xMap

Optional. With [Pl3xMap](https://modrinth.com/plugin/pl3xmap) installed, the same gates, rings,
public beam destinations and quantum mirrors are shown on its web map, each as a layer a viewer can
switch on and off, with the icons from the Dynmap table above.

| Setting | Default | What it does |
|---|---|---|
| `pl3xmap-enabled` | `false` | The Pl3xMap switch. Nothing is shown on Pl3xMap while this is off. |

The layers are the `map-show-*` settings under [Dynmap](#dynmap), shared by every map.

- **Every world Pl3xMap maps** gets the layers, each showing that world's marks. A world it starts
  mapping after startup gets them within five seconds.
- **`/map reload`** makes every world afresh and forgets the icons. Both are put back within five
  seconds of Pl3xMap coming back, without waiting for anything on the server to change.
- **Pl3xMap asks for the marks** each time it writes its map, on its own thread, so a change is
  handed over whole and shows at Pl3xMap's next update.
- **No Pl3xMap** means nothing happens; the log says so at startup, and again whenever a map setting
  is changed.
- Pl3xMap is built for one Minecraft version at a time; use the build for the server's. This is
  written against the 1.20.4 build, whose parts it uses are unchanged in the 1.21.11 and 26.1.2
  builds.

## Metrics

The plugin sends anonymous counts to [bStats](https://bstats.org), which is how its
Minecraft-version and feature decisions get made from data rather than guesses. Everything
collected is public, on [its bStats page](https://bstats.org/plugin/bukkit/Wormhole%20X-Treme/34269).

| Setting | Default | What it does |
|---|---|---|
| `metrics-enabled` | `true` | `false` stops it for this plugin, at once when set with `/wormhole config metrics-enabled false`. |
| `update-check` | `true` | Read at startup, so a change waits for a restart. At startup, asks Modrinth for the newest release listed for this Minecraft version, or GitHub's latest release if Modrinth does not answer or has none for this version; if that release is newer than the one running, it says so once in the log and to players with `wormhole.update.notify` as they join. It never downloads anything. `false` stops it from the next restart. |

What is sent, twice an hour:

- what bStats sends for every plugin: Minecraft version, server software, Java version, online
  mode, player count, operating system and core count, this plugin's version, and a random id
  it keeps in `plugins/bStats/config.yml` so each server is counted once. It works out the
  country from the address the counts come from;
- how many gates, ring pairs, beam destinations and mirrors there are, as a range (`0`, `1-5`,
  `6-20`, `21-50`, `51-200`, `200+`);
- which gate shapes are in use, by name for the ones that ship with the plugin and `custom` for
  any other, and which portal material the gates show (`water`, `lava`, `nether_portal`,
  `end_gateway`, `end_portal`, or `other`), each counted by gate. A gate's material comes from its
  frame, which is read from the world; where every material group gives the same portal, and so
  does a frame that matches none, that is not needed. Nor is it when the gate's file says what its
  frame is built from, which it does once the gate has been used or its chunk has loaded, and it
  has been saved since. Otherwise a gate whose chunk has
  not loaded since the server started is `unknown`: finding its material would load the chunk, and
  the counts are taken on the server thread;
- which block the gates' frames are built from, as the plugin knows it from the gate's material group
  or its shape (`obsidian`, `lapis_block` and so on, the game's own block names, whatever your
  groups are called), counted by gate and read the same way. Every group has its own frame block, so
  a gate whose file does not say and whose chunk has not loaded is `unknown` here even where its
  portal is known;
- the `gate-dial-spin` pattern, `gate-iris-animation`, and whether `gate-ripple` and
  `gate-sounds-enabled` are on;
- which of Vault, LuckPerms, PlaceholderAPI, CoreProtect, WorldGuard, dynmap, BlueMap, squaremap
  and Pl3xMap are enabled, or `none`.

No player or gate names, coordinates or addresses. `plugins/bStats/config.yml` has `enabled: false` to stop
it for every plugin on the server, and a DNS blocker that blocks `bstats.org` stops it too,
without any effect on the plugin.

## Troubleshooting

- **Gates gone after a restart** — check `plugins/WormholeXTreme/data/gates/` for their files,
  and the log for storage errors.
- **A `?` where an accented character was** in a gate name, owner or iris code — written by a
  build before 1.5.0 on a server whose locale is not UTF-8. The character never reached the
  file, so rebuild the gate under the right name, or set the iris code again.
- **A gate that stopped responding after WorldEdit** — `/wormhole gate validate <gate|-all>`
  reports what is missing. See [Gate commands](GATES.md#commands).
