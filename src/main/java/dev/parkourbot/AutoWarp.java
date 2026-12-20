package dev.parkourbot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Consumer;

/**
 * When the bot is off the parkour (on land, fell, stuck, died): /warp parkour, walk to the nearest gold
 * (light weighted) pressure plate, step on it, and hand back to the bot to start the course again.
 */
public final class AutoWarp {
	enum Phase { IDLE, BRAKE, WARP, SETTLE, FIND, WALK, ON_PLATE }

	/** Recoveries in a row that didn't get back onto a course before we give up (no command spam). */
	static final int MAX_TRIES = 4;

	public boolean on = true;
	public String command = "warp parkour";
	/** Sends the command to the server (the in-game test swaps this out). */
	public Consumer<String> sender = cmd -> {
		LocalPlayer p = Minecraft.getInstance().player;
		if (p != null) p.connection.sendCommand(cmd);
	};
	int warps;                         // commands sent, total (for /parkour stats)

	private final Minecraft mc = Minecraft.getInstance();
	private Phase phase = Phase.IDLE;
	private int ticks, total;          // ticks in this phase / in this recovery
	private int tries;                 // recoveries since the bot last landed on a course block
	private int sends;                 // commands sent in this recovery
	private Vec3 mark;                 // where we were when we sent the command / stepped on the plate
	private String where = "";         // dimension at the mark
	private int findTries;
	private BlockPos plate;
	private List<BlockPos> path;
	private int wp, lastWp, stuck, repaths;
	private Vec3 prev;                 // last tick's position while walking (to notice the plate's teleport)
	private String status = "";

	boolean active() { return phase != Phase.IDLE; }

	String status() { return status; }

	void cancel() { phase = Phase.IDLE; }

	/** The bot landed on a real parkour block: the course is going fine again. */
	void onCourse() { tries = 0; }

	/** Start a recovery. Returns false if we've tried too often (the bot should stop). */
	boolean begin(String reason) {
		if (++tries > MAX_TRIES) {
			ParkourBot.say("§cParkour bot: tried " + MAX_TRIES + " warps in a row without getting back onto a course, stopping.§r (" + reason + ")");
			phase = Phase.IDLE;
			return false;
		}
		ParkourBot.say("§eOff the course§r (" + reason + "): /" + command + " and back to the gold pressure plate.");
		go(Phase.BRAKE);
		total = 0;
		sends = 0;
		findTries = 0;
		repaths = 0;
		return true;
	}

	private void go(Phase p) {
		phase = p;
		ticks = 0;
	}

	/** One tick in control of the player. Returns true when done: the bot should start the course from here. */
	boolean tick(Bot bot, LocalPlayer p, Level level) {
		ticks++;
		total++;
		Vec3 pos = p.position();
		switch (phase) {
			case BRAKE -> {
				// /warp teleports us wherever we are (mid-air too): send it right away, no time lost braking
				status = "off the course: warping";
				still(bot, p);
				send(p);
			}
			case WARP -> {
				status = "warping: /" + command;
				still(bot, p);
				if (moved(p)) {
					go(Phase.SETTLE);
				} else if (ticks > 80) {
					if (sends < 3) send(p);
					else go(Phase.FIND);          // didn't move us: maybe we're already at the warp
				}
			}
			case SETTLE -> {
				status = "warped, loading";
				still(bot, p);
				if ((ticks > 20 && p.onGround()) || ticks > 100) go(Phase.FIND);
			}
			case FIND -> {
				status = "looking for the gold pressure plate";
				still(bot, p);
				if (ticks % 10 != 1) break;
				List<BlockPos> plates = findPlates(level, p);
				BlockPos start = Nav.startCell(level, pos.x, pos.y, pos.z);
				path = plates.isEmpty() ? null : Nav.path(level, start, plates);
				if (path != null) {
					if (bot.debug) System.out.println("[PK-WARP] at " + pos + " start " + start + " path " + path);
					plate = path.get(path.size() - 1);
					wp = 1;
					lastWp = 1;
					stuck = 0;
					prev = null;
					go(Phase.WALK);
				} else if (++findTries >= 6) {
					ParkourBot.say(plates.isEmpty()
							? "§cNo gold pressure plate near here.§r Stand near it, or check /parkour autowarp command."
							: "§cCan't find a way to walk to the gold pressure plate.§r");
					return fail(bot);
				}
			}
			case WALK -> {
				if (prev != null && (pos.distanceTo(prev) > 4 || !dim(p).equals(where))) {
					// the server teleported us: the plate did its job
					mark = prev;
					go(Phase.ON_PLATE);
					break;
				}
				prev = pos;
				where = dim(p);
				if (walk(bot, p, level)) {
					mark = pos;
					where = dim(p);
					go(Phase.ON_PLATE);
				} else if (total > 20 * 120) {
					ParkourBot.say("§cTook too long walking to the plate.§r");
					return fail(bot);
				}
			}
			case ON_PLATE -> {
				status = "on the plate, starting";
				still(bot, p);
				// the server usually teleports us to the start: give it a moment, then go (also if nothing happens)
				if (moved(p)) {
					if (ticks > 10 || p.onGround()) return finish();
				} else if (ticks > 30) {
					return finish();
				}
			}
			default -> {}
		}
		return false;
	}

	private boolean finish() {
		phase = Phase.IDLE;
		status = "";
		return true;
	}

	private boolean fail(Bot bot) {
		phase = Phase.IDLE;
		bot.setEnabled(false);
		ParkourBot.say("§cParkour bot OFF");
		return false;
	}

	private void send(LocalPlayer p) {
		sends++;
		warps++;
		mark = p.position();
		where = dim(p);
		go(Phase.WARP);
		sender.accept(command);
	}

	private boolean moved(LocalPlayer p) {
		return mark != null && (p.position().distanceTo(mark) > 4 || !dim(p).equals(where));
	}

	private static String dim(LocalPlayer p) {
		return p.level().dimension().toString();
	}

	private void still(Bot bot, LocalPlayer p) {
		bot.apply(p, new Sim.Input(p.getYRot(), 0, false, false));
	}

	/** Gold pressure plates around us (feet cells), closest first. */
	static List<BlockPos> findPlates(Level level, LocalPlayer p) {
		List<BlockPos> out = new ArrayList<>();
		BlockPos c = p.blockPosition();
		int R = 40;
		BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
		for (int dy = -10; dy <= 10; dy++) {
			for (int dx = -R; dx <= R; dx++) {
				for (int dz = -R; dz <= R; dz++) {
					m.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
					if (level.getBlockState(m).is(Blocks.LIGHT_WEIGHTED_PRESSURE_PLATE)) out.add(m.immutable());
				}
			}
		}
		Vec3 pos = p.position();
		out.sort(Comparator.comparingDouble(b -> Vec3.atBottomCenterOf(b).distanceToSqr(pos)));
		return out.size() > 12 ? out.subList(0, 12) : out;
	}

	/** Follow the path one tick. Returns true once we stand on the plate. */
	private boolean walk(Bot bot, LocalPlayer p, Level level) {
		Vec3 pos = p.position();
		BlockPos feet = Nav.startCell(level, pos.x, pos.y, pos.z);
		if (plate.equals(feet) && p.onGround()) {                 // standing on it (that presses it)
			still(bot, p);
			return true;
		}
		// how far along are we? (we may have skipped a cell or two)
		for (int i = Math.min(path.size() - 1, wp + 4); i >= wp - 1 && i >= 0; i--) {
			BlockPos c = path.get(i);
			if (c.equals(feet) || (Math.hypot(pos.x - (c.getX() + 0.5), pos.z - (c.getZ() + 0.5)) < 0.45 && Math.abs(pos.y - c.getY()) < 1.0)) {
				wp = Math.min(path.size() - 1, Math.max(wp, i + 1));
				break;
			}
		}
		if (wp > lastWp) { lastWp = wp; stuck = 0; } else stuck++;
		BlockPos next = path.get(wp);
		Vec3 aim = new Vec3(next.getX() + 0.5, next.getY(), next.getZ() + 0.5);
		double dist = Math.hypot(aim.x - pos.x, aim.z - pos.z);
		boolean last = wp == path.size() - 1;

		// lost the path (pushed, fell, a door closed...): plan again from here
		if (dist > 3.5 || pos.y < next.getY() - 2.5 || stuck > 60) {
			if (++repaths > 6) {
				ParkourBot.say("§cKept getting stuck walking to the plate.§r");
				fail(bot);
				return false;
			}
			path = Nav.path(level, feet, List.of(plate));
			if (path == null) {
				List<BlockPos> plates = findPlates(level, p);
				path = Nav.path(level, feet, plates);
			}
			if (path == null || path.size() < 2) {
				ParkourBot.say("§cCan't find a way to walk to the gold pressure plate.§r");
				fail(bot);
				return false;
			}
			plate = path.get(path.size() - 1);
			wp = 1;
			lastWp = 1;
			stuck = 0;
			still(bot, p);
			return false;
		}
		status = "walking to the gold plate (" + (path.size() - wp) + " steps)";

		double ny = Nav.standY(level, next);
		boolean up = !Double.isNaN(ny) && ny - pos.y > 0.6;
		boolean swim = p.isInWater();
		// sprint on straight flat stretches only, and never for the last few steps
		boolean sprint = !last && wp + 4 < path.size() && straight(path, wp, 4) && p.getFoodData().getFoodLevel() > 6;
		boolean jump = swim || (up && p.onGround() && dist < 1.4) || (stuck > 25 && p.onGround() && stuck % 10 == 0);
		float yaw = (float) (Mth.atan2(aim.z - pos.z, aim.x - pos.x) * (180.0 / Math.PI)) - 90f;
		int fwd = 1;
		if (last && dist < 0.3) fwd = 0;                       // on top of it: let it slide to a stop
		bot.apply(p, new Sim.Input(yaw, fwd, sprint && fwd > 0, jump));
		return false;
	}

	private static boolean straight(List<BlockPos> path, int from, int n) {
		BlockPos a = path.get(from - 1 < 0 ? 0 : from - 1);
		int dx = path.get(from).getX() - a.getX(), dz = path.get(from).getZ() - a.getZ();
		for (int i = from; i < from + n && i + 1 < path.size(); i++) {
			BlockPos b = path.get(i), c = path.get(i + 1);
			if (c.getX() - b.getX() != dx || c.getZ() - b.getZ() != dz || c.getY() != b.getY()) return false;
		}
		return true;
	}
}
