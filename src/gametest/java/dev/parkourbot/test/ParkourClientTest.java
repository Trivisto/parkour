package dev.parkourbot.test;

import dev.parkourbot.ParkourBot;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Builds parkour courses in the sky and checks the bot finishes them without falling. */
public class ParkourClientTest implements FabricClientGameTest {
	private static final Block[] COLORS = {Blocks.RED_WOOL, Blocks.YELLOW_WOOL, Blocks.LIME_WOOL, Blocks.NETHER_BRICKS,
			Blocks.STONE, Blocks.OAK_PLANKS, Blocks.QUARTZ_BLOCK, Blocks.BLUE_CONCRETE};
	private final List<String> report = new ArrayList<>();
	private BlockPos origin;
	private int courseNo;

	@Override
	public void runTest(ClientGameTestContext ctx) {
		try (TestSingleplayerContext sp = ctx.worldBuilder().create()) {
			sp.getClientWorld().waitForChunksRender();
			TestServerContext server = sp.getServer();
			server.runCommand("gamemode survival @a");
			server.runCommand("effect give @a resistance infinite 255 true");
			server.runCommand("effect give @a saturation infinite 255 true");
			server.runCommand("gamerule fall_damage false");
			server.runCommand("time set 6000");
			origin = ctx.computeOnClient(mc -> mc.player.blockPosition()).atY(200);

			List<int[]> classic = List.of(
					new int[]{2, 0, 0}, new int[]{3, 0, 0}, new int[]{4, 0, 0}, new int[]{3, 1, 0}, new int[]{3, 0, 1},
					new int[]{2, 1, 2}, new int[]{4, -1, 0}, new int[]{1, 1, 0}, new int[]{3, 0, -2}, new int[]{4, 0, 0},
					new int[]{2, -2, 0}, new int[]{3, 1, 1}, new int[]{4, 0, 1}, new int[]{2, 0, 2}, new int[]{0, 1, 3},
					new int[]{0, 0, 4}, new int[]{-2, 0, 3}, new int[]{-3, -1, 2}, new int[]{-4, 0, 0}, new int[]{-3, 1, -1},
					new int[]{1, 1, 1}, new int[]{2, 0, 1}, new int[]{0, -3, 3}, new int[]{4, -1, 2}, new int[]{3, 0, 0});

			run(ctx, server, "classic, all blocks there", classic, false, 0);
			run(ctx, server, "classic, next block loads late", classic, true, 1);
			for (int seed = 1; seed <= 3; seed++) {
				run(ctx, server, "random #" + seed + ", all blocks there", random(seed, 30, false), false, seed);
				run(ctx, server, "random #" + seed + ", loads late", random(seed + 100, 30, true), true, seed);
			}

			System.out.println("[PK-TEST] ==================== PARKOUR TEST REPORT ====================");
			for (String r : report) System.out.println("[PK-TEST] " + r);
		}
	}

	/** Random course with jumps a player can make (late = standing starts, so a bit shorter). */
	private static List<int[]> random(long seed, int n, boolean late) {
		Random r = new Random(seed);
		List<int[]> out = new ArrayList<>();
		int heading = 0, tries = 0; // 0:+x 1:+z 2:-x 3:-z
		for (int i = 0; i < n; i++) {
			if (r.nextInt(6) == 0) heading = (heading + (r.nextBoolean() ? 1 : 3)) % 4;
			int dy = new int[]{-4, -3, -2, -1, 0, 0, 0, 1, 1}[r.nextInt(9)];
			int maxF = dy == 1 ? 3 : (dy == 0 ? 4 : (dy >= -2 ? 5 : 4));
			if (late) maxF = Math.min(maxF, dy == 1 ? 3 : 4);
			int f = 1 + r.nextInt(maxF);
			int side = r.nextInt(3) - 1;
			if (f == 1 && side == 0 && dy == 0) f = 2;   // (1 forward + lower = step down off the edge, allowed)
			if (Math.hypot(f, side) > maxF + 0.2) side = 0;
			int dx, dz;
			switch (heading) {
				case 0 -> { dx = f; dz = side; }
				case 1 -> { dx = side; dz = f; }
				case 2 -> { dx = -f; dz = side; }
				default -> { dx = side; dz = -f; }
			}
			int[] step = {dx, dy, dz};
			if (!fits(out, step)) {
				if (++tries > 60) break;          // boxed in: end the course here rather than make it ambiguous
				i--; heading = (heading + 1) % 4; continue;
			}
			tries = 0;
			out.add(step);
		}
		return out;
	}

	/** The next block must be the closest one from where you stand: no later block may come near an earlier one. */
	static boolean fits(List<int[]> jumps, int[] step) {
		List<int[]> pos = new ArrayList<>();
		int[] at = {0, 0, 0};
		pos.add(at.clone());
		for (int[] j : jumps) { at[0] += j[0]; at[1] += j[1]; at[2] += j[2]; pos.add(at.clone()); }
		int[] n = {at[0] + step[0], at[1] + step[1], at[2] + step[2]};
		for (int k = 0; k < pos.size() - 1; k++) {
			int[] a = pos.get(k), b = pos.get(k + 1);
			double next = Math.sqrt(sq(a, b));
			if (Math.sqrt(sq(a, n)) <= next + 1.0) return false;
		}
		return true;
	}

	private static int sq(int[] a, int[] b) {
		int x = a[0] - b[0], y = a[1] - b[1], z = a[2] - b[2];
		return x * x + y * y + z * z;
	}

	private void run(ClientGameTestContext ctx, TestServerContext server, String name, List<int[]> jumps, boolean late, int seed) {
		BlockPos start = origin.offset(0, 0, 120 * courseNo++);
		List<BlockPos> blocks = new ArrayList<>();
		blocks.add(start);
		BlockPos at = start;
		for (int[] j : jumps) {
			at = at.offset(j[0], j[1], j[2]);
			blocks.add(at);
		}
		Random rnd = new Random(seed * 31L);
		// clear the air around, place the course
		server.runOnServer(srv -> {
			var level = srv.overworld();
			for (int i = 0; i < blocks.size(); i++) {
				if (!late || i <= 1) level.setBlockAndUpdate(blocks.get(i), COLORS[i % COLORS.length].defaultBlockState());
			}
		});
		ctx.runOnClient(mc -> ParkourBot.BOT.setEnabled(false));
		server.runCommand(String.format("tp @a %d %d %d -90 20", start.getX(), start.getY() + 1, start.getZ()));
		server.runCommand(String.format("tp @a %.1f %d %.1f -90 20", start.getX() + 0.5, start.getY() + 1, start.getZ() + 0.5));
		ctx.waitTicks(20);
		ctx.runOnClient(mc -> ParkourBot.BOT.setEnabled(true));

		int reached = 0, t;
		java.util.Map<Integer, Integer> spawnAt = new java.util.HashMap<>(); // block index -> tick
		String fail = null;
		for (t = 0; t < 20 * 180; t++) {
			ctx.waitTick();
			Vec3 pos = ctx.computeOnClient(mc -> mc.player.position());
			boolean ground = ctx.computeOnClient(mc -> mc.player.onGround());
			int lowest = Math.min(blocks.get(reached).getY(), blocks.get(Math.min(reached + 1, blocks.size() - 1)).getY()) - 3;
			if (pos.y < lowest) {
				int[] j = jumps.get(Math.min(reached, jumps.size() - 1));
				String status = ctx.computeOnClient(mc -> ParkourBot.BOT.status());
				fail = "FELL after block " + reached + " (jump " + j[0] + "," + j[1] + "," + j[2] + ") last status: " + status;
				break;
			}
			if (ground) {
				for (int i = reached + 1; i < blocks.size(); i++) {
					BlockPos b = blocks.get(i);
					if (Math.abs(pos.y - (b.getY() + 1)) < 0.01 && pos.x > b.getX() - 0.3 && pos.x < b.getX() + 1.3
							&& pos.z > b.getZ() - 0.3 && pos.z < b.getZ() + 1.3) {
						if (i > reached + 1) {
							fail = "SKIPPED block " + (reached + 1) + " (jumped to a farther one)";
						}
						reached = i;
						if (late && i + 1 < blocks.size()) {
							if (i + 2 < blocks.size() && rnd.nextInt(3) == 0) {
								// out of order: the farther block shows up first, the close one a bit later
								spawnAt.putIfAbsent(i + 2, t);
								spawnAt.putIfAbsent(i + 1, t + 5 + rnd.nextInt(11));
							} else {
								spawnAt.putIfAbsent(i + 1, t + rnd.nextInt(11)); // 0 - 0.5 s later
							}
						}
						if (late && i >= 2) {
							BlockPos old = blocks.get(i - 2);
							server.runOnServer(srv -> srv.overworld().setBlockAndUpdate(old, Blocks.AIR.defaultBlockState()));
						}
						break;
					}
				}
			}
			if (fail != null) break;
			if (late) {
				final int now = t;
				for (var e : new ArrayList<>(spawnAt.entrySet())) {
					if (e.getValue() >= 0 && now >= e.getValue()) {
						BlockPos nb = blocks.get(e.getKey());
						Block color = COLORS[e.getKey() % COLORS.length];
						server.runOnServer(srv -> srv.overworld().setBlockAndUpdate(nb, color.defaultBlockState()));
						spawnAt.put(e.getKey(), -1);
					}
				}
			}
			if (reached == blocks.size() - 1) break;
		}
		int jumpsMade = ctx.computeOnClient(mc -> ParkourBot.BOT.jumps);
		ctx.runOnClient(mc -> ParkourBot.BOT.setEnabled(false));
		String result = String.format("%s: %s %d/%d blocks in %.1fs (%d jumps pressed)%s", name,
				reached == blocks.size() - 1 && fail == null ? "PASS" : "FAIL", reached, blocks.size() - 1, t / 20.0, jumpsMade,
				fail != null ? " - " + fail : (reached == blocks.size() - 1 ? "" : " - timed out, status: " + ctx.computeOnClient(mc -> ParkourBot.BOT.status())));
		report.add(result);
		System.out.println("[PK-TEST] " + result);
		// clean up
		server.runOnServer(srv -> {
			for (BlockPos b : blocks) srv.overworld().setBlockAndUpdate(b, Blocks.AIR.defaultBlockState());
		});
		ctx.waitTicks(5);
	}
}
