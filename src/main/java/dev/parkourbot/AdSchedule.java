package dev.parkourbot;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * When to send a clan ad and which one. No Minecraft in here, so it can be tested on its own.
 *
 * Solo: at least "every" seconds between two ads.
 * Duo: two accounts share the clock. Account 1 gets the start of every period, account 2 the middle of it, so each
 * sends once per period and together there is one every half period. They never talk to each other: both just read
 * the PC's clock and use the same shuffled list, so they also never say the same thing one after the other.
 */
final class AdSchedule {
	int every = 60;                              // seconds between two ads of this account
	int duo;                                     // 0 = solo, 1 or 2 = which of the two accounts we are
	private long lastSent = Long.MIN_VALUE / 2;
	private long notBefore = Long.MIN_VALUE / 2; // the server told us to wait
	private long lastSlot = Long.MIN_VALUE;      // duo: the last turn we used
	private long soloCount;

	AdSchedule(long seed) {
		soloCount = Math.floorMod(seed, 1000L);
	}

	void reset() {
		lastSent = notBefore = Long.MIN_VALUE / 2;
		lastSlot = Long.MIN_VALUE;
	}

	private long period() {
		return every * 1000L;
	}

	private long offset() {
		return duo == 2 ? period() / 2 : 0;
	}

	private long slot(long now) {
		return Math.floorDiv(now - offset(), period());
	}

	boolean due(long now) {
		if (lastSent > now) reset();                 // the PC's clock was set back: don't wait for it to catch up
		if (now < notBefore) return false;
		if (duo == 0) return now - lastSent >= period();
		// Too late in our turn (off the course, mid-warp...): skip it, or we'd talk right on top of the other account.
		return slot(now) != lastSlot && Math.floorMod(now - offset(), period()) <= period() / 4 && now - lastSent >= period() / 2;
	}

	/** Seconds until the next ad may go out (0 = now). */
	long secondsLeft(long now) {
		if (due(now)) return 0;
		long at = duo == 0 ? lastSent + period() : (slot(now) + 1) * period() + offset();
		return Math.max(1, (Math.max(at, notBefore) - now + 999) / 1000);
	}

	/** Which message to send now, out of n. Never "last", the one that was in chat just before (-1 = none). */
	int pick(long now, int n, int last) {
		long k = duo == 0 ? soloCount : slot(now) * 2 + (duo - 1);
		int m = order(k, n);
		return n > 1 && m == last ? order(k + 1, n) : m;   // happens when a turn in between was skipped
	}

	void sent(long now) {
		lastSent = now;
		lastSlot = slot(now);
		soloCount++;
	}

	/** "Please wait N sec before sending a message again": that one didn't go out, try again after the wait. */
	void waitFor(long now, long ms) {
		notBefore = now + ms;
		lastSent = now - period();
		lastSlot = Long.MIN_VALUE;
	}

	/** The k-th message: every message once in a shuffled order, then a new order, never the same one twice in a row. */
	static int order(long k, int n) {
		if (n <= 2) return n <= 0 ? -1 : (int) Math.floorMod(k, (long) n);
		long round = Math.floorDiv(k, (long) n);
		List<Integer> now = shuffled(round, n);
		if (now.get(0).equals(shuffled(round - 1, n).get(n - 1))) Collections.swap(now, 0, 1);
		return now.get((int) Math.floorMod(k, (long) n));
	}

	private static List<Integer> shuffled(long round, int n) {
		List<Integer> l = new ArrayList<>();
		for (int i = 0; i < n; i++) l.add(i);
		Collections.shuffle(l, new Random(round * 0x9E3779B97F4A7C15L + n));
		return l;
	}
}
