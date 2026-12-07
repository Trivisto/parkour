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

	// ------------------------------------------------------------------ public control

	public void setEnabled(boolean on) {
		enabled = on;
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
	}

	/** Stop safely: never let go of the controls in the middle of a jump. */
	public void requestStop() {
		LocalPlayer p = mc.player;
		if (!enabled) return;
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
			visited.removeIf(b -> !platform.contains(b) && level.hasChunkAt(b) && !standable(level, b));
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
					if (onTarget) landings++;
					current = support;
					platform = platformOf(level, support);
					visited.addAll(platform);
					target = null;
					if (elite && onTarget && preCandidate != null && standable(level, preCandidate)) {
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

		// 2) Where to next? Watch for a moment: blocks can load late or out of order, and we always want the closest.
		if (current != null && p.onGround() && !jumpedLastTick) {
			BlockPos closest = findTarget(level, p, noTargetTicks > 40);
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
				planRunup(level, p, now, consts);
			}
		}
		if (target != null && !standable(level, target)) {      // it vanished
			target = null;
		}

		// Elite: while flying, already look for the block after the one we're landing on.
		if (elite && target != null && !p.onGround()) {
			BlockPos savedCur = current;
			Set<BlockPos> savedPlat = platform;
			current = target;
			platform = targetPlatform;
			BlockPos nc = findTarget(level, p, false);
			current = savedCur;
			platform = savedPlat;
			if (nc != null && nc.equals(preCandidate)) preStable++;
			else { preCandidate = nc; preStable = 0; }
		}

		if (target == null) {
			waitTicks++;
			if (current == null) status = "looking for a block to stand on";
			else if (candidate == null) status = noTargetTicks > 40 ? "searching wider for the next block..." : "waiting for the next block...";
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

		// Big turn on the ground: turn smoothly first (feet stay put), then go.
		if (p.onGround() && !jumpedLastTick) {
			float want = yawTo(now, aimPoint());
			if (Math.abs(Mth.wrapDegrees(want - p.getYRot())) > (elite ? 100 : 30)) {
				status = "turning";
				holdStill(level, p, now, consts, runupPoint != null && !runupDone ? runupPoint : new Vec3(now.x, now.y, now.z));
				return;
			}
		}

		// 3) Plan this tick
		Sim.Input in = p.onGround() && !jumpedLastTick ? planGround(level, p, now, consts) : planAir(level, p, now, consts);
		apply(p, in);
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
				if (walkOff > jumpNow.score + 0.02 && walkOff > 0.3) {
					status = "walk off (drop) score " + fmt(walkOff);
					return run;
				}
			}
			if (jumpNow.score < 0.25 && edgeRefusals < 3) {
				// This jump would miss. Don't do it: go back and pick a better starting spot on the block.
				edgeRefusals++;
				status = "that jump would miss - finding a better spot";
				planRunupWide(level, p, now, c);
				runupDone = false;
				return new Sim.Input(p.getYRot(), 0, false, false);
			}
			status = "jump! (edge) score " + fmt(jumpNow.score);
			aim = jumpNow.aim;
			return jumpNow.first;
		}
		// For a lower block, also consider walking toward the edge (plain walk, no sprint) and dropping off.
		if (target.getY() < current.getY() && jumpNow.score < 0.45) {
			Sim.Input walk = new Sim.Input(yawTo(now, tc), 1, false, false);
			double walkOff = walkOffScore(level, p, now, c, walk);
			if (walkOff > Math.max(jumpNow.score, jumpLater.score) + 0.02 && walkOff > 0.3) {
				status = "walking off the edge (drop) score " + fmt(walkOff);
				return walk;
			}
		}
		// Jump now if it's already a clean landing and waiting doesn't make it clearly better.
		if (jumpNow.score >= (elite ? 0.32 : 0.38) && (elite || jumpNow.score + 0.04 >= jumpLater.score)) {
			status = "jump! score " + fmt(jumpNow.score);
			aim = jumpNow.aim;
			return jumpNow.first;
		}
		// Too close to need a run-up but jumping now isn't good either: fine-tune position first.
		if (jumpNow.score >= jumpLater.score + 0.08 && jumpNow.score > 0.3) {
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

	/**
	 * Landing quality, based on where the CENTER of the player is (that's what servers and parkour plugins check:
	 * the block right under your feet). 0.6 = dead center, 0.1 = center exactly on the edge, below 0.1 = the
	 * center hangs over air (the server may think you never landed). Bigger platforms count fully.
	 */
	private double inside(Sim.State s) {
		if (targetPlatform.size() > 1) return 0.6;
		double in = Math.min(Math.min(s.x - target.getX(), target.getX() + 1 - s.x),
				Math.min(s.z - target.getZ(), target.getZ() + 1 - s.z));
		return Mth.clamp(in, -0.3, 0.5) + 0.1;
	}

	// ------------------------------------------------------------------ waiting for the next block

	/** Stand in the middle of the current block (or at a point) until the next one shows up. Camera turns smoothly. */
	private void holdStill(Level level, LocalPlayer p, Sim.State now, Sim.Consts c, Vec3 point) {
		float yaw = smoothYaw(p, lookYaw(now));
		if (current == null || !p.onGround()) {
			apply(p, new Sim.Input(yaw, 0, false, false));
			return;
		}
		Vec3 mid = point != null ? point : Vec3.atCenterOf(current);
		if (platform.size() > 1 && point == null) {
			apply(p, new Sim.Input(yaw, 0, false, false));
			return;
		}
		// try every W/A/S/D combination for one tick and keep whatever ends up closest (and stays on)
		double best = 1e9;
		Sim.Input bestIn = new Sim.Input(yaw, 0, false, false);
		for (int fwd = -1; fwd <= 1; fwd++) {
			for (int str = -1; str <= 1; str++) {
				Sim.State s = now.copy();
				Sim.Input in = new Sim.Input(yaw, fwd, str, false, false);
				boolean ok = true;
				for (int k = 0; k < 5; k++) {
					Sim.step(s, k == 0 ? in : new Sim.Input(yaw, 0, false, false), level, p, c);
					if (!supportedBy(level, s, platform)) { ok = false; break; }
				}
				double d = Math.hypot(s.x - mid.x, s.z - mid.z) + Math.hypot(s.vx, s.vz) * 3;
				if (ok && d < best - 1e-9) {
					best = d;
					bestIn = in;
				}
			}
		}
		if (Math.hypot(now.x - mid.x, now.z - mid.z) < (point != null ? 0.05 : 0.12) && Math.hypot(now.vx, now.vz) < 0.02) {
			bestIn = new Sim.Input(yaw, 0, false, false);
		}
		apply(p, bestIn);
	}

	/** Where the camera should face while standing: the next block, else the way we're going. */
	private float lookYaw(Sim.State now) {
		if (target != null) return yawTo(now, aimPoint());
		if (candidate != null) return yawTo(now, Vec3.atCenterOf(candidate));
		if (travelDir != null) return (float) (Mth.atan2(travelDir.z, travelDir.x) * (180.0 / Math.PI)) - 90f;
		return mc.player.getYRot();
	}

	/** Ease the camera toward a yaw instead of snapping. */
	private float smoothYaw(LocalPlayer p, float want) {
		float cur = p.getYRot();
		float diff = Mth.wrapDegrees(want - cur);
		float max = elite ? 30f : 16f;
		if (Math.abs(diff) < 0.5f) return cur + diff;
		return cur + Mth.clamp(diff * 0.35f, -max, max);
	}

	/** A wider search for a starting spot: try points all around the block's edge. */
	private void planRunupWide(Level level, LocalPlayer p, Sim.State now, Sim.Consts c) {
		Vec3 mid = Vec3.atCenterOf(current);
		double bestScore = -1e9;
		Vec3 bestPt = null;
		for (int i = 0; i < 9; i++) {
			double ox = i == 8 ? 0 : 0.6 * Math.cos(i * Math.PI / 4), oz = i == 8 ? 0 : 0.6 * Math.sin(i * Math.PI / 4);
			Sim.State t = now.copy();
			t.x = mid.x + ox; t.z = mid.z + oz; t.vx = 0; t.vz = 0; t.onGround = true;
			if (!supportedBy(level, t, platform)) continue;
			double sc = bestRunScore(level, p, t, c);
			if (sc > bestScore) { bestScore = sc; bestPt = new Vec3(t.x, now.y, t.z); }
		}
		runupPoint = bestPt;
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

	// ------------------------------------------------------------------ finding blocks

	private BlockPos findTarget(Level level, LocalPlayer p, boolean wide) {
		int R = wide ? 8 : 6, R2 = wide ? 64 : 42, minDy = wide ? -20 : -8;
		Vec3 from = Vec3.atCenterOf(current);
		Vec3 dir = travelDir;
		if (dir == null) {
			Vec3 look = p.getLookAngle();
			dir = new Vec3(look.x, 0, look.z);
			dir = dir.lengthSqr() < 1e-4 ? new Vec3(0, 0, 1) : dir.normalize();
		}
		BlockPos best = null;
		double bestScore = 1e9;
		int maxUp = 1 + (int) Math.floor(Math.max(0, Sim.Consts.of(p).jumpPower - 0.42) * 8);
		for (BlockPos base : platform.size() > 60 ? List.of(current) : platform) {
			for (int dy = minDy; dy <= maxUp; dy++) {
				for (int dx = -R; dx <= R; dx++) {
					for (int dz = -R; dz <= R; dz++) {
						if (dx * dx + dz * dz > R2) continue;
						BlockPos b = base.offset(dx, dy, dz);
						if (visited.contains(b) || platform.contains(b) || !standable(level, b)) continue;
						Vec3 to = Vec3.atCenterOf(b).subtract(from);
						Vec3 flat = new Vec3(to.x, 0, to.z);
						double h = flat.length();
						double forward = h < 1e-3 ? 0 : flat.normalize().dot(dir);
						// the closest block wins; direction only breaks ties
						double score = to.length() - forward * 0.01;
						if (score < bestScore) {
							bestScore = score;
							best = b;
						}
					}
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

	private void apply(LocalPlayer p, Sim.Input in) {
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
		p.setSprinting(in.sprint() && in.forward() > 0);
	}

	/**
	 * End of tick: the game copies the new view into the "previous" view when the player ticks, so our turn
	 * would show up as a jump. Put the old view back as "previous" so every rendered frame blends between them.
	 */
	public void afterTick() {
		LocalPlayer p = mc.player;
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
		if (mc.player != null) mc.player.setSprinting(false);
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
