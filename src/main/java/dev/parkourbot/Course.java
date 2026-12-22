package dev.parkourbot;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Knows which blocks are OUR course on an infinite-parkour server where other players' courses cross it.
 * When the server notices that we landed, it does two things at once: it removes the block behind us and places a
 * new one at the far end of our course. So a block that appears together with our old block vanishing is ours, and
 * one that appears at any other moment is somebody else's.
 * The vanishing also tells whether the server is keeping up with us. If it isn't, jumping on makes all our moves
 * arrive at once later, which looks like teleporting and ends the run.
 * On courses where nothing is ever removed this stays out of the way.
 */
final class Course {
	/** The server gets this long to notice a landing before we wait for it (ticks). */
	static final int LATE = 8;
	/** Longest wait for it. If it never noticed a landing after all, that wasn't lag: hardly wait the next times. */
	private static final int GIVE_UP = 60;
	/** The server misses a single landing about every 15 blocks, which is harmless. Lag is this many in a row. */
	private static final int IN_A_ROW = 3;

	private static final class Landing {
		final BlockPos behind;      // the block we came from: vanishes when the server notices this landing
		final long at;
		final int number;           // first landing of the run = 1
		long noticed = -1;
		boolean sure;               // saw its block vanish (not just that of a later landing)
		boolean paired;             // found the new block that came with it (or gave up on that)
		Landing(BlockPos behind, long at, int number) { this.behind = behind; this.at = at; this.number = number; }
	}

	private record Birth(BlockPos pos, long at) {}

	private final ArrayDeque<Landing> landings = new ArrayDeque<>();
	private final ArrayDeque<Birth> births = new ArrayDeque<>();
	private final LinkedHashSet<BlockPos> own = new LinkedHashSet<>();   // in the order they were placed
	private final java.util.Map<BlockPos, BlockPos> after = new java.util.HashMap<>();   // our block -> the one placed after it
	private final Set<BlockPos> foreign = new HashSet<>();
	private BlockPos beforeTail;
	private BlockPos tail;             // the last block of our course that we know of
	private int noticedInARow;
	private final java.util.Map<BlockPos, Integer> placedBy = new java.util.HashMap<>();   // our block -> number of the landing it came with
	private int landNo;
	private BlockPos lastLanded;
	private int ahead = 4, otherAhead, otherTimes;   // how many blocks the server keeps in front of us (kept between runs)
	private int steps, lowest;         // how far down this server's courses go (kept between runs)
	private final int[] drops = new int[5];   // how often each step down (0 to 4) came up
	private boolean removes;           // this server removes the blocks behind us (kept between runs)
	int waits;                         // times we waited for a server that was behind
	private boolean waiting;

	void reset() {
		landings.clear();
		births.clear();
		own.clear();
		after.clear();
		placedBy.clear();
		landNo = 0;
		lastLanded = null;
		foreign.clear();
		tail = beforeTail = null;
		noticedInARow = 0;
		waiting = false;
	}

	/** This server removes the blocks behind us, so we can tell our course apart. */
	boolean following() { return noticedInARow >= 3; }

	/** We know from earlier runs what this server's jumps look like, even before we can follow this one. */
	boolean knowsShape() { return following() || removes && steps >= 20; }

	/** Could b come after a on this server's courses? */
	boolean fits(BlockPos before, BlockPos a, BlockPos b) { return step(a, b) && turn(before, a, b) < 9; }

	boolean isForeign(BlockPos b) { return foreign.contains(b); }

	void landed(BlockPos from, BlockPos to, long tick) {
		lastLanded = to;
		if (from == null) return;
		landNo++;
		Integer by = placedBy.get(to);
		if (by != null) {
			int a = landNo - by;
			if (a == ahead) otherTimes = 0;
			else {
				otherTimes = a == otherAhead ? otherTimes + 1 : 1;
				otherAhead = a;
				if (otherTimes >= 5 && a >= 1) { ahead = a; otherTimes = 0; }
			}
		}
		landings.addLast(new Landing(from, tick, landNo));
		int dy = to.getY() - from.getY();
		if (dy >= -4 && dy <= 1) {
			steps++;
			// a wrong block now and then mustn't count: only what comes up regularly
			if (dy <= 0 && ++drops[-dy] >= 3 && drops[-dy] * 40 >= steps) lowest = Math.min(lowest, dy);
		}
		while (landings.size() > 12) landings.removeFirst();
	}

	void appeared(BlockPos b, long tick) {
		own.remove(b);
		after.remove(b);
		placedBy.remove(b);
		foreign.remove(b);
		births.addLast(new Birth(b, tick));
		while (births.size() > 400) births.removeFirst();
	}

	void vanished(BlockPos b, long tick) {
		own.remove(b);
		foreign.remove(b);
		births.removeIf(x -> x.pos.equals(b));
		boolean later = false;
		for (var it = landings.descendingIterator(); it.hasNext(); ) {
			Landing l = it.next();
			if (l.behind.equals(b) && !l.sure) {
				l.noticed = tick;
				l.sure = true;
				l.paired = false;
				if (++noticedInARow >= 3) removes = true;
				later = true;
			} else if (later && l.noticed < 0) {              // it noticed a later landing, so this one is history
				l.noticed = tick;
			}
		}
	}

	/** Once a tick, after the block news: which of the new blocks came with one of our landings? */
	void tick(long now) {
		for (boolean sure : new boolean[]{true, false}) for (Landing l : landings) {
			if (l.noticed < 0 || l.paired || l.sure != sure) continue;
			Birth best = null;
			double least = 1e9;
			int many = 0;
			for (Birth b : births) {
				if (Math.abs(b.at - l.noticed) > 1 || own.contains(b.pos)) continue;
				double t = tail == null ? 0 : turn(beforeTail, tail, b.pos);
				if (tail != null && (!step(tail, b.pos) || t >= 9)) continue;
				many++;
				// at the very same moment beats a tick off; then the nearer one (the server may catch up on two landings at once)
				double c = 4 * Math.abs(b.at - l.noticed) + t + (tail == null ? 0 : 0.5 * Math.sqrt(b.pos.distSqr(tail)));
				if (c < least) { least = c; best = b; }
			}
			if (best != null && (tail != null || many == 1)) {
				own.add(best.pos);
				placedBy.put(best.pos, l.number);
				if (tail != null) after.put(tail, best.pos);
				births.remove(best);
				beforeTail = tail;
				tail = best.pos;
				l.paired = true;
			} else if (now - l.noticed >= 2) {
				l.paired = true;
				if (l.sure) tail = beforeTail = null;    // lost track of the far end: pick it up again at the next landing
			}
		}
		// whatever is left after a moment came at some other time: another player's block
		while (!births.isEmpty() && now - births.peekFirst().at > 3) {
			Birth b = births.removeFirst();
			if (following() && tail != null) foreign.add(b.pos);
		}
		if (own.size() > 64) {
			BlockPos old = own.iterator().next();
			own.remove(old);
			after.remove(old);
			placedBy.remove(old);
		}
		if (foreign.size() > 2000) foreign.clear();
	}

	/** Could this be one jump of this server's courses? (measured on 280 MinePeak jumps, with some room) */
	boolean step(BlockPos a, BlockPos b) {
		int dx = b.getX() - a.getX(), dy = b.getY() - a.getY(), dz = b.getZ() - a.getZ(), d = dx * dx + dz * dz;
		return d >= 3 && d <= (dy > 0 ? 20 : 26) && dy >= (steps >= 20 ? lowest : -4) && dy <= 1;
	}

	/** The course seldom turns sharply and never right back: 0 = straight on, more = worse, 9 = can't be. */
	private static double turn(BlockPos before, BlockPos a, BlockPos b) {
		if (before == null) return 0;
		double ux = a.getX() - before.getX(), uz = a.getZ() - before.getZ(), vx = b.getX() - a.getX(), vz = b.getZ() - a.getZ();
		double cos = (ux * vx + uz * vz) / Math.max(1e-6, Math.hypot(ux, uz) * Math.hypot(vx, vz));
		return cos < -0.8 ? 9 : cos < -0.2 ? 2 - cos : 1 - cos;
	}

	/** The first of our known blocks that we haven't been on. */
	BlockPos firstAhead(Set<BlockPos> visited) {
		for (BlockPos b : own) if (!visited.contains(b)) return b;
		return null;
	}

	/**
	 * We lost track of the blocks right in front of us, but know one further on: the first hop of the smoothest way there.
	 * near gives the blocks one jump away from a block.
	 */
	BlockPos bridge(BlockPos before, BlockPos from, BlockPos goal, java.util.function.Function<BlockPos, java.util.List<BlockPos>> near) {
		BlockPos first = null;
		double best = 1e9;
		for (BlockPos a : near.apply(from)) {
			double c = cost(before, from, a);
			if (c >= 9) continue;
			if (a.equals(goal)) {
				if (c < best) { best = c; first = a; }
				continue;
			}
			for (BlockPos b : near.apply(a)) {
				double c2 = c + 0.3 + cost(from, a, b);
				if (c2 >= best) continue;
				if (b.equals(goal)) { best = c2; first = a; continue; }
				if (step(b, goal)) {
					double c3 = c2 + 0.3 + cost(a, b, goal);
					if (c3 < best) { best = c3; first = a; }
				}
			}
		}
		return best < 6 ? first : null;
	}

	/** How many jumps from here to that block of ours? The server always keeps the same number in front of us. -1 = unknown. */
	int hops(BlockPos from, BlockPos goal) {
		Integer by = placedBy.get(goal);
		if (by == null || lastLanded == null) return -1;
		return by + ahead - landNo - (from.equals(lastLanded) ? 0 : 1);
	}

	/** The first hop of the smoothest way that reaches goal in exactly this many jumps, or null. */
	BlockPos exactly(int hops, BlockPos before, BlockPos from, BlockPos goal, java.util.function.Function<BlockPos, java.util.List<BlockPos>> near) {
		if (hops < 1 || hops > 4) return null;
		BlockPos[] first = new BlockPos[1];
		walk(hops, hops, 0, before, from, goal, near, null, first, new double[]{1e9});
		return first[0];
	}

	private void walk(int all, int left, double cost, BlockPos before, BlockPos from, BlockPos goal,
			java.util.function.Function<BlockPos, java.util.List<BlockPos>> near, BlockPos start, BlockPos[] first, double[] best) {
		if (left == 1) {
			double c = cost + cost(before, from, goal);
			if (cost(before, from, goal) < 9 && c < best[0]) { best[0] = c; first[0] = start == null ? goal : start; }
			return;
		}
		if (from.distSqr(goal) > 30.0 * left * left) return;      // too far for the jumps that are left
		for (BlockPos b : near.apply(from)) {
			double c = cost(before, from, b);
			if (c >= 9 || cost + c >= best[0] || b.equals(goal) || b.equals(before)) continue;
			walk(all, left - 1, cost + c, from, b, goal, near, start == null ? b : start, first, best);
		}
	}

	private double cost(BlockPos before, BlockPos a, BlockPos b) {
		return !step(a, b) ? 9 : turn(before, a, b) + (foreign.contains(b) ? 1.5 : 0);
	}

	/** The block the server placed after this one of ours, or null if we don't know. */
	BlockPos next(BlockPos from) { return after.get(from); }

	/** We're on the last block the server gave us: whatever else is around isn't ours. */
	boolean atEnd(BlockPos from) { return following() && from.equals(tail); }

	/** True while the server still hasn't noticed the landing before this one. */
	boolean serverBehind(long now) {
		if (!following()) return false;
		Landing newest = landings.peekLast();
		int missed = 0;
		long youngest = 0;
		for (Landing l : landings) {
			if (l.noticed >= 0) { missed = 0; continue; }
			if (l == newest) continue;
			if (now - l.at >= LATE) { missed++; youngest = now - l.at; }
		}
		// (once it took too long it wasn't lag either: go on)
		boolean behind = missed >= IN_A_ROW && youngest <= GIVE_UP;
		if (behind && !waiting) waits++;
		waiting = behind;
		return behind;
	}
}
