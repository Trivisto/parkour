package dev.parkourbot;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;

/** Two accounts for 10 hours of made-up play, no game needed: is there one ad every ~30 s, and never the same one twice in a row? */
public final class AdScheduleCheck {
	public static void main(String[] a) {
		List<String> r = run();
		r.forEach(System.out::println);
		if (r.stream().anyMatch(s -> s.contains("FAIL"))) System.exit(1);
	}

	public static List<String> run() {
		List<String> out = new ArrayList<>();
		out.add(simulate("SOLO", false, 0));
		out.add(simulate("DUO", true, 0));
		out.add(simulate("DUO, clocks 2 s apart", true, 2000));
		out.add(simulate("DUO, often off the course", true, -1));
		return out;
	}

	private static String simulate(String name, boolean duo, long skew) {
		boolean breaks = skew < 0;
		if (breaks) skew = 0;
		Random r = new Random(5);
		int n = 10;
		AdSchedule[] acc = duo ? new AdSchedule[]{new AdSchedule(1), new AdSchedule(2)} : new AdSchedule[]{new AdSchedule(1)};
		if (duo) { acc[0].duo = 1; acc[1].duo = 2; }
		long start = 1_790_000_000_000L, prevAny = 0, minAny = Long.MAX_VALUE, maxAny = 0, minOwn = Long.MAX_VALUE;
		long[] prevOwn = new long[2], busyUntil = new long[2];
		int total = 0, repeats = 0, last = -1;
		int[] uses = new int[n];
		for (long t = start; t < start + 36_000_000L; t += 50) {
			for (int i = 0; i < acc.length; i++) {
				// it can only talk when it stands on a block: every 0.5-1.5 s, sometimes a restart of 10-40 s
				if (t < busyUntil[i]) continue;
				busyUntil[i] = t + 500 + r.nextInt(1000) + (breaks && r.nextInt(60) == 0 ? 10_000 + r.nextInt(30_000) : 0);
				long now = t + i * skew;
				if (!acc[i].due(now)) continue;
				int m = acc[i].pick(now, n, last);
				acc[i].sent(now);
				if (m == last) repeats++;
				last = m;
				uses[m]++;
				total++;
				if (prevAny > 0) { minAny = Math.min(minAny, t - prevAny); maxAny = Math.max(maxAny, t - prevAny); }
				if (prevOwn[i] > 0) minOwn = Math.min(minOwn, t - prevOwn[i]);
				prevAny = prevOwn[i] = t;
			}
		}
		int lo = Integer.MAX_VALUE, hi = 0;
		for (int u : uses) { lo = Math.min(lo, u); hi = Math.max(hi, u); }
		double perMinute = total / 600.0;
		boolean pass = repeats == 0 && (breaks ? minAny >= 14_000 && minOwn >= 44_000
				: duo ? perMinute > 1.99 && minAny >= 26_000 && maxAny <= 34_000 && minOwn >= 57_000
				: perMinute > 0.95 && minOwn >= 60_000) && hi - lo <= hi * (breaks ? 0.25 : 0.15);
		return String.format("%s: %s %.2f ads a minute, %.1f-%.1f s apart, same account at least %.1f s apart, same text twice in a row %d times, each text used %d-%d times",
				name, pass ? "PASS" : "FAIL", perMinute, minAny / 1000.0, maxAny / 1000.0, minOwn / 1000.0, repeats, lo, hi);
	}
}
