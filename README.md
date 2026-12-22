# Parkour Bot

A Fabric client mod for **Minecraft 1.21.11** that does block-to-block sky parkour for you, and doesn't miss.

**Website:** https://trivisto.github.io/parkour · **Download:** [latest release](https://github.com/Trivisto/parkour/releases/latest)

## How it works

The bot doesn't guess. It has an exact copy of vanilla player physics (input handling, sprint-jump boost, air drag, gravity, block friction, and real block collisions). Every tick it tries out dozens of possible key presses in that simulation and picks the one that lands deepest inside the next block.

- **Finds the right next block.** It scans nearby blocks (up, across, and up to 8 down) and goes to the closest new block, including blocks that reappear in spots it already used. On infinite-parkour courses it also tracks when each block appeared, so it follows the course's real order even when a later block happens to be closer.
- **Waits for late blocks.** By default it watches for 1 second before each jump, so it can tell when a block loads late or a farther one spawns before the closer one.
- **Run-ups.** For a long jump from a standstill, it backs up to the far edge of the block first.
- **Steers mid-air.** It holds or releases W and S in the air, and steers around overhangs, to land in the middle.
- **Drops.** It walks off edges onto lower blocks when that lands better than jumping.
- **Smooth camera.** The camera blends on every rendered frame, not just once per tick. To re-center itself it backs up instead of spinning around.
- **Eats by itself.** When food drops to 14/20 it stops on a block, eats the best safe food from the hotbar, offhand or inventory, then carries on. Without that, at 6 food Minecraft stops you sprinting and long jumps miss.
- **Looks before it jumps.** If the simulation says a jump off the edge would fall, it brakes and looks for another way across.
- **Follows its own course.** On infinite-parkour servers it tells its own blocks from other players' blocks, and waits when the server freezes.
- **Safe stop.** Pressing J mid-jump finishes the jump, lands and brakes before letting go. Press J twice to stop instantly.
- **Turbo mode.** When it already saw the next block during the flight and the jump checks out clean, it jumps again the moment it lands, keeping its sprint. About 17% faster than elite in testing.
- **Restarts by itself (auto-warp).** Off the course (on land with no parkour around, fell, stuck, died, or the server says "You lost"), it runs `/warp parkour`, walks to the nearest gold pressure plate (pathfinding around walls, lava and other plates), and starts again once it sees a clear 1-block parkour block. If a few warps in a row don't work, it rests for 2 minutes and tries again, up to 10 times.
- **Knows when a run is done.** It reads the course's "You receive $..." messages: it starts over the moment a run hits the payout cap, or after too many blocks without a reward.
- **Recruits for your clan.** With `/clanad on`, once a minute it stops on a block, says a clan line in chat, and jumps on. Pick lines by clicking them in chat. It counts how many people applied to join within 2 minutes of each line. If a player just asked for a clan ("which clan has a totem farm?"), it answers them by name instead. It stops by itself if the server mutes you.
- **Two accounts, one team.** In duo mode two accounts take turns, so each talks once a minute and together there's a message every 30 seconds.
- **Auto totem.** Keeps a totem in your offhand and puts in the next one as soon as one is used, also when the bot is off.
- **Black box.** If a run is lost, the last 10 seconds of what it saw and did are saved to `.minecraft/parkourbot-blackbox/`.
- **Remembers settings** in `config/parkourbot.properties`.

## Install

1. Install [Fabric Loader](https://fabricmc.net/use/) for 1.21.11 and [Fabric API](https://modrinth.com/mod/fabric-api).
2. Put `parkour-bot-x.y.z.jar` in your `.minecraft/mods` folder.
3. Launch the game, stand on the first block, and press **J**.

## Commands

| Command | What it does |
|---|---|
| `J` key / `/parkour` | Toggle the bot (a press mid-jump stops safely after landing) |
| `/parkour on` / `off` | Turn on / stop safely |
| `/parkour wait <seconds>` | How long to watch for the closest block before each jump (default 1) |
| `/parkour wait elite` | Faster: spots the next block mid-air, short 0.3 s check, keeps sprinting instead of braking, takes the first clean jump |
| `/parkour wait turbo` | Elite, plus jumps again the moment it lands when the next block was already in sight. Best when the course shows blocks ahead; for blocks that load late, use normal mode |
| `/parkour autowarp on` / `off` / `now` | Restart by itself when off the course (on by default) |
| `/parkour autowarp command <command>` | The warp command (default `warp parkour`) |
| `/parkour reward <blocks>` | Start over after this many blocks without a money reward (default 100, 0 = off) |
| `/parkour cap <blocks>` | Start over the moment a run reaches this streak (default 2000, 0 = off) |
| `/autototem on` / `off` | Always keep a totem in your offhand (off by default) |
| `/clanad on` / `off` / `now` | Clan messages while the bot runs (off by default) |
| `/clanad list` | All lines with buttons to click (on/off, say it now), and how many people applied after each |
| `/clanad use 1 4 7` / `use all` | Use only these lines, or all of them |
| `/clanad say <number>` | Say this line on the next block |
| `/clanad answer on` / `off` | Answer players who ask for a clan, by name (on by default when clan messages are on) |
| `/clanad add <text>` / `remove <number>` / `reload` | Change the messages, or edit `config/parkourbot-clan-ads.txt`. `{clan}` becomes the clan's name |
| `/clanad every <seconds>` | Time between two messages of this account (default 60, at least 30) |
| `/clanad clan <name>` | The clan to recruit for (default `Void_Warriors`) |
| `/clanad duo 1` / `2` / `off` | Two accounts taking turns: `1` on one account, `2` on the other |
| `/parkour stats` | Jumps, landings, turbo chains, warps, rewards and lost runs |

## Build from source

```
./gradlew build
```

The jar ends up in `build/libs/`. There's also an automated in-game test that builds sky courses (including blocks that load late or out of order) and checks the bot finishes them:

```
./gradlew runClientGameTest
```

Set `PK_MODE=elite` or `PK_MODE=turbo` to run the courses in that mode, `PK_AHEAD=600,3` for an infinite-parkour course with 3 blocks visible ahead, `PK_WARP=1` for just the auto-warp and reward tests, `PK_NEW=1` for just the clan message and auto totem tests, and `PK_HIDDEN=1` to run without showing the game window.

## Fair use

This is an automation mod. Many multiplayer servers don't allow bots, movement automation, auto totem or automatic chat messages, so check a server's rules before using it there. Not affiliated with Mojang or Microsoft.

## License

MIT, see [LICENSE](LICENSE).
