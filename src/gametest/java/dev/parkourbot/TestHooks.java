package dev.parkourbot;

import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Lets the in-game test reach the bot's insides. */
public final class TestHooks {
	public static void ads(boolean on, int every, int duo, LongSupplier clock, Consumer<String> sender) {
		ClanAds a = ParkourBot.BOT.ads;
		a.schedule.reset();
		a.schedule.every = every;
		a.schedule.duo = duo;
		a.clock = clock;
		a.sender = sender;
		a.stats.clear();
		a.sent = 0;
		if (on) {                                    // a file from an earlier test run may hold other lines
			a.messages = new java.util.ArrayList<>(ClanAds.DEFAULTS);
			a.off.clear();
			try { a.save(); } catch (java.io.IOException e) { throw new RuntimeException(e); }
		}
		a.set(on);
	}

	public static int seen() { return ParkourBot.BOT.ads.stats.values().stream().mapToInt(s -> s[0]).sum(); }

	public static int applied() { return ParkourBot.BOT.ads.stats.values().stream().mapToInt(s -> s[1]).sum(); }

	public static long secondsLeft() { return ParkourBot.BOT.ads.schedule.secondsLeft(ParkourBot.BOT.ads.clock.getAsLong()); }

	public static java.util.List<String> lines() { return ParkourBot.BOT.ads.messages.stream().map(ParkourBot.BOT.ads::text).toList(); }

	/** How many lines are on after reading the file again. */
	public static int linesAfterReload() {
		ParkourBot.BOT.ads.load();
		return ParkourBot.BOT.ads.lines().size();
	}

	public static String longest() { return ParkourBot.BOT.ads.messages.stream().map(ParkourBot.BOT.ads::text).max(java.util.Comparator.comparingInt(String::length)).orElse(""); }
}
