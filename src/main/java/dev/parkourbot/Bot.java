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
	public int hardJumps;                // jumps that needed a careful start (for /parkour stats)
	public String lastHard = "";
	public int losses;                   // "You lost" messages (for /parkour stats)

	// Spawn order: on infinite-parkour servers the next block is the one that appeared first, not always the closest.
	private final java.util.Map<BlockPos, Long> born = new java.util.HashMap<>();   // block -> tick we saw it appear
	/** Which blocks are ours and not another player's, and whether the server keeps up with us. */
	final Course course = new Course();
	private int nothingOfOurs;           // ticks on this block without seeing a next block of our own
	private final StringBuilder news = new StringBuilder();   // blocks placed/removed this tick, for the black box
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
		resting = rests = 0;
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
		course.reset();
		cornerTries = 0;
		script = null;
		wantScript = false;
		nothingOfOurs = 0;
		landTick = 0;
	}

	/** The server changed a block. Only blocks we see appear get a time: ones that were already there are not ordered. */
	public void onBlock(BlockPos pos, BlockState before, BlockState now) {
		LocalPlayer p = mc.player;
		if (!enabled || p == null || before.isAir() == now.isAir() || pos.distSqr(p.blockPosition()) > 40 * 40) return;
		BlockPos b = pos.immutable();
		if (now.isAir()) {
			born.remove(b);
			course.vanished(b, botTick);
		} else {
			born.put(b, botTick);
			course.appeared(b, botTick);
			if (born.size() > 512) born.entrySet().removeIf(e -> botTick - e.getValue() > 600);
		}
		if (news.length() < 400) news.append(now.isAir() ? " -" : " +").append(s(b))
				.append(now.isAir() ? "" : ":" + net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(now.getBlock()).getPath());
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
				(ticksRun % 5 == 0 ? "near: " + lastScan : "") + (news.isEmpty() ? "" : " news:" + news));
		news.setLength(0);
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
		course.tick(botTick);

		if (resting > 0) {
			status = "resting, trying again in " + resting / 20 + " s";
			if (--resting == 0) {
				warp.onCourse();
				startWarp("trying again");
			}
			return;
		}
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
					if (onTarget) course.landed(current, support, botTick);
					lastFrom = onTarget ? current : null;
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
							rests = 0;
						}
					}
					current = support;
					landTick = botTick;
					cornerTries = 0;
					blockedTicks = 0;
					script = null;
					wantScript = false;
					nothingOfOurs = 0;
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

		// The server hasn't noticed our last landing yet (lag): wait here. Jumping on would reach it all at once later,
		// look like teleporting and end the run.
		if (current != null && onCourse && botTick - landTick == 100 && !ads.active() && !eat.active() && pausesSaved < 15) {
			pausesSaved++;
			saveBlackbox("pause: 5 s on one block: " + status);
		}
		if (current != null && p.onGround() && !jumpedLastTick && !stopping && course.serverBehind(botTick)) {
			target = null;
			candidate = null;
			stableTicks = 0;
			runupPoint = null;
			runupDone = false;
			turboLanding = false;
			sinceLanding = 0;
			status = "the server is lagging, waiting for it";
			holdStill(level, p, now, consts, null);
			return;
		}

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
			if (closest == null) nothingOfOurs++;               // (starts over at the next landing)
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
			BlockPos savedFrom = lastFrom;
			lastFrom = savedCur;
			BlockPos nc = findTarget(level, p, false, botTick);
			lastFrom = savedFrom;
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
			double off = here.distanceTo(new Vec3(runupPoint.x, 0, runupPoint.z));
			boolean still = Math.hypot(now.vx, now.vz) < 0.03;
			stillTicks = still ? stillTicks + 1 : 0;
			// one step is about 0.2 blocks, so sometimes it can't get closer than that: good enough once it stands still
			if (still && (off < 0.08 || stillTicks >= 6 && off < 0.3)) {
				runupDone = true;
				// from where we really stand it won't work: work it out exactly
				if (!wantScript && cornerTries < HARD_TRIES && botTick - landTick < HARD_TICKS && bestRunScore(level, p, now, consts) < 0.1) wantScript = true;
			} else {
				status = "backing up for a run-up";
				holdStill(level, p, now, consts, runupPoint);
				return;
			}
		}

		// Another player's block in the way? Theirs go away again when they move on.
		if (p.onGround() && blocked && course.knowsShape() && blockedTicks < 60) {
			blockedTicks++;
			blocked = false;
			target = null;
			stableTicks = 0;
			runupPoint = null;
			runupDone = false;
			wantScript = false;
			status = "another player's block is in the way, waiting";
			holdStill(level, p, now, consts, null);
			return;
		}

		// The exact jump: stand in the corner, work it out from precisely where we stand, then follow it.
		if (wantScript && runupDone && p.onGround()) {
			wantScript = false;
			cornerTries++;
			script = searchScript(level, p, now, consts);
			if (script == null) {                       // not from this spot
				status = "no way across from this spot";
				if (cornerTries % 6 != 0) {              // stay in the corner and try a slightly different spot
					Vec3 corner = cornerFor(now.y), mid = Vec3.atCenterOf(current);
					double kx = 1 - 0.07 * (cornerTries % 3), kz = 1 - 0.07 * (cornerTries / 2 % 3);
					runupPoint = new Vec3(mid.x + (corner.x - mid.x) * kx, now.y, mid.z + (corner.z - mid.z) * kz);
					runupDone = false;
					stillTicks = 0;
					wantScript = true;
					holdStill(level, p, now, consts, runupPoint);
					return;
				}
				target = null;                           // look around again: maybe another block is the right one
				stableTicks = 0;
				holdStill(level, p, now, consts, null);
				return;
			}
		}
		if (script != null && target.equals(script.to) && current.equals(script.from)) {
			// (compare with the plan: something may have pushed us)
			double off = script.expected == null ? 0 : Math.hypot(script.expected.x - now.x, script.expected.z - now.z);
			if (script.at == script.run && p.onGround()) refine(level, p, now, consts, script);
			boolean slips = false;
			if (p.onGround() && script.at < script.run) {       // would this step take us off the block before the jump?
				int at = script.at;
				Sim.State n = now.copy();
				Sim.step(n, script.next(), level, p, consts);
				script.at = at;
				slips = !n.onGround;
			}
			Sim.Input in = (off > 0.02 || slips) && p.onGround() ? null : script.next();
			if (in == null && p.onGround()) {
				script = null;
				target = null;
				stableTicks = 0;
				status = String.format(java.util.Locale.ROOT, "careful jump went %.3f off, again", off);
				holdStill(level, p, now, consts, null);
				return;
			}
			if (in != null) {
				script.expected = now.copy();
				Sim.step(script.expected, in, level, p, consts);
				status = String.format(java.util.Locale.ROOT, "careful jump, step %d of %d (%.4f off)", script.at, script.run + 1, off);
				apply(p, in);
				jumpedLastTick = in.jump();
				if (in.jump()) jumps++;
				return;
			}
		}
		script = null;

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
				if (stays && cornerTries < HARD_TRIES && botTick - landTick < HARD_TICKS) {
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
		// One more step would spoil it: take this one.
		if (jumpNow.score > 0 && jumpLater.score < 0.1 && jumpNow.score > jumpLater.score) {
			status = "jump! score " + fmt(jumpNow.score);
			aim = jumpNow.aim;
			return jumpNow.first;
		}
		// Last moment to stop, and nothing further along this run-up lands: don't go over the edge.
		if (jumpNow.score < 0 && jumpLater.score < 0 && cornerTries < HARD_TRIES && botTick - landTick < HARD_TICKS && platform.size() == 1) {
			float yaw = yawTo(now, tc);
			if (!canBrake(level, p, next, c, yaw) && canBrake(level, p, now, c, yaw) && bestRunScore(level, p, now, c) < 0) {
				cornerTries++;
				status = "won't jump: it would miss";
				target = null;
				stableTicks = 0;
				runupPoint = null;
				runupDone = false;
				return new Sim.Input(yaw, -1, false, false);
			}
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
		script = null;
		wantScript = false;
		blocked = false;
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
		double here = bestRunScore(level, p, now, c), best = bestRunScore(level, p, test, c);
		if (best > here + 0.02) runupPoint = pt;
		best = Math.max(best, here);
		if (best >= 0.1) return;
		if (inTheWay(level) && course.knowsShape() && blockedTicks < 60) {
			blocked = true;
			runupPoint = null;
			return;
		}
		// A hard one: try every corner and side of the block to start from.
		hardJumps++;
		for (int i = 0; i < 16; i++) {
			double a = i * Math.PI / 8, ox = Math.cos(a), oz = Math.sin(a), k = 0.74 / Math.max(Math.abs(ox), Math.abs(oz));
			if (ox * away.x + oz * away.z < -0.1) continue;       // not the side we jump off from
			test = now.copy();
			test.x = mid.x + ox * k; test.z = mid.z + oz * k; test.vx = 0; test.vz = 0;
			double sc = bestRunScore(level, p, test, c);
			if (sc > best + 0.02) {
				best = sc;
				runupPoint = new Vec3(test.x, now.y, test.z);
				if (best >= 0.3) break;
			}
		}
		if (best < 0.1 && cornerTries < HARD_TRIES && botTick - landTick < HARD_TICKS) {
			runupPoint = cornerFor(now.y);
			wantScript = true;
		}
		lastHard = String.format(java.util.Locale.ROOT, "%s -> %s best %.2f from %s", s(current), s(target), best, runupPoint == null ? "here" : String.format(java.util.Locale.ROOT, "%.2f,%.2f", runupPoint.x - mid.x, runupPoint.z - mid.z));
	}

	/** A worked-out jump for when running straight at the target can't make it: every input up to mid-air is fixed. */
	private static final class Script {
		BlockPos from, to;
		int walk, run, steer, at;                 // ticks walking, ticks until the jump, ticks of fixed steering, now
		float firstYaw, runYaw, jumpYaw, airYaw, along, turn;
		Sim.State expected;                        // where the plan says we are after the last step
		Sim.Input next() {
			int k = at++;
			if (k < run) return new Sim.Input(k == 0 ? firstYaw : runYaw, 1, k >= walk, false);
			if (k == run) return new Sim.Input(jumpYaw, 1, true, true);
			return k <= run + steer ? new Sim.Input(airYaw, 1, true, false) : null;
		}
	}

	private Script script;
	private boolean wantScript;
	private int stillTicks;
	private int pausesSaved;
	private int cornerTries;                      // on this block
	/** How long we keep working on a jump that would miss. (Stuck for 45 s warps back anyway, and falling costs the run too.) */
	private static final int HARD_TRIES = 40, HARD_TICKS = 800;
	private int blockedTicks;                     // waited this long on this block for someone's block to go
	private boolean blocked;

	/** Is there a block in the air between us and the target? */
	private boolean inTheWay(Level level) {
		int y0 = Math.min(current.getY(), target.getY()) + 1, y1 = Math.max(current.getY(), target.getY()) + 4;
		Vec3 a = Vec3.atCenterOf(current), b = Vec3.atCenterOf(target);
		double len = Math.hypot(b.x - a.x, b.z - a.z);
		for (int x = Math.min(current.getX(), target.getX()) - 1; x <= Math.max(current.getX(), target.getX()) + 1; x++)
			for (int z = Math.min(current.getZ(), target.getZ()) - 1; z <= Math.max(current.getZ(), target.getZ()) + 1; z++) {
				double px = x + 0.5 - a.x, pz = z + 0.5 - a.z;
				if (Math.abs(px * (b.z - a.z) - pz * (b.x - a.x)) / Math.max(len, 1e-6) > 1.3) continue;
				for (int y = y0; y <= y1; y++) {
					BlockPos q = new BlockPos(x, y, z);
					if (!q.equals(target) && !q.equals(current) && !level.getBlockState(q).getCollisionShape(level, q).isEmpty()) return true;
				}
			}
		return false;
	}

	/** If we let go now, do we stay on the block? */
	private boolean canBrake(Level level, LocalPlayer p, Sim.State from, Sim.Consts c, float yaw) {
		Sim.State b = from.copy();
		for (int k = 0; k < 8; k++) {
			Sim.step(b, new Sim.Input(yaw, k == 0 ? -1 : 0, false, false), level, p, c);
			if (!b.onGround || !supportedBy(level, b, platform)) return false;
		}
		return true;
	}

	/** Where to stand for it: the far end along the long way, the near side along the short way. */
	private Vec3 cornerFor(double y) {
		Vec3 mid = Vec3.atCenterOf(current);
		int dx = target.getX() - current.getX(), dz = target.getZ() - current.getZ();
		boolean alongX = Math.abs(dx) >= Math.abs(dz);
		double lng = -0.74, sde = 0.74;
		return new Vec3(mid.x + Integer.signum(dx) * (alongX ? lng : sde), y, mid.z + Integer.signum(dz) * (alongX ? sde : lng));
	}

	/** Try run-ups along the block with different walking starts, jump ticks and turns; keep the safest landing. */
	private Script searchScript(Level level, LocalPlayer p, Sim.State now, Sim.Consts c) {
		int dx = target.getX() - current.getX(), dz = target.getZ() - current.getZ();
		boolean alongX = Math.abs(dx) >= Math.abs(dz);
		float along = alongX ? (dx > 0 ? -90 : 90) : (dz > 0 ? 0 : 180);
		// which way turning toward the target goes from there
		float turn = Mth.wrapDegrees((float) (Mth.atan2(dz, dx) * 180 / Math.PI) - 90f - along) >= 0 ? 1 : -1;
		double floor = Math.min(target.getY(), current.getY()) - 0.5, best = 0.03;
		Script out = null;
		boolean room = false;
		Vec3 keep = aim;
		aim = Vec3.ZERO;
		// The jump has to start within a few hundredths of the edge. A first step at an angle shifts where the steps end
		// without costing speed later, so together with walking the first steps this finds the right spot from anywhere.
		for (int walk = 0; walk <= 5; walk++) for (float fy : new float[]{0, 15, -15, 24, -24, 32, -32, 39, -39, 45, -45, 52, -52}) {
			Sim.State g = now.copy();
			for (int run = 0; run <= 18; run++) {
				Sim.State n = g.copy();
				Sim.step(n, new Sim.Input(run == 0 ? along + fy : along, 1, run >= walk, false), level, p, c);
				boolean last = !n.onGround || !supportedBy(level, n, platform);
				if (last && run > walk) for (float jy : new float[]{0, 4, 8, 12, 16, 20, 26}) {
					Sim.State j = g.copy();
					Sim.step(j, new Sim.Input(along + turn * jy, 1, true, true), level, p, c);
					if (j.onGround) continue;
					for (float ay : new float[]{0, 10, 20, 30}) for (int steer : new int[]{4, 8, 12}) {
						Sim.State a = j.copy();
						for (int t = 0; t < 20 && !a.onGround && a.y > floor; t++)
							Sim.step(a, new Sim.Input(t < steer ? along + turn * ay : yawTo(a, targetCenter()), 1, true, false), level, p, c);
						if (!a.onGround || !supportedBy(level, a, targetPlatform)) continue;
						double in = inside(a);
						if (room && in <= best) continue;
						boolean safe = withRoom(level, p, c, j, steer, along + turn * ay, floor);
						if (!safe && in <= best) continue;
						room |= safe;
						best = in;
						out = new Script();
						out.from = current; out.to = target;
						out.walk = walk; out.run = run; out.steer = steer;
						out.along = along; out.turn = turn;
						out.firstYaw = along + fy; out.runYaw = along; out.jumpYaw = along + turn * jy; out.airYaw = along + turn * ay;
					}
				}
				if (last) break;
				// not along the very side of the block: a few thousandths off and we'd slip off it
				if (platform.size() == 1 && Math.abs(alongX ? n.z - current.getZ() - 0.5 : n.x - current.getX() - 0.5) > 0.775) break;
				g = n;
			}
		}
		aim = keep;
		lastHard = String.format(java.util.Locale.ROOT, "%s -> %s corner jump %s", s(current), s(target), out == null ? "not found" : String.format(java.util.Locale.ROOT, "%.2f deep", best));
		return out;
	}

	/** Does it still land when we're a few thousandths of a block off? */
	private boolean withRoom(Level level, LocalPlayer p, Sim.Consts c, Sim.State j, int steer, float airYaw, double floor) {
		for (int i = 0; i < 4; i++) {
			Sim.State a = j.copy();
			a.x += i == 0 ? 0.008 : i == 1 ? -0.008 : 0;
			a.z += i == 2 ? 0.008 : i == 3 ? -0.008 : 0;
			for (int t = 0; t < 20 && !a.onGround && a.y > floor; t++)
				Sim.step(a, new Sim.Input(t < steer ? airYaw : yawTo(a, targetCenter()), 1, true, false), level, p, c);
			if (!a.onGround || !supportedBy(level, a, targetPlatform)) return false;
		}
		return true;
	}

	/** At the edge: work the jump out again from where we really are. */
	private void refine(Level level, LocalPlayer p, Sim.State now, Sim.Consts c, Script s) {
		double floor = Math.min(target.getY(), current.getY()) - 0.5, best = 0;
		boolean room = false;
		for (int jy = 0; jy <= 28; jy += 2) {
			Sim.State j = now.copy();
			Sim.step(j, new Sim.Input(s.along + s.turn * jy, 1, true, true), level, p, c);
			if (j.onGround) continue;
			for (int ay = 0; ay <= 40; ay += 5) for (int steer = 3; steer <= 12; steer += 3) {
				float air = s.along + s.turn * ay;
				Sim.State a = j.copy();
				for (int t = 0; t < 20 && !a.onGround && a.y > floor; t++)
					Sim.step(a, new Sim.Input(t < steer ? air : yawTo(a, targetCenter()), 1, true, false), level, p, c);
				if (!a.onGround || !supportedBy(level, a, targetPlatform)) continue;
				double in = inside(a);
				if (room && in <= best) continue;
				boolean safe = withRoom(level, p, c, j, steer, air, floor);
				if (!safe && in <= best) continue;
				room |= safe;
				best = in;
				s.jumpYaw = s.along + s.turn * jy;
				s.airYaw = air;
				s.steer = steer;
			}
		}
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

	private static final int REST = 20 * 120, MAX_RESTS = 10;
	private int resting, rests;

	private void startWarp(String why) {
		if (why.startsWith("fell") || why.startsWith("falling") || why.startsWith("stuck") || why.startsWith("no ")) {
			String open = mc.screen == null ? "none" : mc.screen.getClass().getSimpleName();
			saveBlackbox("bot: " + why + ", status " + status + ", open screen " + open);
		}
		reset();
		release();
		if (!warp.begin(why)) {
			if (++rests > MAX_RESTS) {
				setEnabled(false);
				ParkourBot.say("§cParkour bot OFF");
			} else {
				resting = REST;
				ParkourBot.say("§eResting 2 minutes§r, then trying again (" + rests + " of " + MAX_RESTS + "). J turns the bot off.");
			}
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
		// Our own course, when we can tell it from the other players' ones.
		boolean lost = p.onGround() && botTick - landTick > 100;      // 5 s on one block: our idea of the course must be wrong
		BlockPos ours = lost ? null : course.next(current);
		if (ours != null && !visited.contains(ours) && standable(level, ours)) return ours;
		boolean picky = !lost && course.knowsShape() && nothingOfOurs < 25;
		BlockPos goal = course.firstAhead(visited);
		if (goal != null && !lost && nothingOfOurs < 25 && !course.atEnd(current)) {
			BlockPos hop = course.exactly(course.hops(current, goal), lastFrom, current, goal, at -> stepsFrom(level, at));
			if (hop != null && !visited.contains(hop) && standable(level, hop)) return hop;
		}
		if (picky) {
			if (course.atEnd(current)) return null;             // ours is still coming, the others aren't it
			if (goal != null && goal.closerThan(current, 18)) {
				BlockPos hop = course.bridge(lastFrom, current, goal, at -> stepsFrom(level, at));
				if (hop != null) return hop;
			}
		}
		BlockPos best = null;
		double bestScore = 1e9, newerDist = 1e9;
		BlockPos newer = null;               // only if there's nothing else
		List<BlockPos> spawned = new ArrayList<>();
		int maxUp = 1 + (int) Math.floor(Math.max(0, Sim.Consts.of(p).jumpPower - 0.42) * 8);
		for (BlockPos base : platform.size() > 60 ? List.of(current) : platform) {
			for (int dy = minDy; dy <= maxUp; dy++) {
				for (int dx = -R; dx <= R; dx++) {
					for (int dz = -R; dz <= R; dz++) {
						if (dx * dx + dz * dz > R2) continue;
						BlockPos b = base.offset(dx, dy, dz);
						if (visited.contains(b) || platform.contains(b) || !standable(level, b)) continue;
						if (picky && (course.isForeign(b) || !course.fits(lastFrom, current, b))) continue;
						Long bb = born.get(b);
						if (bb != null && course.atStart(bb)) {
							double d = Vec3.atCenterOf(b).distanceTo(from);
							if (d < newerDist) { newerDist = d; newer = b; }
							continue;
						}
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
		if (best == null && newer != null && (!warp.on || onCourse || clearBlock(level, newer))) return newer;
		return best;
	}

	private BlockPos lastFrom;           // the block before the current one

	/** Blocks one jump of this course away that we haven't been on. */
	private List<BlockPos> stepsFrom(Level level, BlockPos at) {
		List<BlockPos> out = new ArrayList<>();
		for (int dy = -4; dy <= 1; dy++) for (int dx = -5; dx <= 5; dx++) for (int dz = -5; dz <= 5; dz++) {
			BlockPos b = at.offset(dx, dy, dz);
			if (course.step(at, b) && !visited.contains(b) && standable(level, b)) out.add(b);
		}
		return out;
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

	private Sim.Input pressed;               // what we want held down this tick

	/** Right before the game reads the keys: opening a menu may have let go of them since the start of the tick. */
	public void pressKeys() {
		if (pressed != null && enabled) keys(pressed);
	}

	private void keys(Sim.Input in) {
		var o = mc.options;
		o.keyUp.setDown(in.forward() > 0);
		o.keyDown.setDown(in.forward() < 0);
		o.keyLeft.setDown(in.strafe() > 0);
		o.keyRight.setDown(in.strafe() < 0);
		o.keyShift.setDown(false);
		o.keyJump.setDown(in.jump());
		o.keySprint.setDown(in.sprint());
	}

	void apply(LocalPlayer p, Sim.Input in) {
		lastInput = String.format(java.util.Locale.ROOT, "yaw=%.1f f=%d s=%d spr=%s jump=%s", in.yaw(), in.forward(), in.strafe(), in.sprint(), in.jump());
		float yaw = Mth.wrapDegrees(in.yaw());
		float old = p.getYRot();
		// keep the yaw continuous so the camera doesn't spin
		float y = old + Mth.wrapDegrees(yaw - old);
		p.setYRot(y);
		p.setYHeadRot(y);
		pressed = in;
		keys(in);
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
		boolean canSprint = p.getFoodData().getFoodLevel() > 6 || p.getAbilities().mayfly;
		p.setSprinting(in.sprint() && in.forward() > 0 && canSprint);
	}

	/**
	 * End of tick: the game copies the new view into the "previous" view when the player ticks, so our turn
	 * would show up as a jump. Put the old view back as "previous" so every rendered frame blends between them.
	 */
	public void afterTick() {
		LocalPlayer p = mc.player;
		pressed = null;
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
