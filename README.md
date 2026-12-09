# Parkour Bot

A Fabric client mod for **Minecraft 1.21.11** that does block-to-block sky parkour for you, and doesn't miss.

**Website:** https://trivisto.github.io/parkour · **Download:** [latest release](https://github.com/Trivisto/parkour/releases/latest)

## How it works

The bot doesn't guess. It has an exact copy of vanilla player physics (input handling, sprint-jump boost, air drag, gravity, block friction, and real block collisions). Every tick it tries out dozens of possible key presses in that simulation and picks the one that lands deepest inside the next block.

- **Finds the closest block.** It scans nearby blocks (up, across, and up to 8 down) and always goes to the closest new block, including blocks that reappear in spots it already used.
- **Waits for late blocks.** By default it watches for 1 second before each jump, so it can tell when a block loads late or a farther one spawns before the closer one.
- **Run-ups.** For a long jump from a standstill, it backs up to the far edge of the block first.
- **Steers mid-air.** It holds or releases W and S in the air, and steers around overhangs, to land in the middle.
- **Drops.** It walks off edges onto lower blocks when that lands better than jumping.
- **Smooth camera.** The camera blends on every rendered frame, not just once per tick. To re-center itself it backs up instead of spinning around.
- **Eats by itself.** When food drops to 14/20 it stops on a block, eats the best safe food from the hotbar, offhand or inventory, then carries on. Without that, at 6 food Minecraft stops you sprinting and long jumps miss.
- **Never jumps to its death.** If the simulation says a jump off the edge would fall, it brakes and re-plans instead.
- **Safe stop.** Pressing J mid-jump finishes the jump, lands and brakes before letting go. Press J twice to stop instantly.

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
| `/parkour stats` | Jumps and landings so far |

## Build from source

```
./gradlew build
```

The jar ends up in `build/libs/`. There's also an automated in-game test that builds sky courses (including blocks that load late or out of order) and checks the bot finishes them:

```
./gradlew runClientGameTest
```

## Fair use

This is an automation mod. Many multiplayer servers don't allow bots or movement automation, so check a server's rules before using it there. Not affiliated with Mojang or Microsoft.

## License

MIT, see [LICENSE](LICENSE).
