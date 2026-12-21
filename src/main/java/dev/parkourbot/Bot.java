package dev.parkourbot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The brain: finds the next block, then every tick tries out many possible inputs in the physics
 * simulation and does the one that lands closest to the middle of the next block.
 */
public final class Bot {
	public boolean enabled;
	public boolean debug;
	public String lastPredict = "";

	private final Minecraft mc = Minecraft.getInstance();

	private final Set<BlockPos> visited = new LinkedHashSet<>();
	private Set<BlockPos> platform = new HashSet<>();   // the block (or flat area) we stand on
	private BlockPos current;
	private BlockPos target;
	private Set<BlockPos> targetPlatform = new HashSet<>();
	private Vec3 travelDir;                              // direction we've been going, to tell "next" from "previous"
	private String status = "";
	private int waitTicks;
	public int jumps, landings;
	private boolean jumpedLastTick;

	/** How long the closest next block must stay the same before we jump (ticks). */
	public int settleTicks = 20;
	public boolean elite;                // "/parkour wait elite": as fast as possible
	/**
	 * "/parkour wait turbo": elite, plus jump again on the landing tick (keeping the sprint) when the next block
	 * was already seen, unchanged, all through the flight AND the simulation says a clean jump is possible from
	 * the speed we land with. When either check fails it does exactly what elite does.
	 */
	public boolean turbo;
	public int turboChains;              // landings that jumped on without stopping (for /parkour stats)
	private boolean turboLanding;        // this tick: just landed, next block already watched mid-air
	public boolean stopping;             // J pressed mid-run: finish the jump, land, brake, then turn off
	private int noTargetTicks;           // how long we've seen no next block (to search wider)
	private int edgeRefusals;            // times we refused a jump that would miss
	private float lastYaw, lastPitch;    // view at the start of the tick, for frame-smooth camera
	private boolean steered;
	private BlockPos preCandidate;       // elite: the block after the one we're flying to, seen mid-air
	private int preStable;
	private BlockPos candidate;          // closest block seen right now
	private int stableTicks;             // how long that candidate has been the closest
	private Vec3 aim = Vec3.ZERO;       // offset from the target's center we steer at (to go around overhangs)
	private static final Vec3[] AIMS = {Vec3.ZERO,
			new Vec3(0.3, 0, 0), new Vec3(-0.3, 0, 0), new Vec3(0, 0, 0.3), new Vec3(0, 0, -0.3),
			new Vec3(0.25, 0, 0.25), new Vec3(0.25, 0, -0.25), new Vec3(-0.25, 0, 0.25), new Vec3(-0.25, 0, -0.25)};
	private Vec3 runupPoint;             // where to stand first for a long jump (far side of the block)
	private boolean runupDone;
	private final AutoEat eat = new AutoEat();
	/** Off the course (land, fell, stuck, died): /warp parkour, walk to the gold plate, start again. */
	public final AutoWarp warp = new AutoWarp();
	/** Once a minute: stop on a block and tell chat about the clan. */
	public final ClanAds ads = new ClanAds();
	private boolean onCourse;            // landed on a real parkour block since (re)starting
	private double lastCourseY;          // height of the last parkour block we landed on
	private int offTicks;                // ticks on the ground with nothing to jump to
	private int sinceLanding;            // ticks since the last landing on a target
	private int deathTicks;
	private Vec3 lastPos;                // last tick's position, to notice teleports
	private boolean denseHere;           // lots of ground around us: land, not sky parkour
	/** Blocks jumped without the server's money reward ("You receive +$5000 ...") before we warp. 0 = off. */
	public int rewardEvery = 100;
	private int sinceReward;             // parkour landings since the last reward message (or start)
	public int rewards;                  // reward messages seen (for /parkour stats)
	/** The server stops paying at this streak: warp and start over the moment we reach it. 0 = off. */
	public int rewardCap = 2000;
	private String pending;              // a server message told us to start over (lost / reached the cap)
	public int losses;                   // "You lost" messages (for /parkour stats)

	// Spawn order: on infinite-parkour servers the next block is the one that appeared first, not always the closest.
	private final java.util.Map<BlockPos, Long> born = new java.util.HashMap<>();   // block -> tick we saw it appear
	private it.unimi.dsi.fastutil.longs.LongOpenHashSet airSeen = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
	private long botTick;                // ticks the bot has run (clock for "born")
	private long landTick;               // botTick when we landed on the current block
	public int queueOrder;               // times spawn order picked a block other than the closest

	// black box: the last 10 s of what the bot saw and did, saved to a file when a run is lost
	private final ArrayDeque<String> blackbox = new ArrayDeque<>();
	private String lastInput = "";
	private String lastScan = "";
	private long ticksRun;
	private String lastDecision = "";
	private BlockPos refusedOn;          // block where we last refused a jump that would fall

	// ------------------------------------------------------------------ public control

	public void setEnabled(boolean on) {
		enabled = on;
		warp.cancel();
		if (on) warp.onCourse();             // a fresh start: forget earlier failed warps
		reset();
		if (!on) release();
	}

	public void reset() {
		visited.clear();
		platform = new HashSet<>();
		targetPlatform = new HashSet<>();
		current = null;
		target = null;
		travelDir = null;
		waitTicks = 0;
		jumpedLastTick = false;
		candidate = null;
		stableTicks = 0;
		runupPoint = null;
		runupDone = false;
		stopping = false;
		noTargetTicks = 0;
		edgeRefusals = 0;
		aim = Vec3.ZERO;
		preCandidate = null;
		preStable = 0;
		turboLanding = false;
		onCourse = false;
		offTicks = 0;
		sinceLanding = 0;
		deathTicks = 0;
		lastPos = null;
		denseHere = false;
		sinceReward = 0;
		pending = null;
		ads.cancel();
		born.clear();
		airSeen = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
		landTick = 0;
	}

	/**
	 * Watch the area for blocks that appear (were air last tick, aren't now). Blocks already there when we
	 * first looked, or that just came into range or loaded, get no time: only blocks we saw spawn are ordered.
	 */
	private void watchSpawns(Level level, LocalPlayer p) {
		BlockPos c = p.blockPosition();
		it.unimi.dsi.fastutil.longs.LongOpenHashSet air = new it.unimi.dsi.fastutil.longs.LongOpenHashSet(16384);
		BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
		for (int dx = -14; dx <= 14; dx++) {
			for (int dz = -14; dz <= 14; dz++) {
				int x = c.getX() + dx, z = c.getZ() + dz;
				if (!level.hasChunk(x >> 4, z >> 4)) continue;
				for (int dy = -10; dy <= 4; dy++) {
					m.set(x, c.getY() + dy, z);
					long key = m.asLong();
					if (level.getBlockState(m).isAir()) {
						air.add(key);
						if (!born.isEmpty()) born.remove(m);
					} else if (airSeen.contains(key) && !born.containsKey(m)) {
						born.put(m.immutable(), botTick);
					}
				}
			}
		}
		airSeen = air;
		if (born.size() > 512) born.entrySet().removeIf(e -> botTick - e.getValue() > 600);
	}

	/** A chat message from the server. */
	public void onServerMessage(String text) {
		String t = text.toLowerCase(java.util.Locale.ROOT);
		if (t.contains("you receive") && t.contains("$")) {
			sinceReward = 0;
			rewards++;
			// "You've reached 2000 blocks": the server pays nothing after the cap, so start over right away
			java.util.regex.Matcher m = java.util.regex.Pattern.compile("reached (\\d+) blocks").matcher(t);
			if (rewardCap > 0 && m.find() && Integer.parseInt(m.group(1)) >= rewardCap && enabled && !warp.active()) {
				pending = "reached the " + rewardCap + "-block cap";
			}
		}
		if (t.contains("you lost with a score")) {
			losses++;
			if (enabled && !warp.active() && pending == null) {
				saveBlackbox(text);
				pending = "lost the run";
			}
		}
	}

	// ------------------------------------------------------------------ black box

	/** Every tick (end of tick): one line about where we are and what we decided. */
	private void record(LocalPlayer p) {
		if (!enabled || p == null) return;
		ticksRun++;
		Vec3 v = p.getDeltaMovement();
		if (mc.level != null && current != null && ticksRun % 5 == 0) {
			// what blocks could we see? (standable, not the one we're on), closest first
			BlockPos f = p.blockPosition();
			List<BlockPos> seen = new ArrayList<>();
			for (int dy = -8; dy <= 2; dy++)
				for (int dx = -6; dx <= 6; dx++)
					for (int dz = -6; dz <= 6; dz++) {
						BlockPos b = f.offset(dx, dy, dz);
						if (!platform.contains(b) && standable(mc.level, b)) seen.add(b);
					}
			seen.sort(java.util.Comparator.comparingDouble(b -> b.distSqr(f)));
			StringBuilder sb = new StringBuilder();
			for (int i = 0; i < Math.min(8, seen.size()); i++) sb.append(seen.get(i).toShortString().replace(" ", "")).append(visited.contains(seen.get(i)) ? "v " : " ");
			lastScan = sb.toString();
		}
		String line = String.format(java.util.Locale.ROOT,
				"t=%d pos=%.3f,%.3f,%.3f v=%.3f,%.3f,%.3f ground=%s food=%d | on=%s target=%s cand=%s(%d) pre=%s(%d) chainLanding=%s queue=%d | in[%s] | %s | %s",
				ticksRun, p.getX(), p.getY(), p.getZ(), v.x, v.y, v.z, p.onGround(), p.getFoodData().getFoodLevel(),
				s(current), s(target), s(candidate), stableTicks, s(preCandidate), preStable, turboLanding, queueOrder, lastInput, status,
				ticksRun % 5 == 0 ? "near: " + lastScan : "");
		blackbox.addLast(line);
		while (blackbox.size() > 200) blackbox.removeFirst();
	}

	private static String s(BlockPos b) {
		return b == null ? "-" : b.toShortString().replace(" ", "");
	}

	/** Save the last 10 s to .minecraft/parkourbot-blackbox/ (keeps the newest 40 files). */
	public void saveBlackbox(String why) {
		try {
			java.nio.file.Path dir = net.fabricmc.loader.api.FabricLoader.getInstance().getGameDir().resolve("parkourbot-blackbox");
			java.nio.file.Files.createDirectories(dir);
			String name = "loss-" + java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".txt";
			StringBuilder sb = new StringBuilder();
			sb.append("why: ").append(why).append('\n');
			sb.append("mode: ").append(turbo ? "turbo" : elite ? "elite" : "normal").append(", wait ").append(settleTicks).append(" ticks\n");
			sb.append("jumps ").append(jumps).append(", landings ").append(landings).append(", turbo chains ").append(turboChains).append('\n');
			for (String l : blackbox) sb.append(l).append('\n');
			java.nio.file.Files.writeString(dir.resolve(name), sb.toString());
			try (var files = java.nio.file.Files.list(dir)) {
				List<java.nio.file.Path> all = files.filter(x -> x.getFileName().toString().startsWith("loss-")).sorted().toList();
				for (int i = 0; i < all.size() - 40; i++) java.nio.file.Files.deleteIfExists(all.get(i));
			}
		} catch (Exception e) {
			System.err.println("[parkourbot] couldn't save the black box: " + e);
		}
	}

	/** Stop safely: never let go of the controls in the middle of a jump. */
	public void requestStop() {
		LocalPlayer p = mc.player;
		if (!enabled) return;
		if (warp.active()) {                     // walking to the plate: nothing mid-jump to finish
			setEnabled(false);
			return;
		}
		if (p == null || (p.onGround() && Math.hypot(p.getDeltaMovement().x, p.getDeltaMovement().z) < 0.02)) {
			setEnabled(false);
		} else {
			stopping = true;
		}
	}

	public BlockPos target() {
		return target;
	}

	public String status() {
		return status;
	}

	// ------------------------------------------------------------------ main loop (start of every client tick)

	public void tick() {
		LocalPlayer p = mc.player;
		if (!enabled || p == null || mc.level == null) return;
		Level level = mc.level;
		Sim.Consts consts = Sim.Consts.of(p);
		Sim.State now = Sim.of(p);
		lastYaw = p.getYRot();
		lastPitch = p.getXRot();
		steered = true;
		botTick++;

		if (warp.on && !stopping) {
			// Died: respawn, then warp back to the start.
			if (p.isDeadOrDying() || mc.screen instanceof net.minecraft.client.gui.screens.DeathScreen) {
				if (++deathTicks == 30) {
					p.respawn();
					mc.setScreen(null);
				}
				if (deathTicks > 200) deathTicks = 0;   // didn't respawn: try again
				status = "died: respawning";
				return;
			}
			if (deathTicks > 0) {
				startWarp("died");
				return;
			}
			if (warp.active()) {
				boolean done = warp.tick(this, p, level);
				status = warp.status();
				if (done && enabled) {
					reset();
					lastPos = p.position();
					status = "starting the course";
					ParkourBot.say("§aBack at the start§r, going again.");
				}
				return;
			}
			// The server said we lost, or we hit the payout cap: start over now (no 15 s of looking around).
			if (pending != null) {
				startWarp(pending);
				return;
			}
			// Teleported (a checkpoint, the server's fall reset...): start fresh from where we are now.
			Vec3 here = p.position();
			if (lastPos != null && here.distanceTo(lastPos) > 6) {
				reset();
				lastPos = here;
				apply(p, new Sim.Input(p.getYRot(), 0, false, false));
				status = "teleported, looking around";
				return;
			}
			lastPos = here;
			// Falling far below the last block we stood on (into the void?): warp right away.
			if (!p.onGround() && current != null && now.y < current.getY() - 24) {
				startWarp("falling");
				return;
			}
			if (!eat.active()) sinceLanding++;
		}

		// Stopping: keep flying the jump, land, brake to a stop on the block, then let go.
		if (stopping) {
			if (p.onGround() && !jumpedLastTick) {
				if (Math.hypot(now.vx, now.vz) < 0.02) {
					setEnabled(false);
					ParkourBot.say("§cParkour bot OFF§r (stopped safely)");
					return;
				}
				BlockPos sup = supportBlock(level, now);
				if (sup != null && (current == null || !platform.contains(sup))) {
					current = sup;
					platform = platformOf(level, sup);
				}
				status = "stopping...";
				holdStill(level, p, now, consts, new Vec3(now.x, now.y, now.z));
				return;
			}
			if (target != null) {
				status = "finishing the jump, then stopping";
				Sim.Input in = planAir(level, p, now, consts);
				apply(p, in);
				jumpedLastTick = false;
				return;
			}
		}

		// Forget blocks that are gone, so a new block appearing in an old spot counts as new.
		if ((p.tickCount & 7) == 0) {
			double px = p.getX(), pz = p.getZ();
			visited.removeIf(b -> !platform.contains(b)
					&& ((b.getX() - px) * (b.getX() - px) + (b.getZ() - pz) * (b.getZ() - pz) > 128 * 128
					|| (level.hasChunkAt(b) && !standable(level, b))));
		}

		// 1) What are we standing on?
		if (p.onGround()) {
			BlockPos support = supportBlock(level, now);
			if (support != null) {
				boolean onTarget = target != null && targetPlatform.contains(support);
				if (current == null || !platform.contains(support) || onTarget) {
					if (current != null) {
						Vec3 d = Vec3.atCenterOf(support).subtract(Vec3.atCenterOf(current));
						if (d.horizontalDistanceSqr() > 0.01) travelDir = new Vec3(d.x, 0, d.z).normalize();
					}
					if (onTarget) {
						landings++;
						sinceLanding = 0;
						if (targetPlatform.size() <= 4) {   // a real parkour block: the course is going fine
							onCourse = true;
							lastCourseY = support.getY();
							sinceReward++;
							warp.onCourse();
						}
					}
					current = support;
					landTick = botTick;
					platform = platformOf(level, support);
					visited.addAll(platform);
					target = null;
					if (turbo && onTarget && preCandidate != null && preStable >= settleTicks && standable(level, preCandidate)) {
						candidate = preCandidate;            // watched it the whole flight: may jump on right away
						stableTicks = preStable;             // (step 2 still checks it's the closest from here)
						turboLanding = true;
					} else if (elite && onTarget && preCandidate != null && standable(level, preCandidate)) {
						candidate = preCandidate;            // already watched it in the air...
						stableTicks = Math.min(preStable, Math.max(0, settleTicks - 4)); // ...but always watch 4 ticks on the block too
					} else {
						candidate = null;
						stableTicks = 0;
					}
					preCandidate = null;
					preStable = 0;
					runupPoint = null;
					runupDone = false;
				}
			}
		}

		watchSpawns(level, p);

		// Time for a clan message? Stop on this block, say it, stay a moment, then go on.
		if (onCourse && p.onGround() && !jumpedLastTick && current != null && !stopping && !eat.active() && ads.wants()
				&& ads.tick(Math.hypot(now.vx, now.vz) < 0.03)) {
			target = null;
			candidate = null;
			stableTicks = 0;
			runupPoint = null;
			runupDone = false;
			turboLanding = false;
			status = ads.status();
			holdStill(level, p, now, consts, null);
			return;
		} else if (ads.active()) {
			ads.cancel();
		}

		// Hungry? Stop on the block and eat (at 6 food or less Minecraft won't sprint, and long jumps need it).
		if (p.onGround() && !jumpedLastTick && current != null && !stopping && eat.wantsToEat(p)) {
			target = null;
			candidate = null;
			stableTicks = 0;
			runupPoint = null;
			runupDone = false;
			if (eat.active() || Math.hypot(now.vx, now.vz) < 0.12) {
				if (eat.tick(p)) {
					status = "eating (food " + p.getFoodData().getFoodLevel() + "/20)";
					holdStill(level, p, now, consts, null);
					return;
				}
			} else {
				status = "stopping to eat";
				holdStill(level, p, now, consts, null);
				return;
			}
		} else if (eat.active()) {
			eat.stop(p);
		}
		eat.warnIfStarving(p);

		// Lots of ground around us? Then only real (clear, 1-block) parkour blocks count as "next".
		if (warp.on && current != null && p.onGround() && (p.tickCount % 5 == 0 || sinceLanding < 2)) {
			denseHere = density(level, current, null) >= 12;
		}

		// 2) Where to next? Watch for a moment: blocks can load late or out of order, and we always want the closest.
		if (current != null && p.onGround() && !jumpedLastTick) {
			BlockPos closest = findTarget(level, p, false, landTick);
			noTargetTicks = closest == null ? noTargetTicks + 1 : 0;
			if (closest == null || !closest.equals(candidate)) {
				candidate = closest;
				stableTicks = 0;
			} else {
				stableTicks++;
			}
			if (target != null && candidate != null && !candidate.equals(target)) {
				target = null;                                   // a closer block appeared: re-think
				runupPoint = null;
				runupDone = false;
			}
			if (target == null && candidate != null && stableTicks >= settleTicks) {
				target = candidate; aim = Vec3.ZERO; edgeRefusals = 0;
				targetPlatform = platformOf(level, target);
				waitTicks = 0;
				if (turboLanding) {
					if (turboClean(level, p, now, consts)) {
						turboChains++;                       // clean jump from this speed: go on, no run-up needed
						runupPoint = null;
						runupDone = false;
					} else {
						// not clean from the speed we landed with: do exactly what elite does (brake, watch, re-plan)
						target = null;
						targetPlatform = new HashSet<>();
						stableTicks = Math.min(stableTicks, Math.max(0, settleTicks - 3));
					}
				} else {
					planRunup(level, p, now, consts);
				}
			}
		}
		turboLanding = false;
		if (target != null && !standable(level, target)) {      // it vanished
			target = null;
		}

		// Off the course? (on land with no parkour around, fell, nothing to jump to, stuck)
		if (warp.on && p.onGround() && !jumpedLastTick && current != null && !eat.active() && !stopping) {
			String why = offCourse(now);
			if (why != null) {
				startWarp(why);
				return;
			}
		}

		// Elite: while flying, already look for the block after the one we're landing on.
		if (elite && target != null && !p.onGround()) {
			BlockPos savedCur = current;
			Set<BlockPos> savedPlat = platform;
			current = target;
			platform = targetPlatform;
			BlockPos nc = findTarget(level, p, false, botTick);
			current = savedCur;
			platform = savedPlat;
			if (nc != null && nc.equals(preCandidate)) preStable++;
			else { preCandidate = nc; preStable = 0; }
		}

		if (target == null) {
			waitTicks++;
			if (current == null) status = "looking for a block to stand on";
			else if (candidate == null) status = warp.on && !onCourse ? "waiting to see a clear 1-block parkour to start" : "waiting for the next block...";
			else status = "watching " + candidate.toShortString() + " (" + (settleTicks - stableTicks) + " ticks)";
			// Elite: don't brake while making sure - keep sprinting at the block we're watching if that's safe.
			if (elite && candidate != null && current != null && p.onGround()) {
				Vec3 cc = Vec3.atCenterOf(candidate);
				Sim.Input go = new Sim.Input(yawTo(now, cc), 1, true, false);
				Sim.State s = now.copy();
				boolean safe = true;
				for (int k = 0; k < Math.max(0, settleTicks - stableTicks) + 3; k++) {
					Sim.step(s, new Sim.Input(yawTo(s, cc), 1, true, false), level, p, consts);
					if (!s.onGround || !supportedBy(level, s, platform)) { safe = false; break; }
				}
				if (safe) {
					apply(p, go);
					return;
				}
			}
			holdStill(level, p, now, consts, null);
			return;
		}

		// Long jump from a standstill: first back up to the far side of the block for a run-up.
		if (runupPoint != null && !runupDone && p.onGround()) {
			Vec3 here = new Vec3(now.x, 0, now.z);
			if (here.distanceTo(new Vec3(runupPoint.x, 0, runupPoint.z)) < 0.08 && Math.hypot(now.vx, now.vz) < 0.03) {
				runupDone = true;
			} else {
				status = "backing up for a run-up";
				holdStill(level, p, now, consts, runupPoint);
				return;
			}
		}

		// 3) Plan this tick
		Sim.Input in = p.onGround() && !jumpedLastTick ? planGround(level, p, now, consts) : planAir(level, p, now, consts);
		apply(p, in);
		if (debug) {
			Sim.State pr = now.copy();
			Sim.step(pr, in, level, p, consts);
			lastPredict = String.format("now=%.3f,%.3f,%.3f g=%s pred=%.2f,%.2f,%.2f v=%.3f,%.3f,%.3f g=%s in[f=%d s=%s j=%s yaw=%.1f]",
					now.x, now.y, now.z, now.onGround, pr.x, pr.y, pr.z, pr.vx, pr.vy, pr.vz, pr.onGround, in.forward(), in.sprint(), in.jump(), in.yaw());
		}
		jumpedLastTick = in.jump();
		if (in.jump()) jumps++;
	}

	// ------------------------------------------------------------------ planning

	private record Plan(double score, Sim.Input first, Vec3 aim) {}

	/** On the ground: jump now, or keep running and jump a bit later if that lands better. */
	private Sim.Input planGround(Level level, LocalPlayer p, Sim.State now, Sim.Consts c) {
		Vec3 tc = targetCenter();
		double dist = Math.hypot(tc.x - now.x, tc.z - now.z);
		boolean sprintRun = (elite ? dist > 1.4 : dist > 2.2) || target.getY() > current.getY();

		Plan jumpNow = bestJump(level, p, now, c);

		// What if we take one more step first?
		Sim.Input run = new Sim.Input(yawTo(now, tc), 1, sprintRun, false);
		Sim.State next = now.copy();
		Sim.step(next, run, level, p, c);
		boolean stillOn = next.onGround && supportedBy(level, next, platform);
		Plan jumpLater = stillOn ? bestJump(level, p, next, c) : null;

		if (jumpLater == null) {
			// Next step leaves the block. For lower blocks just walking off can be safer than jumping.
			if (!next.onGround) {
				double walkOff = bestAirScore(level, p, next, c, 1);
				if (walkOff > jumpNow.score + 0.02 && walkOff > 0.1) {
					status = "walk off (drop) score " + fmt(walkOff);
					return run;
				}
			}
			if (jumpNow.score <= -4.9) {
				// it would fall: brake and stay on the block instead (re-plans, with a run-up if that helps)
				float yaw = yawTo(now, tc);
				Sim.State b = now.copy();
				boolean stays = true;
				for (int k = 0; k < 8 && stays; k++) {
					Sim.step(b, new Sim.Input(yaw, k == 0 ? -1 : 0, false, false), level, p, c);
					stays = b.onGround && supportedBy(level, b, platform);
				}
				if (stays) {
					if (!current.equals(refusedOn)) {
						refusedOn = current;
						ParkourBot.say("§eSkipped a jump that would miss§r" + (c.canSprint ? "" : " (too hungry to sprint)") + ", trying again.");
					}
					status = "won't jump: it would miss";
					target = null;
					stableTicks = 0;
					runupPoint = null;
					runupDone = false;
					return new Sim.Input(yaw, -1, false, false);
				}
			}
			status = "jump! (edge) score " + fmt(jumpNow.score);
			aim = jumpNow.aim;
			return jumpNow.first;
		}
		// For a lower block, also consider walking toward the edge (plain walk, no sprint) and dropping off.
		if (target.getY() < current.getY() && jumpNow.score < 0.45) {
			Sim.Input walk = new Sim.Input(yawTo(now, tc), 1, false, false);
			double walkOff = walkOffScore(level, p, now, c, walk);
			if (walkOff > Math.max(jumpNow.score, jumpLater.score) + 0.02 && walkOff > 0.1) {
				status = "walking off the edge (drop) score " + fmt(walkOff);
				return walk;
			}
		}
		// Jump now if it's already a clean landing and waiting doesn't make it clearly better.
		if (jumpNow.score >= (elite ? 0.42 : 0.38) && (elite || jumpNow.score + 0.04 >= jumpLater.score)) {
			status = "jump! score " + fmt(jumpNow.score);
			aim = jumpNow.aim;
			return jumpNow.first;
		}
		// Too close to need a run-up but jumping now isn't good either: fine-tune position first.
		if (jumpNow.score >= jumpLater.score + 0.08 && jumpNow.score > 0.2) {
			status = "jump! score " + fmt(jumpNow.score);
			aim = jumpNow.aim;
			return jumpNow.first;
		}
		status = "run-up (" + fmt(jumpNow.score) + " -> " + fmt(jumpLater.score) + ")";
		return run;
	}

	/** Keep walking (no jump) until we leave the block, then steer in the air. */
	private double walkOffScore(Level level, LocalPlayer p, Sim.State start, Sim.Consts c, Sim.Input walk) {
		Sim.State s = start.copy();
		for (int t = 0; t < 30; t++) {
			Sim.step(s, new Sim.Input(yawTo(s, aimPoint()), 1, walk.sprint(), false), level, p, c);
			if (!s.onGround) return bestAirScore(level, p, s, c, 1);
			if (!supportedBy(level, s, platform)) return -3;
		}
		return -3;
	}

	/** Best jump starting this tick (sprint-jump or plain jump), with the best air steering afterwards. */
	private Plan bestJump(Level level, LocalPlayer p, Sim.State start, Sim.Consts c) {
		Vec3 keep = aim;
		Plan best = null;
		for (Vec3 a : AIMS) {
			if (a != Vec3.ZERO && best != null && best.score >= 0.3) break; // center is clean: done
			aim = a;
			for (boolean sprint : new boolean[]{true, false}) {
				Sim.Input first = new Sim.Input(yawTo(start, aimPoint()), 1, sprint, true);
				Sim.State s = start.copy();
				Sim.step(s, first, level, p, c);
				double score = bestAirScore(level, p, s, c, 1);
				if (best == null || score > best.score) best = new Plan(score, first, a);
			}
		}
		aim = keep;
		return best;
	}

	/** In the air: steer (W / nothing / S, always facing the target) to land in the middle. */
	private Sim.Input planAir(Level level, LocalPlayer p, Sim.State now, Sim.Consts c) {
		double best = -1e9;
		Sim.Input bestIn = null;
		Vec3 bestAim = aim, keep = aim;
		for (int ai = -1; ai < AIMS.length; ai++) {
			Vec3 a = ai < 0 ? keep : AIMS[ai];
			if (ai >= 0 && (best >= 0.3 || a == keep)) { if (best >= 0.3) break; else continue; }
			aim = a;
			for (int[] plan : airPlans()) {
				Sim.State s = now.copy();
				Sim.Input first = airInput(s, plan, 0);
				double score = runAir(level, p, s, c, plan, 0);
				if (score > best) {
					best = score;
					bestIn = first;
					bestAim = a;
				}
			}
		}
		aim = bestAim;
		status = "flying, landing score " + fmt(best);
		return bestIn;
	}

	private double bestAirScore(Level level, LocalPlayer p, Sim.State afterJump, Sim.Consts c, int t0) {
		double best = -1e9;
		for (int[] plan : airPlans()) {
			double sc = runAir(level, p, afterJump.copy(), c, plan, 0);
			if (sc > best) best = sc;
		}
		return best;
	}

	private static List<int[]> AIR_PLANS;

	/** {ticks of W, then: 0 = let go, -1 = hold S}. */
	private static List<int[]> airPlans() {
		if (AIR_PLANS == null) {
			List<int[]> l = new ArrayList<>();
			for (int n = 0; n <= 18; n++) {
				l.add(new int[]{n, 0});
				l.add(new int[]{n, -1});
			}
			AIR_PLANS = l;
		}
		return AIR_PLANS;
	}

	private Sim.Input airInput(Sim.State s, int[] plan, int t) {
		int fwd = t < plan[0] ? 1 : plan[1];
		return new Sim.Input(yawTo(s, aimPoint()), fwd, fwd > 0, false);
	}

	/**
	 * Simulate until landing. Score: how far inside the target we stay (0..0.6, more = safer),
	 * also after sliding for a few ticks. Missing scores negative (minus the miss distance).
	 */
	private double runAir(Level level, LocalPlayer p, Sim.State s, Sim.Consts c, int[] plan, int t0) {
		double closest = 1e9;
		Vec3 tc = targetCenter();
		double floorY = Math.min(target.getY(), current.getY()) - 2;
		for (int t = t0; t < 60; t++) {
			Sim.Input in = airInput(s, plan, t);
			Sim.step(s, in, level, p, c);
			closest = Math.min(closest, Math.hypot(s.x - tc.x, s.z - tc.z) + Math.max(0, (target.getY() + 1) - s.y));
			if (s.onGround) {
				if (supportedBy(level, s, targetPlatform)) {
					// Let it slide to a stop (no input) and check we stay on.
					double margin = inside(s);
					for (int k = 0; k < 6; k++) {
						Sim.step(s, new Sim.Input(in.yaw(), 0, false, false), level, p, c);
						if (!s.onGround || !supportedBy(level, s, targetPlatform)) return -0.5;
						margin = Math.min(margin, inside(s));
					}
					return margin;
				}
				if (supportedBy(level, s, platform)) {
					return -1 - closest; // still on the starting block: didn't make it, but not dead
				}
				return -3 - closest;     // landed somewhere else
			}
			if (s.y < floorY) return -5 - closest;
		}
		return -5 - closest;
	}

	/** How deep the player's feet are inside the target block (0 .. 0.6). Bigger platforms count fully. */
	private double inside(Sim.State s) {
		if (targetPlatform.size() > 1) return 0.6;
		AABB b = s.box();
		double ox = Math.min(b.maxX, target.getX() + 1) - Math.max(b.minX, target.getX());
		double oz = Math.min(b.maxZ, target.getZ() + 1) - Math.max(b.minZ, target.getZ());
		return Math.max(0, Math.min(ox, oz));
	}

	// ------------------------------------------------------------------ waiting for the next block

	/** Stand in the middle of the current block (or at a point) until the next one shows up. */
	private void holdStill(Level level, LocalPlayer p, Sim.State now, Sim.Consts c, Vec3 point) {
		if (current == null || !p.onGround()) {
			apply(p, new Sim.Input(p.getYRot(), 0, false, false));
			return;
		}
		Vec3 mid = point != null ? point : Vec3.atCenterOf(current);
		if (platform.size() > 1 && point == null) {
			apply(p, new Sim.Input(p.getYRot(), 0, false, false));
			return;
		}
		// try W / nothing / S toward the middle and keep whatever ends up closest, while staying on
		double best = 1e9;
		Sim.Input bestIn = new Sim.Input(p.getYRot(), 0, false, false);
		float yaw = yawTo(now, mid);
		int flip = 1;
		if (Math.abs(Mth.wrapDegrees(yaw - p.getYRot())) > 90) { yaw += 180; flip = -1; } // back up instead of turning around
		for (int fwd : new int[]{0, 1, -1}) {
			Sim.State s = now.copy();
			Sim.Input in = new Sim.Input(yaw, fwd * flip, false, false);
			boolean ok = true;
			for (int k = 0; k < 5; k++) {
				Sim.step(s, k == 0 ? in : new Sim.Input(yaw, 0, false, false), level, p, c);
				if (!supportedBy(level, s, platform)) { ok = false; break; }
			}
			double d = Math.hypot(s.x - mid.x, s.z - mid.z) + Math.hypot(s.vx, s.vz) * 3;
			if (ok && d < best) {
				best = d;
				bestIn = in;
			}
		}
		if (Math.hypot(now.x - mid.x, now.z - mid.z) < (point != null ? 0.05 : 0.12) && Math.hypot(now.vx, now.vz) < 0.02) {
			bestIn = new Sim.Input(p.getYRot(), 0, false, false);
		}
		apply(p, bestIn);
	}

	/**
	 * Will running straight at the target from here give a clean jump? If not (a long jump from a standstill),
	 * stand on the far side of the block first.
	 */
	private void planRunup(Level level, LocalPlayer p, Sim.State now, Sim.Consts c) {
		runupPoint = null;
		runupDone = false;
		if (platform.size() > 1) return;               // big platforms: plenty of room already
		if (bestRunScore(level, p, now, c) >= 0.3) return;
		Vec3 tc = targetCenter();
		Vec3 mid = Vec3.atCenterOf(current);
		Vec3 away = new Vec3(mid.x - tc.x, 0, mid.z - tc.z).normalize();
		// the player's box must keep touching the block: stay within ~0.75 of the middle along each axis
		double reach = 0.68 / Math.max(Math.abs(away.x), Math.abs(away.z));
		reach = Math.min(reach, 0.68 * 1.3);
		Vec3 pt = new Vec3(mid.x + away.x * Math.min(reach, 0.7), now.y, mid.z + away.z * Math.min(reach, 0.7));
		Sim.State test = now.copy();
		test.x = pt.x; test.z = pt.z; test.vx = 0; test.vz = 0;
		if (bestRunScore(level, p, test, c) > bestRunScore(level, p, now, c) + 0.02) runupPoint = pt;
	}

	/** Best landing score if we run at the target from this state and jump at the best moment. */
	private double bestRunScore(Level level, LocalPlayer p, Sim.State start, Sim.Consts c) {
		Sim.State s = start.copy();
		double best = -1e9;
		for (int k = 0; k < 14; k++) {
			best = Math.max(best, bestJump(level, p, s, c).score);
			Sim.step(s, new Sim.Input(yawTo(s, targetCenter()), 1, true, false), level, p, c);
			if (!s.onGround || !supportedBy(level, s, platform)) break;
		}
		return best;
	}

	/**
	 * Turbo: from the speed we just landed with, does running the exact way planGround runs (same sprint rule,
	 * same aim) reach a clean jump (elite's jump-now score) before leaving the block? Only then do we skip the
	 * brake. Any doubt: false, and the bot does what elite does.
	 */
	private boolean turboClean(Level level, LocalPlayer p, Sim.State start, Sim.Consts c) {
		Vec3 tc = targetCenter();
		Sim.State s = start.copy();
		for (int k = 0; k < 14; k++) {
			if (bestJump(level, p, s, c).score >= 0.42) return true;
			double dist = Math.hypot(tc.x - s.x, tc.z - s.z);
			boolean sprintRun = dist > 1.4 || target.getY() > current.getY();
			Sim.step(s, new Sim.Input(yawTo(s, tc), 1, sprintRun, false), level, p, c);
			if (!s.onGround || !supportedBy(level, s, platform)) return false;
		}
		return false;
	}

	// ------------------------------------------------------------------ auto-warp

	/** Why we're off the course, or null if we're fine. Called on the ground, between jumps. */
	private String offCourse(Sim.State now) {
		if (onCourse && now.y < lastCourseY - 6) return "fell off";
		boolean nothing = target == null && candidate == null;
		offTicks = nothing ? offTicks + 1 : 0;
		int limit = !onCourse ? 300 : denseHere ? 40 : 120;
		if (offTicks >= limit) {
			return !onCourse ? "no clear parkour block to start on for 15 s"
					: denseHere ? "on land, no parkour blocks around" : "no next block for " + limit / 20 + " s";
		}
		if (sinceLanding > 20 * 45) return "stuck for 45 s";
		if (rewardEvery > 0 && sinceReward >= rewardEvery) return rewardEvery + " blocks without a money reward";
		return null;
	}

	/** /parkour autowarp now */
	public void warpNow() {
		startWarp("asked to");
	}

	private void startWarp(String why) {
		if (why.startsWith("fell") || why.startsWith("falling")) saveBlackbox("bot: " + why);
		reset();
		release();
		if (!warp.begin(why)) {
			setEnabled(false);
			ParkourBot.say("§cParkour bot OFF");
		}
	}

	/** Standable blocks within 2 across and 1 up/down (not counting the given ones). */
	private static int density(Level level, BlockPos c, Set<BlockPos> skip) {
		int n = 0;
		for (int dy = -1; dy <= 1; dy++)
			for (int dx = -2; dx <= 2; dx++)
				for (int dz = -2; dz <= 2; dz++) {
					BlockPos b = c.offset(dx, dy, dz);
					if ((skip == null || !skip.contains(b)) && standable(level, b)) n++;
				}
		return n;
	}

	/** A clear parkour block: a small top (at most 4 blocks) with little other ground near it. */
	private boolean clearBlock(Level level, BlockPos b) {
		Set<BlockPos> seen = new HashSet<>();
		ArrayDeque<BlockPos> q = new ArrayDeque<>();
		q.add(b);
		seen.add(b);
		while (!q.isEmpty()) {
			BlockPos x = q.poll();
			for (Direction d : Direction.Plane.HORIZONTAL) {
				BlockPos n = x.relative(d);
				if (!seen.contains(n) && standable(level, n)) {
					if (seen.size() >= 4) return false;
					seen.add(n);
					q.add(n);
				}
			}
		}
		Set<BlockPos> skip = new HashSet<>(platform);
		skip.addAll(seen);
		return density(level, b, skip) <= 6;
	}

	// ------------------------------------------------------------------ finding blocks

	/**
	 * The next block: the closest new one. Except for blocks we saw spawn (infinite parkour): a block that was
	 * already waiting before ref (when we landed here) goes before one that spawned after it, and among the
	 * waiting ones the first to spawn is next (the server's queue order).
	 */
	private BlockPos findTarget(Level level, LocalPlayer p, boolean wide, long ref) {
		int R = 6, R2 = 40, minDy = -8;
		Vec3 from = Vec3.atCenterOf(current);
		Vec3 dir = travelDir;
		if (dir == null) {
			Vec3 look = p.getLookAngle();
			dir = new Vec3(look.x, 0, look.z);
			dir = dir.lengthSqr() < 1e-4 ? new Vec3(0, 0, 1) : dir.normalize();
		}
		BlockPos best = null;
		double bestScore = 1e9;
		List<BlockPos> spawned = new ArrayList<>();
		int maxUp = 1 + (int) Math.floor(Math.max(0, Sim.Consts.of(p).jumpPower - 0.42) * 8);
		for (BlockPos base : platform.size() > 60 ? List.of(current) : platform) {
			for (int dy = minDy; dy <= maxUp; dy++) {
				for (int dx = -R; dx <= R; dx++) {
					for (int dz = -R; dz <= R; dz++) {
						if (dx * dx + dz * dz > R2) continue;
						BlockPos b = base.offset(dx, dy, dz);
						if (visited.contains(b) || platform.contains(b) || !standable(level, b)) continue;
						Long bb = born.get(b);
						if (bb != null && bb < ref && botTick - bb < 400 && !spawned.contains(b)) spawned.add(b);
						Vec3 to = Vec3.atCenterOf(b).subtract(from);
						Vec3 flat = new Vec3(to.x, 0, to.z);
						double h = flat.length();
						double forward = h < 1e-3 ? 0 : flat.normalize().dot(dir);
						// the closest block wins; direction only breaks ties
						double score = to.length() - forward * 0.01;
						if (score < bestScore && warp.on && (denseHere || !onCourse) && !clearBlock(level, b)) continue;
						if (score < bestScore) {
							bestScore = score;
							best = b;
						}
					}
				}
			}
		}
		if (best != null && !spawned.isEmpty()) {
			Long bBest = born.get(best);
			// the closest one spawned after we landed here: a block that was already waiting comes first
			boolean bestNew = bBest != null && bBest >= ref;
			boolean bestQueued = spawned.contains(best);
			if (bestNew || (bestQueued && spawned.size() >= 2)) {
				BlockPos first = null;
				long fb = Long.MAX_VALUE;
				for (BlockPos k : spawned) {
					long v = born.get(k);
					if (v < fb) { fb = v; first = k; }
				}
				if (first != null && !first.equals(best) && (bestNew || bBest - fb >= 4)
						&& !(warp.on && (denseHere || !onCourse) && !clearBlock(level, first))) {
					queueOrder++;
					return first;
				}
			}
		}
		return best;
	}

	/** A block you can stand on: solid top and room for the player above it. */
	private static boolean standable(Level level, BlockPos b) {
		if (!level.hasChunkAt(b)) return false;
		BlockState s = level.getBlockState(b);
		VoxelShape shape = s.getCollisionShape(level, b);
		if (shape.isEmpty() || shape.max(Direction.Axis.Y) < 0.5 || shape.max(Direction.Axis.Y) > 1.0) return false;
		for (int i = 1; i <= 2; i++) {
			BlockPos up = b.above(i);
			VoxelShape us = level.getBlockState(up).getCollisionShape(level, up);
			if (!us.isEmpty() && !(i == 1 && us.max(Direction.Axis.Y) <= 0.0)) return false;
		}
		return true;
	}

	/** Connected flat area at the same height (a single parkour block is just itself). */
	private static Set<BlockPos> platformOf(Level level, BlockPos start) {
		Set<BlockPos> out = new HashSet<>();
		ArrayDeque<BlockPos> q = new ArrayDeque<>();
		q.add(start);
		out.add(start);
		while (!q.isEmpty() && out.size() < 400) {
			BlockPos b = q.poll();
			for (Direction d : Direction.Plane.HORIZONTAL) {
				BlockPos n = b.relative(d);
				if (!out.contains(n) && standable(level, n)) {
					out.add(n);
					q.add(n);
				}
			}
		}
		return out;
	}

	/** The block the player stands on (the one under the feet that the bounding box touches). */
	private BlockPos supportBlock(Level level, Sim.State s) {
		AABB b = s.box();
		int y = Mth.floor(s.y - 0.01);
		BlockPos best = null;
		double bestOverlap = 0;
		for (int x = Mth.floor(b.minX); x <= Mth.floor(b.maxX - 1e-7); x++) {
			for (int z = Mth.floor(b.minZ); z <= Mth.floor(b.maxZ - 1e-7); z++) {
				BlockPos pos = new BlockPos(x, y, z);
				if (!standable(level, pos)) continue;
				double ox = Math.min(b.maxX, x + 1) - Math.max(b.minX, x);
				double oz = Math.min(b.maxZ, z + 1) - Math.max(b.minZ, z);
				double ov = ox * oz;
				if (target != null && targetPlatform.contains(pos)) ov += 10;
				if (ov > bestOverlap) {
					bestOverlap = ov;
					best = pos;
				}
			}
		}
		return best;
	}

	/** Standing on top of one of these blocks? */
	private static boolean supportedBy(Level level, Sim.State s, Set<BlockPos> blocks) {
		if (!s.onGround) return false;
		AABB b = s.box();
		int y = Mth.floor(s.y - 0.01);
		for (int x = Mth.floor(b.minX); x <= Mth.floor(b.maxX - 1e-7); x++) {
			for (int z = Mth.floor(b.minZ); z <= Mth.floor(b.maxZ - 1e-7); z++) {
				if (blocks.contains(new BlockPos(x, y, z))) return true;
			}
		}
		return false;
	}

	// ------------------------------------------------------------------ helpers

	private Vec3 aimPoint() {
		return targetCenter().add(aim);
	}

	private Vec3 targetCenter() {
		return new Vec3(target.getX() + 0.5, target.getY() + 1, target.getZ() + 0.5);
	}

	private static float yawTo(Sim.State s, Vec3 to) {
		double dx = to.x - s.x, dz = to.z - s.z;
		if (dx * dx + dz * dz < 1e-6) return 0;
		return (float) (Mth.atan2(dz, dx) * (180.0 / Math.PI)) - 90f;
	}

	void apply(LocalPlayer p, Sim.Input in) {
		lastInput = String.format(java.util.Locale.ROOT, "yaw=%.1f f=%d s=%d spr=%s jump=%s", in.yaw(), in.forward(), in.strafe(), in.sprint(), in.jump());
		float yaw = Mth.wrapDegrees(in.yaw());
		float old = p.getYRot();
		// keep the yaw continuous so the camera doesn't spin
		float y = old + Mth.wrapDegrees(yaw - old);
		p.setYRot(y);
		p.setYHeadRot(y);
		var o = mc.options;
		o.keyUp.setDown(in.forward() > 0);
		o.keyDown.setDown(in.forward() < 0);
		o.keyLeft.setDown(in.strafe() > 0);
		o.keyRight.setDown(in.strafe() < 0);
		// pitch doesn't affect movement: ease it to look at the next block
		BlockPos look = target != null ? target : candidate;
		float wantPitch = 25f;
		if (look != null) {
			double dx = look.getX() + 0.5 - p.getX(), dz = look.getZ() + 0.5 - p.getZ();
			double dy = look.getY() + 1 - p.getEyeY();
			wantPitch = (float) Mth.clamp(-Math.toDegrees(Math.atan2(dy, Math.hypot(dx, dz))), -60, 80);
		}
		float pd = wantPitch - p.getXRot();
		p.setXRot(p.getXRot() + Mth.clamp(pd * 0.25f, -8f, 8f));
		o.keyShift.setDown(false);
		o.keyJump.setDown(in.jump());
		o.keySprint.setDown(in.sprint());
		boolean canSprint = p.getFoodData().getFoodLevel() > 6 || p.getAbilities().mayfly;
		p.setSprinting(in.sprint() && in.forward() > 0 && canSprint);
	}

	/**
	 * End of tick: the game copies the new view into the "previous" view when the player ticks, so our turn
	 * would show up as a jump. Put the old view back as "previous" so every rendered frame blends between them.
	 */
	public void afterTick() {
		LocalPlayer p = mc.player;
		record(p);
		if (!steered || p == null) return;
		steered = false;
		if (!enabled && !stopping) return;
		p.yRotO = lastYaw;
		p.xRotO = lastPitch;
		p.yHeadRotO = lastYaw;
	}

	public void release() {
		var o = mc.options;
		o.keyUp.setDown(false);
		o.keyDown.setDown(false);
		o.keyLeft.setDown(false);
		o.keyRight.setDown(false);
		o.keyJump.setDown(false);
		o.keySprint.setDown(false);
		o.keyUse.setDown(false);
		if (mc.player != null) mc.player.setSprinting(false);
		eat.stop(mc.player);
	}

	private static String fmt(double d) {
		return String.format("%.2f", d);
	}

	public void showStatus() {
		if (mc.player != null && enabled) {
			mc.player.displayClientMessage(Component.literal("§bParkour§r " + status), true);
		}
	}
}
