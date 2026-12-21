package dev.parkourbot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.sounds.SoundEvents;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Clan recruiting while the bot runs: once a minute it stops on a block, says one of the messages in chat, and goes
 * on. If a player just asked for a clan, the next message answers them by name. Timing is in {@link AdSchedule}. Stops by itself when the server mutes us or keeps refusing the messages.
 */
public final class ClanAds {
	/** Edit these in config/parkourbot-clan-ads.txt (one per line). {clan} becomes the clan's name. */
	static final List<String> DEFAULTS = List.of(
			"yo who needs a clan? we got a base, a totem farm and a trims shop. /c join {clan}",
			"best clan base, best totem farm, best trims shop. thats the whole ad. /c join {clan}",
			"which clan has a totem farm? we do lol. /c join {clan}",
			"villager hall and xp farm coming very soon, come early: /c join {clan}",
			"base done, totem farm done, trims shop done. villager hall and xp farm very soon. /c join {clan}",
			"make ur armor look clean, we got the best trims shop on here. /c join {clan}",
			"tired of dying with no totem? we farm them. /c join {clan}",
			"new here? we dont care about ur gear or rank, we'll help u out. /c join {clan}",
			"need ppl to chill and build with? we're friendly fr. /c join {clan}",
			"chill clan, best base on the server. join if u want, no pressure: /c join {clan}");

	/** Said instead of the next one when a player just asked for a clan. {player} becomes their name. */
	static final List<String> REPLIES = List.of(
			"{player} join us, we got a base, a totem farm and a trims shop: /c join {clan}",
			"{player} come to ours, we're friendly and we got a totem farm: /c join {clan}",
			"{player} we got a base and a totem farm, villager hall and xp farm very soon: /c join {clan}");

	static final int MAX_LENGTH = 256;           // Minecraft's own limit for a chat message
	private static final int SETTLE = 4;         // ticks to stand still before talking
	private static final int AFTER = 10;         // ticks to stay on the block after talking
	private static final int REFUSALS = 3;       // refused this many times in a row: stop

	public boolean on;                           // off until the player turns it on: it talks in their name
	boolean wanted;                       // what the player chose (stays when the server makes us stop)
	private boolean now;                         // "/clanad now", "/clanad say 3"
	private String chosen;                       // the line "/clanad say 3" asked for
	boolean answer = true;                       // answer players who ask for a clan
	private String asker;                        // who asked last
	private long askedAt;
	private int answers;
	private String lastAnswer = "";
	static final String ANSWERS = "answers to players who ask";      // how they're listed in the stats
	public String clan = "Void_Warriors";
	final AdSchedule schedule = new AdSchedule(System.nanoTime());
	/** Milliseconds, shared by both accounts in duo mode. Tests swap these two out. */
	public LongSupplier clock = System::currentTimeMillis;
	public Consumer<String> sender = msg -> {
		LocalPlayer p = Minecraft.getInstance().player;
		if (p != null) p.connection.sendChat(msg);
	};

	List<String> messages = new ArrayList<>(DEFAULTS);
	final Set<String> off = new HashSet<>();                  // lines the player switched off
	private FileTime loaded;                                  // to notice edits, also by the other account's game
	final Map<String, int[]> stats = new LinkedHashMap<>();   // message -> {seen in chat, people who applied after it}
	public int sent;                                          // by this account, since the game started
	private boolean active;
	private int still, after = -1;
	private long sentAt = Long.MIN_VALUE / 2;
	private int refused;
	private String lastSeen;                                  // the last ad in chat, from us or a clanmate
	private long lastSeenAt = Long.MIN_VALUE / 2;

	// ------------------------------------------------------------------ on the course

	boolean active() {
		return active;
	}

	/** Is it time to stop on this block and say something? */
	boolean wants() {
		return (on || now) && (active || now || (schedule.due(clock.getAsLong()) && (asker != null || !lines().isEmpty())));
	}

	/** Every tick while stopping / standing on the block. Returns false once we're done and may jump on. */
	boolean tick(boolean standing) {
		active = true;
		if (after >= 0) {
			if (after-- > 0) return true;
			cancel();
			return false;
		}
		still = standing ? still + 1 : 0;
		if (still < SETTLE) return true;
		say();
		after = AFTER;
		return true;
	}

	void set(boolean enable) {
		on = wanted = enable;
		refused = 0;
		if (!enable) cancel();
	}

	/** The lines that are switched on. */
	List<String> lines() {
		return messages.stream().filter(m -> !off.contains(m)).toList();
	}

	/** Say this line (null = the next one) as soon as possible: on the next block, or right away when the bot is off. */
	void sayNow(String line, boolean botRunning) {
		if (line == null && asker == null && lines().isEmpty()) return;
		chosen = line;
		if (botRunning) now = true;
		else say();
	}

	void cancel() {
		active = false;
		still = 0;
		after = -1;
	}

	String status() {
		return after >= 0 ? "told chat about " + clan : "stopping to tell chat about " + clan;
	}

	private void say() {
		this.now = false;
		long now = clock.getAsLong();
		loadIfChanged();
		String msg = next(now);
		chosen = asker = null;
		if (msg == null) return;
		schedule.sent(now);
		sentAt = now;
		sent++;
		sender.accept(msg);
	}

	/** What to say now: the line the player picked, an answer to someone who asked in the last minute, or the next line. */
	private String next(long now) {
		if (chosen != null) return text(chosen);
		if (asker != null && answer && now - askedAt < 60_000) return lastAnswer = text(REPLIES.get(answers++ % REPLIES.size()).replace("{player}", asker));
		List<String> l = lines();
		return l.isEmpty() ? null : text(l.get(schedule.pick(now, l.size(), l.indexOf(lastSeen))));
	}

	String text(String template) {
		String s = template.replace("{clan}", clan).trim();
		return s.length() > MAX_LENGTH ? s.substring(0, MAX_LENGTH) : s;
	}

	// ------------------------------------------------------------------ what the server and players say

	private static final Pattern WAIT = Pattern.compile("please wait (\\d+) ?s\\w* before sending a message");
	private static final Pattern APPLIED = Pattern.compile("player (\\S+) has applied to join your clan");

	/** Any chat line. */
	void onChat(String line) {
		long now = clock.getAsLong();
		String low = line.toLowerCase(Locale.ROOT);
		if (asker != null && line.contains(asker + " ") && low.contains("/c join " + clan.toLowerCase(Locale.ROOT))) asker = null;   // answered already
		for (String m : lastAnswer.isEmpty() ? messages : java.util.stream.Stream.concat(messages.stream(), java.util.stream.Stream.of(ANSWERS)).toList()) {
			if (!line.contains(m.equals(ANSWERS) ? lastAnswer : text(m))) continue;
			stats.computeIfAbsent(m, k -> new int[2])[0]++;
			lastSeen = m;
			lastSeenAt = now;
			refused = 0;
			ParkourBot.saveAccount();
			return;
		}
		String who = ClanAsk.who(line, clan, Minecraft.getInstance().getUser().getName());
		if (who != null) {
			asker = who;
			askedAt = now;
			return;
		}
		// Players can type anything, so lines written by a player never count as the server talking.
		if (line.contains("⇨") || line.contains("-> me]") || line.contains("[me ->") || low.startsWith("[broadcast]") || low.startsWith("<")) return;

		Matcher a = APPLIED.matcher(low);
		if (a.find()) {
			String name = line.substring(a.start(1), a.end(1));
			boolean fromAd = lastSeen != null && now - lastSeenAt < 120_000;
			if (fromAd) stats.computeIfAbsent(lastSeen, k -> new int[2])[1]++;
			ParkourBot.saveAccount();
			ParkourBot.say("§a§l" + name + " wants to join the clan!§r" + (fromAd ? " §7(after: \"" + text(lastSeen) + "\")" : ""));
			LocalPlayer p = Minecraft.getInstance().player;
			if (p != null) p.playSound(SoundEvents.PLAYER_LEVELUP, 1f, 1f);
			return;
		}
		String me = Minecraft.getInstance().getUser().getName().toLowerCase(Locale.ROOT);
		if (on && (low.contains("you are muted") || low.contains(" muted " + me + " "))) {
			stop("the server muted you");
			return;
		}
		if (now - sentAt > 3000) return;              // not about our ad
		Matcher w = WAIT.matcher(low);
		if (w.find()) {
			schedule.waitFor(now, (Long.parseLong(w.group(1)) + 2) * 1000);
		} else if (low.contains("message cannot be sent")) {
			if (++refused >= REFUSALS) stop("the server refused " + REFUSALS + " messages in a row");
		}
	}

	private void stop(String why) {
		on = now = false;                             // not saved: next time you play it's on again
		cancel();
		ParkourBot.say("§cClan messages stopped: " + why + ".§r /clanad on to start them again.");
	}

	// ------------------------------------------------------------------ the message file

	static Path file() {
		return net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("parkourbot-clan-ads.txt");
	}

	private static final String OFF = "off:";

	/** Edited in a text editor, or by the other account's game? */
	void loadIfChanged() {
		try {
			if (Files.exists(file()) && !Files.getLastModifiedTime(file()).equals(loaded)) load();
		} catch (IOException e) {
			System.err.println("[parkourbot] couldn't check " + file() + ": " + e);
		}
	}

	/** Read the messages, or write the file with the built-in ones the first time. */
	void load() {
		try {
			if (!Files.exists(file())) {
				save();
				return;
			}
			List<String> l = new ArrayList<>();
			off.clear();
			loaded = Files.getLastModifiedTime(file());
			for (String s : Files.readAllLines(file())) {
				s = s.replace("§", "").trim();        // the server kicks you for sending that character
				boolean isOff = s.startsWith(OFF);
				if (isOff) s = s.substring(OFF.length()).trim();
				if (isOff) off.add(s);
				if (!s.isEmpty() && !s.startsWith("#") && !s.startsWith("/") && !l.contains(s)) l.add(s);
			}
			messages = l;
		} catch (IOException e) {
			System.err.println("[parkourbot] couldn't read " + file() + ": " + e);
		}
	}

	void save() throws IOException {
		List<String> l = new ArrayList<>();
		l.add("# Clan messages the bot says in chat, one per line. {clan} becomes the clan's name.");
		l.add("# \"" + OFF + "\" in front of a line switches it off. You can also click them on and off in game: /clanad list");
		for (String m : messages) l.add(off.contains(m) ? OFF + " " + m : m);
		Files.write(file(), l);
		loaded = Files.getLastModifiedTime(file());
	}
}
