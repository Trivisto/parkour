package dev.parkourbot.test;

import dev.parkourbot.AdScheduleCheck;
import dev.parkourbot.ParkourBot;
import dev.parkourbot.TestHooks;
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
	/** Warp commands the bot sent (the test stands in for the server's /warp). */
	private final java.util.concurrent.atomic.AtomicInteger warpCalls = new java.util.concurrent.atomic.AtomicInteger();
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
			// PK_MODE=elite / turbo runs every course in that mode (default: the normal 1 s wait)
			final String mode = System.getenv("PK_MODE") == null ? "normal" : System.getenv("PK_MODE");
			ctx.runOnClient(mc -> {
				ParkourBot.BOT.elite = !mode.equals("normal");
				ParkourBot.BOT.turbo = mode.equals("turbo");
				ParkourBot.BOT.settleTicks = mode.equals("normal") ? 20 : 6;
			});
			report.add("mode: " + mode);
			ctx.runOnClient(mc -> TestHooks.ads(false, 60, 0, System::currentTimeMillis, msg -> {}));   // the ad test turns them on
			// auto-warp stays ON for every course: a regular course must never warp
			ctx.runOnClient(mc -> {
				ParkourBot.BOT.warp.on = true;
				ParkourBot.BOT.warp.sender = cmd -> warpCalls.incrementAndGet();
			});
			if (System.getenv("PK_TOTEM") != null) {
				totemTest(ctx, server);
				totemLagTest(ctx, server, 5);
				totemLagTest(ctx, server, 2);
				System.out.println("[PK-TEST] ==================== PARKOUR TEST REPORT ====================");
				for (String r : report) System.out.println("[PK-TEST] " + r);
				return;
			}
			if (System.getenv("PK_NEW") != null) {
				report.addAll(AdScheduleCheck.run());
				totemTest(ctx, server);
				totemLagTest(ctx, server, 5);
				totemLagTest(ctx, server, 2);
				adReplyTest(ctx, server);
				adTest(ctx, server);
				System.out.println("[PK-TEST] ==================== PARKOUR TEST REPORT ====================");
				for (String r : report) System.out.println("[PK-TEST] " + r);
				return;
			}
			if (System.getenv("PK_WARP") != null) {
				rewardTest(ctx, server);
				messageTest(ctx, server, true);
				messageTest(ctx, server, false);
				warpTest(ctx, server);
				System.out.println("[PK-TEST] ==================== PARKOUR TEST REPORT ====================");
				for (String r : report) System.out.println("[PK-TEST] " + r);
				return;
			}

			List<int[]> classic = List.of(
					new int[]{2, 0, 0}, new int[]{3, 0, 0}, new int[]{4, 0, 0}, new int[]{3, 1, 0}, new int[]{3, 0, 1},
					new int[]{2, 1, 2}, new int[]{4, -1, 0}, new int[]{1, 1, 0}, new int[]{3, 0, -2}, new int[]{4, 0, 0},
					new int[]{2, -2, 0}, new int[]{3, 1, 1}, new int[]{4, 0, 1}, new int[]{2, 0, 2}, new int[]{0, 1, 3},
					new int[]{0, 0, 4}, new int[]{-2, 0, 3}, new int[]{-3, -1, 2}, new int[]{-4, 0, 0}, new int[]{-3, 1, -1},
					new int[]{1, 1, 1}, new int[]{2, 0, 1}, new int[]{0, -3, 3}, new int[]{4, -1, 2}, new int[]{3, 0, 0});

			if (System.getenv("PK_ENDLESS") != null) {
				ctx.runOnClient(mc -> { ParkourBot.BOT.rewardEvery = 0; ParkourBot.BOT.rewardCap = 0; });   // no money messages here
				server.runCommand("effect clear @a saturation");
				server.runCommand("effect give @a hunger infinite 1 true");
				server.runCommand("item replace entity @a hotbar.0 with stone 64");
				server.runCommand("item replace entity @a inventory.5 with bread 64");
				ctx.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(0));
				endless(ctx, server, Integer.parseInt(System.getenv("PK_ENDLESS")), 7);
				System.out.println("[PK-TEST] ==================== PARKOUR TEST REPORT ====================");
				for (String r : report) System.out.println("[PK-TEST] " + r);
				return;
			}
			if (System.getenv("PK_CROWD") != null) {
				ctx.runOnClient(mc -> { ParkourBot.BOT.rewardEvery = 0; ParkourBot.BOT.rewardCap = 0; });
				String[] a = System.getenv("PK_CROWD").split(",");          // blocks, first seed, runs, other players, lag 0/1
				for (int i = 0; i < Integer.parseInt(a[2]); i++)
					crowd(ctx, server, Integer.parseInt(a[0]), Integer.parseInt(a[1]) + i, Integer.parseInt(a[3]), a[4].equals("1"), i);
				if (System.getenv("PK_HARD") == null) {
					System.out.println("[PK-TEST] ==================== PARKOUR TEST REPORT ====================");
					for (String r : report) System.out.println("[PK-TEST] " + r);
					return;
				}
			}
			if (System.getenv("PK_HARD") != null) {
				int ways = Integer.parseInt(System.getenv("PK_HARD"));                // how many of the 8 directions
				for (int m = 0; m < 4; m++) for (int side : new int[]{2, -2}) if (ways-- > 0) { hard(ctx, server, m, side); report.add("   " + ctx.computeOnClient(mc -> ParkourBot.BOT.lastHard)); }
				System.out.println("[PK-TEST] ==================== PARKOUR TEST REPORT ====================");
				for (String r : report) System.out.println("[PK-TEST] " + r);
				return;
			}
			if (System.getenv("PK_AHEAD") != null) {
				// like the real server: K blocks visible ahead, random layout (the next block isn't always the closest)
				ctx.runOnClient(mc -> { ParkourBot.BOT.rewardEvery = 0; ParkourBot.BOT.rewardCap = 0; });
				String[] a = System.getenv("PK_AHEAD").split(",");
				ahead(ctx, server, Integer.parseInt(a[0]), Integer.parseInt(a[1]), 11);
				System.out.println("[PK-TEST] ==================== PARKOUR TEST REPORT ====================");
				for (String r : report) System.out.println("[PK-TEST] " + r);
				return;
			}
			if (System.getenv("PK_HUNGER") != null) {
				// hungry: no saturation, food starts at 8, strong hunger drain, bread hidden in the inventory, stone in hand
				server.runCommand("effect clear @a saturation");
				server.runCommand("effect give @a hunger infinite 9 true");
				server.runCommand("item replace entity @a hotbar.0 with stone 64");
				server.runCommand("item replace entity @a inventory.5 with bread 32");
				server.runOnServer(srv -> srv.getPlayerList().getPlayers().forEach(pl -> pl.getFoodData().setFoodLevel(8)));
				ctx.runOnClient(mc -> mc.player.getInventory().setSelectedSlot(0));
				for (int seed = 1; seed <= 2; seed++) {
					run(ctx, server, "HUNGRY random #" + seed, random(seed, 40, false), false, seed);
				}
				int food = ctx.computeOnClient(mc -> mc.player.getFoodData().getFoodLevel());
				int stone = ctx.computeOnClient(mc -> mc.player.getInventory().getItem(0).getCount());
				int bread = ctx.computeOnClient(mc -> mc.player.getInventory().countItem(net.minecraft.world.item.Items.BREAD));
				report.add("hunger: food at end " + food + "/20, bread left " + bread + "/32, stone in hand " + stone + "/64 (64 = never placed a block)");
				System.out.println("[PK-TEST] ==================== PARKOUR TEST REPORT ====================");
				for (String r : report) System.out.println("[PK-TEST] " + r);
				return;
			}
			if (System.getenv("PK_ONLY") == null) {
				report.addAll(AdScheduleCheck.run());
				totemTest(ctx, server);
				totemLagTest(ctx, server, 5);
				totemLagTest(ctx, server, 2);
				adReplyTest(ctx, server);
				adTest(ctx, server);
			}
			rewardTest(ctx, server);
			messageTest(ctx, server, true);
			messageTest(ctx, server, false);
			warpTest(ctx, server);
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

	/**
	 * Like an infinite-parkour server: only the block you stand on and the one before it exist; the next block
	 * appears 0-0.5 s after you land, somewhere random but makeable; the oldest one is removed.
	 */
	private void endless(ClientGameTestContext ctx, TestServerContext server, int goal, long seed) {
		Random r = new Random(seed);
		BlockPos cur = origin.offset(0, 0, -200), prev = null;
		final BlockPos start = cur;
		server.runOnServer(srv -> srv.overworld().setBlockAndUpdate(start, Blocks.STONE.defaultBlockState()));
		server.runCommand(String.format("tp @a %.1f %d %.1f -90 20", start.getX() + 0.5, start.getY() + 1, start.getZ() + 0.5));
		ctx.waitTicks(20);
		ctx.runOnClient(mc -> ParkourBot.BOT.setEnabled(true));
		int heading = 0, made = 0, minFood = 20, t = 0;
		BlockPos next = null;
		int spawnAt = 0;
		String fail = null;
		long t0 = System.currentTimeMillis();
		while (made < goal) {
			if (next == null) {
				// pick the next block
				for (int tries = 0; tries < 100; tries++) {
					if (r.nextInt(6) == 0) heading = (heading + (r.nextBoolean() ? 1 : 3)) % 4;
					int dy = new int[]{-3, -2, -1, 0, 0, 0, 1, 1}[r.nextInt(8)];
					if (cur.getY() < origin.getY() - 30) dy = Math.max(dy, 0);
					if (cur.getY() > origin.getY() + 30) dy = Math.min(dy, 0);
					int maxF = dy == 1 ? 3 : 4;
					int f = 1 + r.nextInt(maxF), side = r.nextInt(3) - 1;
					if (f == 1 && dy >= 0) f = 2;
					if (Math.hypot(f, side) > maxF + 0.2) side = 0;
					int dx = heading == 0 ? f : heading == 2 ? -f : side, dz = heading == 1 ? f : heading == 3 ? -f : side;
					BlockPos c = cur.offset(dx, dy, dz);
					if (prev != null && (c.distSqr(prev) <= cur.distSqr(c) + 2 || Math.abs(c.getX() - prev.getX()) + Math.abs(c.getZ() - prev.getZ()) < 2)) continue;
					next = c;
					break;
				}
				if (next == null) { fail = "generator boxed in"; break; }
				spawnAt = t + r.nextInt(11);
			}
			if (t == spawnAt) {
				final BlockPos nb = next;
				final Block col = COLORS[made % COLORS.length];
				server.runOnServer(srv -> srv.overworld().setBlockAndUpdate(nb, col.defaultBlockState()));
			}
			ctx.waitTick();
			t++;
			Vec3 pos = ctx.computeOnClient(mc -> mc.player.position());
			boolean ground = ctx.computeOnClient(mc -> mc.player.onGround());
			minFood = Math.min(minFood, ctx.computeOnClient(mc -> mc.player.getFoodData().getFoodLevel()));
			if (pos.y < Math.min(cur.getY(), next.getY()) - 3) {
				String st = ctx.computeOnClient(mc -> ParkourBot.BOT.status());
				fail = "FELL going " + cur.toShortString() + " -> " + next.toShortString() + ", status: " + st;
				final String why = fail;
				ctx.runOnClient(mc -> ParkourBot.BOT.saveBlackbox("test: " + why));
				break;
			}
			if (t - spawnAt > 20 * 30) { fail = "stuck 30 s at " + cur.toShortString() + ", status: " + ctx.computeOnClient(mc -> ParkourBot.BOT.status()); break; }
			if (ground && t > spawnAt && Math.abs(pos.y - (next.getY() + 1)) < 0.01 && pos.x > next.getX() - 0.3 && pos.x < next.getX() + 1.3
					&& pos.z > next.getZ() - 0.3 && pos.z < next.getZ() + 1.3) {
				made++;
				if (prev != null) {
					final BlockPos old = prev;
					server.runOnServer(srv -> srv.overworld().setBlockAndUpdate(old, Blocks.AIR.defaultBlockState()));
				}
				prev = cur;
				cur = next;
				next = null;
				if (made % 50 == 0) System.out.println("[PK-TEST] endless: " + made + " blocks, food " + ctx.computeOnClient(mc -> mc.player.getFoodData().getFoodLevel()));
			}
		}
		ctx.runOnClient(mc -> ParkourBot.BOT.setEnabled(false));
		int bread = ctx.computeOnClient(mc -> mc.player.getInventory().countItem(net.minecraft.world.item.Items.BREAD));
		int stone = ctx.computeOnClient(mc -> mc.player.getInventory().getItem(0).getCount());
		report.add(String.format("ENDLESS: %s %d/%d blocks in %.1f game-min (%.1f real min), lowest food %d, bread eaten %d, stone %d/64%s",
				made >= goal ? "PASS" : "FAIL", made, goal, t / 1200.0, (System.currentTimeMillis() - t0) / 60000.0, minFood, 64 - bread, stone,
				fail != null ? " - " + fail : ""));
	}

	/**
	 * Auto-warp: a sky course that ends on land. The bot must notice it's off the parkour, "warp" (the test
	 * teleports it to a lobby), walk around a wall, a lava pool and over a step to the gold pressure plate (not
	 * the stone one next to the warp spot), get sent to the start by the plate, and do the course again.
	 */
	private void warpTest(ClientGameTestContext ctx, TestServerContext server) {
		BlockPos L = origin.offset(400, -20, 0);                 // lobby floor centre
		BlockPos plate = L.offset(8, 1, 8);
		BlockPos decoy = L.offset(1, 1, -4);
		Vec3 warpSpot = new Vec3(L.getX() + 0.5, L.getY() + 1, L.getZ() - 5 + 0.5);
		BlockPos S = origin.offset(400, 0, 40);                  // course start (sky)
		int[][] jumps = {{2, 0, 0}, {3, 0, 0}, {3, 1, 0}, {2, 0, 1}, {3, -1, 0}, {4, 0, 0}, {2, 0, 0}, {3, 0, 0}};
		List<BlockPos> course = new ArrayList<>();
		course.add(S);
		BlockPos at = S;
		for (int[] j : jumps) { at = at.offset(j[0], j[1], j[2]); course.add(at); }
		final BlockPos landStart = at.offset(3, 0, 0);
		final int landY = landStart.getY();
		server.runOnServer(srv -> {
			var lv = srv.overworld();
			var stone = Blocks.STONE.defaultBlockState();
			for (int x = -10; x <= 10; x++) for (int z = -10; z <= 10; z++) lv.setBlockAndUpdate(L.offset(x, 0, z), stone);
			for (int x = -10; x <= 6; x++) for (int y = 1; y <= 2; y++) lv.setBlockAndUpdate(L.offset(x, y, 3), stone);   // wall
			for (int x = 7; x <= 10; x++) lv.setBlockAndUpdate(L.offset(x, 1, 3), stone);                                 // step over the gap
			for (int x = 2; x <= 5; x++) for (int z = -2; z <= 0; z++) lv.setBlockAndUpdate(L.offset(x, 0, z), Blocks.LAVA.defaultBlockState());
			lv.setBlockAndUpdate(plate, Blocks.LIGHT_WEIGHTED_PRESSURE_PLATE.defaultBlockState());
			lv.setBlockAndUpdate(decoy, Blocks.STONE_PRESSURE_PLATE.defaultBlockState());
			for (int i = 0; i < course.size(); i++) lv.setBlockAndUpdate(course.get(i), COLORS[i % COLORS.length].defaultBlockState());
			for (int x = 0; x <= 9; x++) for (int z = -4; z <= 4; z++) lv.setBlockAndUpdate(landStart.offset(x, 0, z), Blocks.GRASS_BLOCK.defaultBlockState());
			lv.setBlockAndUpdate(landStart.offset(4, 1, 0), Blocks.DIRT.defaultBlockState());     // bumps on the land
			lv.setBlockAndUpdate(landStart.offset(6, 1, 2), Blocks.DIRT.defaultBlockState());
		});
		ctx.runOnClient(mc -> ParkourBot.BOT.setEnabled(false));
		server.runCommand(String.format("tp @a %.1f %d %.1f -90 20", S.getX() + 0.5, S.getY() + 1, S.getZ() + 0.5));
		ctx.waitTicks(20);
		int warps0 = warpCalls.get();
		ctx.runOnClient(mc -> ParkourBot.BOT.setEnabled(true));
		System.out.println("[PK-WARP] lobby " + L + " plate " + plate + " decoy " + decoy);
		int laps = 0, plates = 0, handled = warps0, lastTp = -100, t;
		boolean lapOpen = true;
		int readdAt = -1;                                     // lap 2: the first block shows up 2 s late
		String fail = null;
		for (t = 0; t < 20 * 150; t++) {
			ctx.waitTick();
			if (warpCalls.get() > handled) {                    // the bot asked to warp
				handled = warpCalls.get();
				server.runCommand(String.format("tp @a %.1f %.1f %.1f 0 20", warpSpot.x, warpSpot.y, warpSpot.z));
			}
			Vec3 pos = ctx.computeOnClient(mc -> mc.player.position());
			boolean ground = ctx.computeOnClient(mc -> mc.player.onGround());
			if (pos.y < L.getY() - 5) { fail = "FELL at " + String.format("%.1f %.1f %.1f", pos.x, pos.y, pos.z); break; }
			if (lavaTouched(ctx)) { fail = "walked into lava"; break; }
			BlockPos feet = BlockPos.containing(pos.x, pos.y + 0.01, pos.z);
			if (ground && feet.equals(decoy)) { fail = "went to the stone plate at " + pos; break; }
			if (ground && feet.equals(plate) && t - lastTp > 20) {   // the "server" starts the course
				plates++;
				lastTp = t;
				lapOpen = true;
				server.runCommand(String.format("tp @a %.1f %d %.1f -90 20", S.getX() + 0.5, S.getY() + 1, S.getZ() + 0.5));
				if (plates == 1) {
					// nothing clear in reach for 2 s (the first two blocks are missing): it must stand still
					server.runOnServer(srv -> {
						srv.overworld().setBlockAndUpdate(course.get(1), Blocks.AIR.defaultBlockState());
						srv.overworld().setBlockAndUpdate(course.get(2), Blocks.AIR.defaultBlockState());
					});
					readdAt = t + 40;
				}
			}
			if (readdAt > 0 && t > lastTp + 5 && t < readdAt
					&& (Math.hypot(pos.x - (S.getX() + 0.5), pos.z - (S.getZ() + 0.5)) > 0.75 || Math.abs(pos.y - (S.getY() + 1)) > 0.3)) {
				fail = "left the start before a clear parkour block was there";
				break;
			}
			if (t == readdAt) {
				server.runOnServer(srv -> {
					srv.overworld().setBlockAndUpdate(course.get(1), COLORS[1].defaultBlockState());
					srv.overworld().setBlockAndUpdate(course.get(2), COLORS[2].defaultBlockState());
				});
				readdAt = -1;
			}
			if (ground && lapOpen && Math.abs(pos.y - (landY + 1)) < 0.01 && pos.x > landStart.getX() - 0.3 && pos.x < landStart.getX() + 10.3) {
				laps++;
				lapOpen = false;
			}
			if (laps >= 3) break;
			if (!ctx.computeOnClient(mc -> ParkourBot.BOT.enabled)) { fail = "bot turned itself off"; break; }
		}
		String st = ctx.computeOnClient(mc -> ParkourBot.BOT.status());
		ctx.runOnClient(mc -> ParkourBot.BOT.setEnabled(false));
		int warps = warpCalls.get() - warps0;
		boolean pass = fail == null && laps >= 3 && plates >= 2;
		report.add(String.format("AUTO-WARP: %s %d laps, %d warps, %d plate presses in %.1fs%s", pass ? "PASS" : "FAIL", laps, warps, plates, t / 20.0,
				fail != null ? " - " + fail + ", status: " + st : (pass ? "" : " - timed out, status: " + st)));
		System.out.println("[PK-TEST] " + report.get(report.size() - 1));
		server.runOnServer(srv -> {
			var lv = srv.overworld();
			for (int x = -10; x <= 10; x++) for (int z = -10; z <= 10; z++) for (int y = 0; y <= 2; y++) lv.setBlockAndUpdate(L.offset(x, y, z), Blocks.AIR.defaultBlockState());
			for (BlockPos b : course) lv.setBlockAndUpdate(b, Blocks.AIR.defaultBlockState());
			for (int x = 0; x <= 9; x++) for (int z = -4; z <= 4; z++) for (int y = 0; y <= 1; y++) lv.setBlockAndUpdate(landStart.offset(x, y, z), Blocks.AIR.defaultBlockState());
		});
		ctx.waitTicks(5);
	}

	/**
	 * The server pays "You receive +$5000" every few blocks. Set to warp after 8 blocks without pay: the "server"
	 * pays at blocks 5 and 10 and then stops, so the bot must warp exactly when it lands on block 18.
	 */
	private void rewardTest(ClientGameTestContext ctx, TestServerContext server) {
		BlockPos S = origin.offset(-300, 0, 0);
		List<BlockPos> blocks = new ArrayList<>();
		for (int i = 0; i <= 24; i++) blocks.add(S.offset(3 * i, 0, 0));
		server.runOnServer(srv -> { for (int i = 0; i < blocks.size(); i++) srv.overworld().setBlockAndUpdate(blocks.get(i), COLORS[i % COLORS.length].defaultBlockState()); });
		ctx.runOnClient(mc -> ParkourBot.BOT.setEnabled(false));
		server.runCommand(String.format("tp @a %.1f %d %.1f -90 20", S.getX() + 0.5, S.getY() + 1, S.getZ() + 0.5));
		ctx.waitTicks(20);
		ctx.runOnClient(mc -> { ParkourBot.BOT.rewardEvery = 8; ParkourBot.BOT.setEnabled(true); });
		int w0 = warpCalls.get(), reached = 0, warpedAt = -1, t;
		String fail = null;
		for (t = 0; t < 20 * 60; t++) {
			ctx.waitTick();
			Vec3 pos = ctx.computeOnClient(mc -> mc.player.position());
			boolean ground = ctx.computeOnClient(mc -> mc.player.onGround());
			if (pos.y < S.getY() - 3) { fail = "FELL after block " + reached; break; }
			if (ground) {
				for (int i = reached + 1; i < blocks.size(); i++) {
					BlockPos b = blocks.get(i);
					if (Math.abs(pos.y - (b.getY() + 1)) < 0.01 && Math.abs(pos.x - (b.getX() + 0.5)) < 0.8 && Math.abs(pos.z - (b.getZ() + 0.5)) < 0.8) {
						reached = i;
						if (i == 5 || i == 10) server.runCommand("tellraw @a \"You've reached " + i + " blocks. You receive +$5000 to your account\"");
						break;
					}
				}
			}
			if (warpCalls.get() > w0) { warpedAt = reached; break; }
		}
		ctx.runOnClient(mc -> { ParkourBot.BOT.setEnabled(false); ParkourBot.BOT.rewardEvery = 100; });
		boolean pass = fail == null && warpedAt == 18;
		report.add(String.format("REWARD CHECK: %s warped at block %d (expected 18)%s", pass ? "PASS" : "FAIL", warpedAt, fail != null ? " - " + fail : ""));
		System.out.println("[PK-TEST] " + report.get(report.size() - 1));
		server.runOnServer(srv -> { for (BlockPos b : blocks) srv.overworld().setBlockAndUpdate(b, Blocks.AIR.defaultBlockState()); });
		ctx.waitTicks(5);
	}

	/**
	 * cap = true: the cap is 10 blocks; the "server" pays at 5 and 10, so the bot must warp right after the
	 * block-10 message. cap = false: the "server" says "You lost" at block 3: warp at once, black box saved.
	 */
	private void messageTest(ClientGameTestContext ctx, TestServerContext server, boolean cap) {
		BlockPos S = origin.offset(-300, 0, cap ? 60 : 120);
		List<BlockPos> blocks = new ArrayList<>();
		for (int i = 0; i <= 16; i++) blocks.add(S.offset(3 * i, 0, 0));
		server.runOnServer(srv -> { for (int i = 0; i < blocks.size(); i++) srv.overworld().setBlockAndUpdate(blocks.get(i), COLORS[i % COLORS.length].defaultBlockState()); });
		ctx.runOnClient(mc -> ParkourBot.BOT.setEnabled(false));
		server.runCommand(String.format("tp @a %.1f %d %.1f -90 20", S.getX() + 0.5, S.getY() + 1, S.getZ() + 0.5));
		ctx.waitTicks(20);
		java.nio.file.Path box = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("parkourbot-blackbox");
		long boxesBefore = countFiles(box);
		ctx.runOnClient(mc -> { ParkourBot.BOT.rewardCap = cap ? 10 : 2000; ParkourBot.BOT.setEnabled(true); });
		int w0 = warpCalls.get(), reached = 0, sentAt = -1, warpTick = -1, t;
		String fail = null;
		for (t = 0; t < 20 * 40; t++) {
			ctx.waitTick();
			Vec3 pos = ctx.computeOnClient(mc -> mc.player.position());
			boolean ground = ctx.computeOnClient(mc -> mc.player.onGround());
			if (pos.y < S.getY() - 3) { fail = "FELL after block " + reached; break; }
			if (ground) {
				for (int i = reached + 1; i < blocks.size(); i++) {
					BlockPos b = blocks.get(i);
					if (Math.abs(pos.y - (b.getY() + 1)) < 0.01 && Math.abs(pos.x - (b.getX() + 0.5)) < 0.8 && Math.abs(pos.z - (b.getZ() + 0.5)) < 0.8) {
						reached = i;
						if (cap && (i == 5 || i == 10)) {
							server.runCommand("tellraw @a \"You've reached " + i + " blocks. You receive +$" + i + "000 to your account\"");
							if (i == 10) sentAt = t;
						}
						if (!cap && i == 3) {
							server.runCommand("tellraw @a \"You lost with a score of 3 blocks. (Your record: 2486)\"");
							sentAt = t;
						}
						break;
					}
				}
			}
			if (warpCalls.get() > w0) { warpTick = t; break; }
		}
		ctx.runOnClient(mc -> { ParkourBot.BOT.setEnabled(false); ParkourBot.BOT.rewardCap = 2000; });
		long boxesAfter = countFiles(box);
		String name = cap ? "CAP 10" : "YOU LOST";
		boolean pass = fail == null && sentAt >= 0 && warpTick >= sentAt && warpTick - sentAt <= 5 && (cap || boxesAfter > boxesBefore);
		report.add(String.format("%s: %s message at tick %d, warp at tick %d%s%s", name, pass ? "PASS" : "FAIL", sentAt, warpTick,
				cap ? "" : ", black box files " + boxesBefore + " -> " + boxesAfter, fail != null ? " - " + fail : ""));
		System.out.println("[PK-TEST] " + report.get(report.size() - 1));
		server.runOnServer(srv -> { for (BlockPos b : blocks) srv.overworld().setBlockAndUpdate(b, Blocks.AIR.defaultBlockState()); });
		ctx.waitTicks(5);
	}

	private void result(String name, boolean pass, String details) {
		report.add(name + ": " + (pass ? "PASS " : "FAIL ") + details);
		System.out.println("[PK-TEST] " + report.get(report.size() - 1));
	}

	private static void command(ClientGameTestContext ctx, String cmd) {
		ctx.runOnClient(mc -> mc.player.connection.sendCommand(cmd));
	}

	private static String offhand(ClientGameTestContext ctx) {
		return ctx.computeOnClient(mc -> mc.player.getOffhandItem().getItem().toString().replace("minecraft:", ""));
	}

	private static boolean serverTotem(TestServerContext server) {
		return server.computeOnServer(srv -> srv.getPlayerList().getPlayers().get(0).getOffhandItem().is(net.minecraft.world.item.Items.TOTEM_OF_UNDYING));
	}

	/**
	 * A slow connection: the click that puts the next totem in is still on its way when an older inventory (offhand
	 * empty) comes in. Once the click arrives the totem must stay in the offhand on the SERVER, that's what saves you.
	 */
	private void totemLagTest(ClientGameTestContext ctx, TestServerContext server, int totems) {
		server.runCommand("clear @a");
		server.runCommand("effect clear @a resistance");
		BlockPos S = origin.offset(-300, 0, 300);
		server.runOnServer(srv -> srv.overworld().setBlockAndUpdate(S, Blocks.STONE.defaultBlockState()));
		server.runCommand(String.format("tp @a %.1f %d %.1f", S.getX() + 0.5, S.getY() + 1, S.getZ() + 0.5));
		for (int i = 0; i < totems; i++) server.runCommand("item replace entity @a inventory." + (3 + i) + " with totem_of_undying");
		ctx.waitTicks(10);
		command(ctx, "autototem on");
		ctx.waitTicks(30);
		int empty = 0, rounds = 0, held = 0;
		for (int left = totems - 1; left > 0; left--, rounds++) {
			server.runOnServer(srv -> LateClicks.hold = true);
			server.runCommand("damage @p 1000 minecraft:magic");
			ctx.waitTicks(4);
			server.runOnServer(srv -> srv.getPlayerList().getPlayers().get(0).inventoryMenu.sendAllDataToRemote());
			ctx.waitTicks(3);
			held += server.computeOnServer(srv -> LateClicks.release());
			for (int t = 0; t < 60; t++) {
				ctx.waitTick();
				if (!serverTotem(server)) empty++;
			}
		}
		boolean alive = server.computeOnServer(srv -> srv.getPlayerList().getPlayers().get(0).isAlive());
		command(ctx, "autototem off");
		result("AUTO TOTEM WITH LAG, " + totems + " totems", held == rounds && empty == 0 && alive,
				rounds + " times, " + held + " late clicks, " + empty + " ticks without a totem after it arrived, alive " + alive);
		server.runCommand("clear @a");
		server.runCommand("effect give @a resistance infinite 255 true");
		server.runCommand("effect give @a saturation infinite 255 true");
		server.runOnServer(srv -> srv.overworld().setBlockAndUpdate(S, Blocks.AIR.defaultBlockState()));
	}

	/** Really dies 4 times with 4 totems (one of them in the hotbar), then runs out, then /autototem off. */
	private void totemTest(ClientGameTestContext ctx, TestServerContext server) {
		server.runCommand("clear @a");
		server.runCommand("effect clear @a resistance");
		BlockPos S = origin.offset(-300, 0, 300);
		server.runOnServer(srv -> srv.overworld().setBlockAndUpdate(S, Blocks.STONE.defaultBlockState()));
		server.runCommand(String.format("tp @a %.1f %d %.1f", S.getX() + 0.5, S.getY() + 1, S.getZ() + 0.5));
		server.runCommand("item replace entity @a weapon.offhand with shield");
		for (int i : new int[]{3, 9, 20}) server.runCommand("item replace entity @a inventory." + i + " with totem_of_undying");
		server.runCommand("item replace entity @a hotbar.4 with totem_of_undying");
		ctx.waitTicks(10);
		boolean offByDefault = offhand(ctx).equals("shield");
		command(ctx, "autototem on");
		ctx.waitTicks(3);
		boolean equipped = offhand(ctx).equals("totem_of_undying");
		boolean shieldKept = ctx.computeOnClient(mc -> mc.player.getInventory().countItem(net.minecraft.world.item.Items.SHIELD)) == 1;
		int slowest = 0;
		boolean alive = true;
		for (int i = 0; i < 4; i++) {
			server.runCommand("damage @p 1000 minecraft:magic");
			int t = 0, left = 3 - i;
			while (t < 40 && !ctx.computeOnClient(mc -> mc.player.getInventory().countItem(net.minecraft.world.item.Items.TOTEM_OF_UNDYING) == left
					&& (left == 0 || mc.player.getOffhandItem().is(net.minecraft.world.item.Items.TOTEM_OF_UNDYING)))) { ctx.waitTick(); t++; }
			slowest = Math.max(slowest, t);
			// the server must agree that it's there
			boolean serverOk = server.computeOnServer(srv -> srv.getPlayerList().getPlayers().get(0).isAlive());
			alive &= serverOk;
			ctx.waitTicks(25);
			boolean serverHand = server.computeOnServer(srv -> srv.getPlayerList().getPlayers().get(0).getOffhandItem().is(net.minecraft.world.item.Items.TOTEM_OF_UNDYING));
			alive &= serverHand == (left > 0);
		}
		int used = ctx.computeOnClient(mc -> ParkourBot.TOTEM.used);
		server.runCommand("give @a totem_of_undying");
		ctx.waitTicks(5);
		boolean refilled = offhand(ctx).equals("totem_of_undying");
		command(ctx, "autototem off");
		server.runCommand("item replace entity @a weapon.offhand with air");
		server.runCommand("give @a totem_of_undying");
		ctx.waitTicks(10);
		boolean off = offhand(ctx).equals("air");
		result("AUTO TOTEM", offByDefault && equipped && shieldKept && alive && slowest <= 5 && used == 4 && refilled && off,
				"off at first " + offByDefault + ", equips " + equipped + ", shield kept " + shieldKept + ", survived 4 deaths " + alive + ", next totem in within " + slowest
						+ " ticks, counted " + used + " used, picks up a new one " + refilled + ", off works " + off);
		server.runCommand("clear @a");
		server.runCommand("effect give @a resistance infinite 255 true");
		server.runCommand("effect give @a saturation infinite 255 true");
		server.runOnServer(srv -> srv.overworld().setBlockAndUpdate(S, Blocks.AIR.defaultBlockState()));
	}

	/** What the server and players say after an ad: cooldown, a join request, a player pretending to be the server, a mute. */
	private void adReplyTest(ClientGameTestContext ctx, TestServerContext server) {
		final long[] now = {1_790_000_000_000L};
		List<String> said = new ArrayList<>();
		ctx.runOnClient(mc -> TestHooks.ads(true, 60, 0, () -> now[0], msg -> { said.add(msg); mc.player.connection.sendChat(msg); }));
		command(ctx, "clanad now");
		ctx.waitTicks(5);
		boolean echoed = said.size() == 1 && ctx.computeOnClient(mc -> TestHooks.seen()) == 1;
		long before = ctx.computeOnClient(mc -> TestHooks.secondsLeft());
		server.runCommand("tellraw @a \"[*] Please wait 4 sec before sending a message again.\"");
		ctx.waitTicks(3);
		long after = ctx.computeOnClient(mc -> TestHooks.secondsLeft());
		server.runCommand("tellraw @a \"[*] Player Bob_12 has applied to join your clan.\"");
		ctx.waitTicks(3);
		int applied = ctx.computeOnClient(mc -> TestHooks.applied());
		lineTest(ctx, server, now, said);
		server.runCommand("tellraw @a \"Solaris [Member] Joker  \u21e8 You are muted!\"");
		ctx.waitTicks(3);
		boolean notFooled = ctx.computeOnClient(mc -> ParkourBot.BOT.ads.on);
		server.runCommand("tellraw @a \"You are muted!\"");
		ctx.waitTicks(3);
		boolean stopped = !ctx.computeOnClient(mc -> ParkourBot.BOT.ads.on);
		String longest = ctx.computeOnClient(mc -> TestHooks.longest());
		result("AD REPLIES", echoed && before == 60 && after == 6 && applied == 1 && notFooled && stopped && longest.length() <= 256,
				"seen in chat " + echoed + ", next in " + before + " s, after \"wait 4 sec\" in " + after + " s, join requests counted " + applied
						+ ", ignores a player's fake mute " + notFooled + ", stops when muted " + stopped + ", longest message " + longest.length() + " characters");
	}

	/** Answering someone who asks for a clan, and picking lines: /clanad use, toggle (also by clicking) and say. */
	private void lineTest(ClientGameTestContext ctx, TestServerContext server, long[] now, List<String> said) {
		List<String> bad = new ArrayList<>();
		java.util.function.Supplier<String> next = () -> {
			now[0] += 61_000;
			int n = said.size();
			command(ctx, "clanad now");
			ctx.waitTicks(4);
			return said.size() == n ? "nothing" : said.get(said.size() - 1);
		};
		server.runCommand("tellraw @a \"[Member] ~Bob_12  \u21e8 which clan has a totem farm?\"");
		ctx.waitTicks(3);
		now[0] -= 30_000;                                      // it's his turn half a minute later
		String s = next.get();
		if (!s.startsWith("Bob_12 ") || !s.endsWith("/c join Void_Warriors")) bad.add("no answer to a player who asks: " + s);
		if (next.get().contains("Bob_12")) bad.add("answered twice");
		List<String> all = ctx.computeOnClient(mc -> TestHooks.lines());
		command(ctx, "clanad use 3");
		for (int i = 0; i < 2; i++) if (!(s = next.get()).equals(all.get(2))) bad.add("use 3 said: " + s);
		ctx.runOnClient(mc -> mc.player.connection.sendUnattendedCommand("clanad toggle 3", null));   // what a click on [ON] does
		ctx.waitTicks(2);
		if (!(s = next.get()).equals("nothing")) bad.add("all off, but said: " + s);
		command(ctx, "clanad say 5");
		ctx.waitTicks(4);
		if (!said.get(said.size() - 1).equals(all.get(4))) bad.add("say 5 said: " + said.get(said.size() - 1));
		command(ctx, "clanad use 1 4 7");
		ctx.waitTicks(2);
		java.util.Set<String> three = new java.util.HashSet<>();
		for (int i = 0; i < 6; i++) three.add(next.get());
		if (!three.equals(java.util.Set.of(all.get(0), all.get(3), all.get(6)))) bad.add("use 1 4 7 said: " + three);
		if (ctx.computeOnClient(mc -> TestHooks.linesAfterReload()) != 3) bad.add("choice not saved");
		command(ctx, "clanad use all");
		ctx.waitTicks(2);
		if (ctx.computeOnClient(mc -> TestHooks.linesAfterReload()) != 10) bad.add("use all");
		result("CHOOSING LINES", bad.isEmpty(), bad.isEmpty() ? "answers askers once, use / toggle by click / say / use all work and are saved" : bad.toString());
	}

	/** Courses with an ad every 5 s (much more often than in real use): each one must be said standing still, and no block missed. */
	private void adTest(ClientGameTestContext ctx, TestServerContext server) {
		boolean[] old = ctx.computeOnClient(mc -> new boolean[]{ParkourBot.BOT.elite, ParkourBot.BOT.turbo});
		int oldWait = ctx.computeOnClient(mc -> ParkourBot.BOT.settleTicks);
		String[] modes = {"elite", "normal", "turbo", "turbo duo 1", "turbo duo 2"};
		for (int i = 0, seed = 40, retries = 0; i < modes.length; i++, seed++) {
			String mode = modes[i];
			int duo = mode.endsWith("1") ? 1 : mode.endsWith("2") ? 2 : 0;
			List<String> bad = new ArrayList<>(), said = new ArrayList<>();
			List<Long> at = new ArrayList<>();
			ctx.runOnClient(mc -> {
				ParkourBot.BOT.elite = !mode.equals("normal");
				ParkourBot.BOT.turbo = mode.startsWith("turbo");
				ParkourBot.BOT.settleTicks = mode.equals("normal") ? 20 : 6;
				TestHooks.ads(true, 5, duo, () -> mc.level.getGameTime() * 50, msg -> {
					Vec3 v = mc.player.getDeltaMovement();
					if (!mc.player.onGround() || Math.hypot(v.x, v.z) > 0.03) bad.add("moving at ad " + (said.size() + 1));
					if (!said.isEmpty() && said.get(said.size() - 1).equals(msg)) bad.add("same text twice");
					said.add(msg);
					at.add(mc.level.getGameTime() * 50);
					mc.player.connection.sendChat(msg);
				});
			});
			boolean late = i == 1;
			int before = report.size();
			run(ctx, server, "ads, " + mode + (late ? ", blocks load late" : ""), random(seed, mode.equals("normal") ? 20 : 40, late), late, seed);
			boolean course = report.get(before).contains(": PASS");
			if (!course && retries < 4) {
				// is it the ads, or can't the bot do this course at all? Same course without them:
				ctx.runOnClient(mc -> TestHooks.ads(false, 60, 0, System::currentTimeMillis, msg -> {}));
				run(ctx, server, "same course without ads", random(seed, mode.equals("normal") ? 20 : 40, late), late, seed);
				if (!report.get(before + 1).contains(": PASS")) {
					retries++;
					i--;                                      // not the ads' fault: use another course
					continue;
				}
			}
			long minGap = Long.MAX_VALUE;
			for (int k = 0; k < at.size(); k++) {
				if (k > 0) minGap = Math.min(minGap, at.get(k) - at.get(k - 1));
				if (duo > 0 && Math.floorMod(at.get(k) - (duo - 1) * 2500L, 5000L) > 2250) bad.add("outside its turn");
			}
			if (at.size() > 1 && minGap < (duo == 0 ? 5000 : 2500)) bad.add("too soon after the last one");
			int seen = ctx.computeOnClient(mc -> TestHooks.seen());
			result("CLAN ADS " + mode, course && said.size() >= 3 && bad.isEmpty() && seen == said.size(),
					said.size() + " ads, " + seen + " seen in chat, at least " + minGap / 1000.0 + " s apart" + (bad.isEmpty() ? "" : ", problems " + bad));
		}
		ctx.runOnClient(mc -> {
			TestHooks.ads(false, 60, 0, System::currentTimeMillis, msg -> {});
			ParkourBot.BOT.elite = old[0];
			ParkourBot.BOT.turbo = old[1];
			ParkourBot.BOT.settleTicks = oldWait;
		});
	}

	private static long countFiles(java.nio.file.Path dir) {
		try (var f = java.nio.file.Files.list(dir)) { return f.count(); } catch (Exception e) { return 0; }
	}

	private static boolean lavaTouched(ClientGameTestContext ctx) {
		return ctx.computeOnClient(mc -> mc.player.isInLava() || mc.player.isOnFire());
	}

	/**
	 * Infinite-parkour server copy: k blocks are always placed ahead; landing on the next one adds a new block at
	 * the end and removes the one behind. Layout is random like a real generator: the next block is NOT always the
	 * closest one. Landing on any block but the next one counts as a skip (the server would end the run).
	 */
	private void ahead(ClientGameTestContext ctx, TestServerContext server, int goal, int k, long seed) {
		Random r = new Random(seed);
		java.util.ArrayDeque<BlockPos> line = new java.util.ArrayDeque<>();   // current block first, then the ones ahead
		BlockPos start = origin.offset(-600, 0, -600);
		line.add(start);
		int[] heading = {0};
		java.util.function.Supplier<BlockPos> gen = () -> {
			BlockPos last = line.peekLast();
			for (int tries = 0; tries < 200; tries++) {
				if (r.nextInt(5) == 0) heading[0] = (heading[0] + (r.nextBoolean() ? 1 : 3)) % 4;
				int dy = new int[]{-2, -1, 0, 0, 0, 1}[r.nextInt(6)];
				if (last.getY() < origin.getY() - 25) dy = Math.max(dy, 0);
				if (last.getY() > origin.getY() + 25) dy = Math.min(dy, 0);
				int maxF = dy == 1 ? 3 : 4;
				int f = 2 + r.nextInt(maxF - 1), side = r.nextInt(5) - 2;
				if (Math.hypot(f, side) > maxF + 0.3) continue;
				int h = heading[0];
				int dx = h == 0 ? f : h == 2 ? -f : side, dz = h == 1 ? f : h == 3 ? -f : side;
				BlockPos c = last.offset(dx, dy, dz);
				boolean ok = true;
				for (BlockPos o : line) {
					// no touching or stacking: keep 2 apart across, and never within 3 above/below another block's column
					int ax = Math.abs(o.getX() - c.getX()), az = Math.abs(o.getZ() - c.getZ()), ay = Math.abs(o.getY() - c.getY());
					if (ax <= 1 && az <= 1 && ay <= 3) { ok = false; break; }
				}
				if (ok) return c;
			}
			return null;
		};
		for (int i = 0; i < k; i++) line.add(gen.get());
		server.runOnServer(srv -> { int i = 0; for (BlockPos b : line) srv.overworld().setBlockAndUpdate(b, COLORS[i++ % COLORS.length].defaultBlockState()); });
		server.runCommand(String.format("tp @a %.1f %d %.1f -90 20", start.getX() + 0.5, start.getY() + 1, start.getZ() + 0.5));
		ctx.waitTicks(20);
		ctx.runOnClient(mc -> ParkourBot.BOT.setEnabled(true));
		int made = 0, t = 0, skips = 0, placed = k;
		BlockPos behind = null;
		String fail = null;
		long t0 = System.currentTimeMillis();
		int lastLand = 0;
		while (made < goal) {
			ctx.waitTick();
			t++;
			Vec3 pos = ctx.computeOnClient(mc -> mc.player.position());
			boolean ground = ctx.computeOnClient(mc -> mc.player.onGround());
			BlockPos cur = line.peekFirst();
			BlockPos[] arr = line.toArray(new BlockPos[0]);
			if (pos.y < Math.min(cur.getY(), arr[1].getY()) - 3) {
				fail = "FELL going " + cur.toShortString() + " -> " + arr[1].toShortString() + ", status: " + ctx.computeOnClient(mc -> ParkourBot.BOT.status());
				final String why = fail;
				ctx.runOnClient(mc -> ParkourBot.BOT.saveBlackbox("test: " + why));
				break;
			}
			if (t - lastLand > 20 * 20) { fail = "stuck 20 s, status: " + ctx.computeOnClient(mc -> ParkourBot.BOT.status()); break; }
			if (!ground) continue;
			for (int i = 1; i < arr.length; i++) {
				BlockPos b = arr[i];
				if (Math.abs(pos.y - (b.getY() + 1)) < 0.01 && pos.x > b.getX() - 0.3 && pos.x < b.getX() + 1.3 && pos.z > b.getZ() - 0.3 && pos.z < b.getZ() + 1.3) {
					if (i > 1) {
						fail = "SKIPPED: landed on block +" + i + " instead of the next one (" + arr[1].toShortString() + " -> " + b.toShortString() + ")";
						final String why = fail;
						ctx.runOnClient(mc -> ParkourBot.BOT.saveBlackbox("test: " + why));
						break;
					}
					made++;
					lastLand = t;
					final BlockPos old = behind;
					behind = line.pollFirst();
					BlockPos nb = gen.get();
					if (nb == null) { fail = "generator boxed in"; break; }
					line.addLast(nb);
					final int col = placed++;
					server.runOnServer(srv -> {
						if (old != null) srv.overworld().setBlockAndUpdate(old, Blocks.AIR.defaultBlockState());
						srv.overworld().setBlockAndUpdate(nb, COLORS[col % COLORS.length].defaultBlockState());
					});
					if (made % 100 == 0) System.out.println("[PK-TEST] ahead: " + made + " blocks");
					break;
				}
			}
			if (fail != null) break;
		}
		int chains = ctx.computeOnClient(mc -> ParkourBot.BOT.turboChains);
		int queue = ctx.computeOnClient(mc -> ParkourBot.BOT.queueOrder);
		ctx.runOnClient(mc -> ParkourBot.BOT.setEnabled(false));
		report.add(String.format("AHEAD k=%d: %s %d/%d blocks in %.1fs (%.2f blocks/s, %d turbo chains, spawn order used %d times)%s", k, made >= goal ? "PASS" : "FAIL", made, goal,
				t / 20.0, made / (t / 20.0), chains, queue, fail != null ? " - " + fail : ""));
		System.out.println("[PK-TEST] " + report.get(report.size() - 1));
	}

	/** The jumps MinePeak really makes, from recordings: {forward, side, up, how often}. */
	private static final int[][] SHAPES = {{2, 1, 1, 30}, {4, 1, 0, 29}, {3, 0, 1, 25}, {3, 1, 0, 24}, {2, 0, 1, 23}, {4, 0, -1, 22}, {4, 0, 0, 18}, {3, 0, 0, 17},
			{4, 1, -1, 16}, {3, 1, -1, 14}, {3, 0, -1, 10}, {3, 1, 1, 9}, {3, 2, -1, 8}, {4, 2, -1, 7}, {4, 2, 0, 7}, {3, 2, 1, 5}, {2, 2, 1, 3}, {4, 2, 1, 2}};

	/** Somebody's course: the current block first, then the ones ahead. */
	private static final class Line {
		final java.util.ArrayDeque<BlockPos> blocks = new java.util.ArrayDeque<>();
		int heading;
		BlockPos behind;
		int nextMove;
	}

	private BlockPos jumpFrom(Random r, Line l, java.util.Collection<BlockPos> taken, int minY, int maxY) {
		BlockPos last = l.blocks.peekLast();
		for (int tries = 0; tries < 300; tries++) {
			if (r.nextInt(12) == 0) l.heading = (l.heading + (r.nextBoolean() ? 1 : 3)) % 4;
			int n = r.nextInt(269), k = 0;
			while (n >= SHAPES[k][3]) n -= SHAPES[k++][3];
			int f = SHAPES[k][0], side = r.nextBoolean() ? SHAPES[k][1] : -SHAPES[k][1], dy = SHAPES[k][2], h = l.heading;
			if (last.getY() + dy < minY || last.getY() + dy > maxY) continue;
			BlockPos c = last.offset(h == 0 ? f : h == 2 ? -f : side, dy, h == 1 ? f : h == 3 ? -f : side);
			boolean ok = true;
			for (BlockPos o : taken)
				if (Math.abs(o.getX() - c.getX()) <= 1 && Math.abs(o.getZ() - c.getZ()) <= 1 && Math.abs(o.getY() - c.getY()) <= 4) { ok = false; break; }
			if (ok) return c;
		}
		return null;
	}

	/**
	 * MinePeak as recorded: 4 blocks ahead; a few ticks after a landing the server removes the block behind and adds one
	 * at the end. Other players run their own courses right through ours. With lag, the server stops for 1 to 3 s now and
	 * then and gets all our moves at once afterwards: more than 9 blocks in one go counts as teleporting.
	 */
	private void crowd(ClientGameTestContext ctx, TestServerContext server, int goal, long seed, int others, boolean lag, int place) {
		Random r = new Random(seed);
		BlockPos start = origin.offset(-900, 0, -900 + 300 * place);
		int minY = origin.getY() - 12, maxY = origin.getY() + 12;
		Line me = new Line();
		me.blocks.add(start);
		List<Line> them = new ArrayList<>();
		java.util.function.Supplier<List<BlockPos>> taken = () -> {
			List<BlockPos> all = new ArrayList<>(me.blocks);
			if (me.behind != null) all.add(me.behind);
			for (Line l : them) { all.addAll(l.blocks); if (l.behind != null) all.add(l.behind); }
			return all;
		};
		for (int i = 0; i < 4; i++) me.blocks.add(jumpFrom(r, me, taken.get(), minY, maxY));
		List<BlockPos> put = new ArrayList<>(me.blocks), gone = new ArrayList<>();
		java.util.function.Consumer<ClientGameTestContext> send = c -> {
			List<BlockPos> a = List.copyOf(gone), b = List.copyOf(put);
			gone.clear();
			put.clear();
			if (a.isEmpty() && b.isEmpty()) return;
			server.runOnServer(srv -> {
				for (BlockPos x : a) srv.overworld().setBlockAndUpdate(x, Blocks.AIR.defaultBlockState());
				for (BlockPos x : b) srv.overworld().setBlockAndUpdate(x, COLORS[Math.floorMod(x.hashCode(), COLORS.length)].defaultBlockState());
				// (this server loses some block changes when it is overloaded: tell the player directly)
				for (var pl : srv.getPlayerList().getPlayers()) {
					for (BlockPos x : a) pl.connection.send(new net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket(srv.overworld(), x));
					for (BlockPos x : b) pl.connection.send(new net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket(srv.overworld(), x));
				}
			});
		};
		send.accept(ctx);
		server.runCommand(String.format("tp @a %.1f %d %.1f -90 20", start.getX() + 0.5, start.getY() + 1, start.getZ() + 0.5));
		ctx.waitTicks(30);
		for (int i = 0; i < 40; i++) {                       // the course has to be there before we start
			List<BlockPos> first = List.copyOf(me.blocks);
			if (ctx.computeOnClient(mc -> first.stream().noneMatch(b -> mc.level.getBlockState(b).isAir()))) break;
			put.addAll(first);
			send.accept(ctx);
			ctx.waitTicks(10);
		}
		ctx.runOnClient(mc -> { ParkourBot.BOT.setEnabled(true); });
		final long t0 = System.currentTimeMillis();
		int crowded = 0, misses = 0, pauses = 0;
		boolean missedOne = false, seesEarly = false;
		int earlies = 0;
		double lastY = 1e9;
		int made = 0, t = 0, lastLand = 0, stallUntil = -1, nextStall = lag ? 200 + r.nextInt(300) : Integer.MAX_VALUE, stalls = 0;
		Vec3 stallPos = null;
		String fail = null;
		java.util.ArrayDeque<Integer> react = new java.util.ArrayDeque<>();   // ticks at which the server reacts to our landings
		int serverAt = 0, at = 0;                                              // landings the server knows about / really made
		List<BlockPos> path = new ArrayList<>(me.blocks);
		while (made < goal && fail == null) {
			ctx.waitTick();
			t++;
			Vec3 pos = ctx.computeOnClient(mc -> mc.player.position());
			boolean ground = ctx.computeOnClient(mc -> mc.player.onGround());
			for (Line l : them) for (BlockPos b : l.blocks) if (Math.abs(b.getX() - pos.x) <= 6 && Math.abs(b.getZ() - pos.z) <= 6 && Math.abs(b.getY() - pos.y) <= 5) { crowded++; break; }
			// where are we on our own course?
			if (ground) {
				for (int i = at + 1; i < path.size(); i++) {
					if (on(pos, path.get(i))) {
						if (i > at + 1) fail = "SKIPPED a block of its own";
						at = i;
						made++;
						if (t - lastLand > 100) pauses++;
						lastLand = t;
						react.add(t + 2 + r.nextInt(3));
						break;
					}
				}
				for (Line l : them) for (BlockPos b : l.blocks) if (on(pos, b) && !path.contains(b)) fail = "WRONG BLOCK: jumped onto another player's course";
			}
			BlockPos cur = path.get(at);
			if (pos.y < cur.getY() - 4) fail = "FELL from " + cur.toShortString() + " going to " + (at + 1 < path.size() ? path.get(at + 1).subtract(cur).toShortString() : "?");
			if (t - lastLand > 20 * 20) fail = "stuck 20 s";
			if (t - lastLand > 25 && t % 20 == 0) {              // the overloaded test server sometimes never sends a block: send them again
				List<BlockPos> again = List.copyOf(path.subList(at, path.size()));
				server.runOnServer(srv -> { for (BlockPos b : again) srv.overworld().getChunkSource().blockChanged(b); });
			}
			if (t - lastLand > 60 && ctx.computeOnClient(mc -> ParkourBot.BOT.status()).startsWith("warping")) {
				// which of our blocks are really there, for the server and for us?
				List<BlockPos> ahead = List.copyOf(path.subList(at, path.size()));
				String mine = ctx.computeOnClient(mc -> ahead.stream().map(b -> b.toShortString() + (mc.level.getBlockState(b).isAir() ? " AIR" : " ok")).toList().toString());
				String real = server.computeOnServer(srv -> ahead.stream().map(b -> srv.overworld().getBlockState(b).isAir() ? "AIR" : "ok").toList().toString());
				System.out.println("[PK-CROWD] gave up at " + pos + ", landing " + at + ", server knows " + serverAt + ", client " + mine + ", server " + real);
				fail = "gave up waiting for the next block";
			}
			if (fail != null) break;
			if (t % 400 == 0) {
				final String at0 = "crowd seed " + seed + " t=" + t + " made=" + made + " after " + (System.currentTimeMillis() - t0) / 1000 + " real s, stalls " + stalls + " | ";
				System.out.println("[PK-CROWD] " + at0 + ctx.computeOnClient(mc -> ParkourBot.BOT.status()));
			}
			// the server's side: like the real one, it often sees a landing a moment before the client does
			if (ground) seesEarly = r.nextInt(3) == 0;
			if (!ground && seesEarly && stallUntil < 0 && serverAt == at && at + 1 < path.size()) {
				BlockPos n = path.get(at + 1);
				double up = pos.y - (n.getY() + 1);
				if (up > 0 && up < 0.8 && pos.y < lastY && pos.x > n.getX() - 0.3 && pos.x < n.getX() + 1.3 && pos.z > n.getZ() - 0.3 && pos.z < n.getZ() + 1.3) {
					seesEarly = false;
					earlies++;
					serverAt++;
					BlockPos old = path.get(at);
					gone.add(old);
					me.blocks.remove(old);
					BlockPos nb = jumpFrom(r, me, taken.get(), minY, maxY);
					if (nb == null) { fail = "generator boxed in"; break; }
					me.blocks.addLast(nb);
					path.add(nb);
					put.add(nb);
				}
			}
			lastY = pos.y;
			if (t >= nextStall) {
				stallUntil = t + 20 + r.nextInt(41);
				nextStall = stallUntil + 200 + r.nextInt(300);
				stallPos = pos;
				stalls++;
			}
			if (stallUntil >= 0) {
				if (t < stallUntil) continue;
				stallUntil = -1;
				if (Math.hypot(pos.x - stallPos.x, pos.z - stallPos.z) > 10) { fail = "LAG: moved " + Math.round(Math.hypot(pos.x - stallPos.x, pos.z - stallPos.z)) + " blocks while the server was stuck"; break; }
			}
			while (!react.isEmpty() && react.peekFirst() <= t) {
				react.pollFirst();
				if (serverAt < at && at - serverAt < 2 && !missedOne && r.nextInt(60) == 0) { missedOne = true; misses++; continue; }   // notices it only with the next landing
				while (serverAt < at) {
					missedOne = false;
					serverAt++;
					BlockPos old = path.get(serverAt - 1);
					gone.add(old);
					me.blocks.remove(old);
					BlockPos nb = jumpFrom(r, me, taken.get(), minY, maxY);
					if (nb == null) { fail = "generator boxed in"; break; }
					me.blocks.addLast(nb);
					path.add(nb);
					put.add(nb);
				}
			}
			// the others: one jump every 12-15 ticks, starting again near us when they are far off
			while (them.size() < others) { Line l = new Line(); them.add(l); }
			for (Line l : them) {
				boolean far = !l.blocks.isEmpty() && l.blocks.peekFirst().distSqr(cur) > 24 * 24;
				if (l.blocks.isEmpty() && t < l.nextMove) continue;
				if (l.blocks.isEmpty() || far) {
					gone.addAll(l.blocks);
					if (l.behind != null) gone.add(l.behind);
					l.blocks.clear();
					l.behind = null;
					if (far) { l.nextMove = t + 60 + r.nextInt(300); continue; }
					BlockPos s = path.get(path.size() - 1).offset(r.nextInt(17) - 8, r.nextInt(5) - 2, r.nextInt(17) - 8);
					boolean ok = true;
					for (BlockPos o : taken.get()) if (Math.abs(o.getX() - s.getX()) <= 1 && Math.abs(o.getZ() - s.getZ()) <= 1) { ok = false; break; }
					if (!ok) continue;
					l.heading = r.nextInt(4);
					l.blocks.add(s);
					for (int i = 0; i < 4; i++) { BlockPos n = jumpFrom(r, l, taken.get(), minY - 6, maxY + 6); if (n == null) break; l.blocks.add(n); }
					put.addAll(l.blocks);
					l.nextMove = t + 12 + r.nextInt(4);
				} else if (t >= l.nextMove && l.blocks.size() > 1) {
					l.nextMove = t + 12 + r.nextInt(4);
					if (l.behind != null) gone.add(l.behind);
					l.behind = null;
					gone.add(l.blocks.pollFirst());
					BlockPos n = jumpFrom(r, l, taken.get(), minY - 6, maxY + 6);
					if (n != null) { l.blocks.addLast(n); put.add(n); }
				}
			}
			send.accept(ctx);
		}
		if (fail != null) {
			final String why = fail;
			ctx.runOnClient(mc -> ParkourBot.BOT.saveBlackbox("test: " + why));
		}
		ctx.runOnClient(mc -> ParkourBot.BOT.setEnabled(false));
		result("CROWD seed " + seed, made >= goal, String.format("%d/%d blocks in %.0fs (%.0f a minute), others near %d%% of the time, %d server stalls, %d missed and "+earlies+" early landings, %d pauses over 5 s%s", made, goal, t / 20.0, made / (t / 1200.0), 100 * crowded / t, stalls, misses, pauses, fail == null ? "" : " - " + fail));
		gone.addAll(taken.get());
		send.accept(ctx);
		ctx.waitTicks(5);
	}

	private static boolean on(Vec3 pos, BlockPos b) {
		return Math.abs(pos.y - (b.getY() + 1)) < 0.01 && pos.x > b.getX() - 0.3 && pos.x < b.getX() + 1.3 && pos.z > b.getZ() - 0.3 && pos.z < b.getZ() + 1.3;
	}

	/** The jump that ended the runs at 1561 and 1575 blocks: 4 across, 2 to the side, 1 up, coming from a normal jump. */
	private void hard(ClientGameTestContext ctx, TestServerContext server, int heading, int side) {
		int[][] flat = {{3, 0, 0}, {4, side, 1}, {3, 0, 1}, {2, 0, 0}, {4, side, 1}, {3, 0, 0}};
		List<int[]> jumps = new ArrayList<>();
		for (int[] j : flat) jumps.add(switch (heading) {
			case 0 -> new int[]{j[0], j[2], j[1]};
			case 1 -> new int[]{j[1], j[2], j[0]};
			case 2 -> new int[]{-j[0], j[2], j[1]};
			default -> new int[]{j[1], j[2], -j[0]};
		});
		run(ctx, server, "HARD JUMP way " + heading + " side " + side, jumps, false, 0);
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
		String only = System.getenv("PK_ONLY");
		if (only != null && !name.contains(only)) { courseNo++; return; }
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
		final int warpsBefore = warpCalls.get();
		ctx.runOnClient(mc -> ParkourBot.BOT.setEnabled(true));
		ctx.runOnClient(mc -> ParkourBot.BOT.debug = System.getenv("PK_TRACE") != null);

		int reached = 0, t;
		java.util.Map<Integer, Integer> spawnAt = new java.util.HashMap<>(); // block index -> tick
		String fail = null;
		int minFood = 20;
		for (t = 0; t < 20 * 180; t++) {
			ctx.waitTick();
			if (System.getenv("PK_STATUS") != null && t % 10 == 0) {
				final int tt = t, rr = reached;
				System.out.println("[PK-STATUS] " + name + " " + ctx.computeOnClient(mc -> String.format("t=%d reached=%d pos=%.3f,%.2f,%.3f yaw=%.0f sneak=%s screen=%s | %s", tt, rr,
						mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.player.getYRot(), mc.player.isShiftKeyDown(), mc.screen, ParkourBot.BOT.status())));
			}
			minFood = Math.min(minFood, ctx.computeOnClient(mc -> mc.player.getFoodData().getFoodLevel()));
			if (System.getenv("PK_TRACE") != null && reached >= 11) {
				final int rr = reached, tt = t;
				System.out.println("[PK-TRACE] " + ctx.computeOnClient(mc -> String.format("t=%d reached=%d pos=%.2f,%.2f,%.2f v=%.3f,%.3f,%.3f ground=%s keys[jump=%s up=%s used jump=%s fwd=%s spr=%s] target=%s next=%s | %s",
						tt, rr, mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.player.getDeltaMovement().x, mc.player.getDeltaMovement().y, mc.player.getDeltaMovement().z,
						mc.player.onGround(), mc.options.keyJump.isDown(), mc.options.keyUp.isDown(), mc.player.input.keyPresses.jump(), mc.player.input.keyPresses.forward(), mc.player.isSprinting(), ParkourBot.BOT.target() == null ? "-" : ParkourBot.BOT.target().toShortString() + " PRED " + ParkourBot.BOT.lastPredict + " BOX " + mc.player.getBoundingBox() + " CEIL " + java.util.stream.StreamSupport.stream(mc.level.getBlockCollisions(mc.player, mc.player.getBoundingBox().expandTowards(-0.3, 0.5, -0.1)).spliterator(), false).map(v -> v.bounds().toString()).toList(),
						blocks.get(Math.min(rr + 1, blocks.size() - 1)).toShortString(), ParkourBot.BOT.status())));
			}
			Vec3 pos = ctx.computeOnClient(mc -> mc.player.position());
			boolean ground = ctx.computeOnClient(mc -> mc.player.onGround());
			int lowest = Math.min(blocks.get(reached).getY(), blocks.get(Math.min(reached + 1, blocks.size() - 1)).getY()) - 3;
			if (pos.y < lowest) {
				int[] j = jumps.get(Math.min(reached, jumps.size() - 1));
				String status = ctx.computeOnClient(mc -> ParkourBot.BOT.status());
				fail = "FELL after block " + reached + " (jump " + j[0] + "," + j[1] + "," + j[2] + ") last status: " + status;
				final String why = name + ": " + fail;
				ctx.runOnClient(mc -> ParkourBot.BOT.saveBlackbox("test: " + why));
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
			if (fail == null && warpCalls.get() > warpsBefore) {
				fail = "WARPED on a regular course, status: " + ctx.computeOnClient(mc -> ParkourBot.BOT.status());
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
		int chains = ctx.computeOnClient(mc -> ParkourBot.BOT.turboChains);
		ctx.runOnClient(mc -> ParkourBot.BOT.turboChains = 0);
		ctx.runOnClient(mc -> ParkourBot.BOT.setEnabled(false));
		String result = String.format("%s: %s %d/%d blocks in %.1fs (%d jumps pressed, %d turbo chains, lowest food %d)%s", name,
				reached == blocks.size() - 1 && fail == null ? "PASS" : "FAIL", reached, blocks.size() - 1, t / 20.0, jumpsMade, chains, minFood,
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
