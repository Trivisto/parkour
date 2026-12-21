package dev.parkourbot;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

import java.util.ArrayList;
import java.util.List;

import static dev.parkourbot.ParkourBot.BOT;
import static dev.parkourbot.ParkourBot.TOTEM;
import static dev.parkourbot.ParkourBot.saveAccount;
import static dev.parkourbot.ParkourBot.say;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

/** /autototem and /clanad */
final class ExtraCommands {
	/** Shortest time between two ads of one account, in seconds. Faster than this gets you muted. */
	static final int MIN_EVERY = 30;

	static void register(CommandDispatcher<FabricClientCommandSource> d) {
		d.register(literal("autototem")
				.executes(c -> run(() -> say("Auto totem is " + onOff(TOTEM.on) + "§r. Totems on you: " + totems() + ", used since you started the game: " + TOTEM.used + ". /autototem on|off")))
				.then(literal("on").executes(c -> run(() -> {
					TOTEM.set(true);
					saveAccount();
					say("Auto totem §aON§r: always a totem in your offhand. You have " + totems() + ".");
				})))
				.then(literal("off").executes(c -> run(() -> {
					TOTEM.set(false);
					saveAccount();
					say("Auto totem §cOFF");
				}))));

		d.register(literal("clanad")
				.executes(c -> run(ExtraCommands::status))
				.then(literal("on").executes(c -> run(() -> { BOT.ads.set(true); saveAccount(); status(); })))
				.then(literal("off").executes(c -> run(() -> { BOT.ads.set(false); saveAccount(); status(); })))
				.then(literal("now").executes(c -> run(() -> BOT.ads.sayNow(null, BOT.enabled))))
				.then(literal("list").executes(c -> run(ExtraCommands::list)))
				.then(literal("stats").executes(c -> run(ExtraCommands::list)))
				.then(literal("say").then(argument("number", IntegerArgumentType.integer(1)).executes(c -> run(() -> {
					String m = line(IntegerArgumentType.getInteger(c, "number"));
					if (m == null) return;
					BOT.ads.sayNow(m, BOT.enabled);
					if (BOT.enabled) say("Saying it on the next block: §7" + BOT.ads.text(m));
				}))))
				.then(literal("toggle").then(argument("number", IntegerArgumentType.integer(1)).executes(c -> run(() -> {
					String m = line(IntegerArgumentType.getInteger(c, "number"));
					if (m == null) return;
					if (!BOT.ads.off.remove(m)) BOT.ads.off.add(m);
					saveMessages();
					list();
				}))))
				.then(literal("use")
						.then(literal("all").executes(c -> run(() -> { BOT.ads.off.clear(); saveMessages(); list(); })))
						.then(argument("numbers", StringArgumentType.greedyString()).executes(c -> run(() -> use(StringArgumentType.getString(c, "numbers"))))))
				.then(literal("answer")
						.then(literal("on").executes(c -> run(() -> { BOT.ads.answer = true; saveAccount(); status(); })))
						.then(literal("off").executes(c -> run(() -> { BOT.ads.answer = false; saveAccount(); status(); }))))
				.then(literal("reload").executes(c -> run(() -> { BOT.ads.load(); say("Loaded " + BOT.ads.messages.size() + " clan messages from config/parkourbot-clan-ads.txt"); })))
				.then(literal("add").then(argument("message", StringArgumentType.greedyString()).executes(c -> run(() -> {
					String m = StringArgumentType.getString(c, "message").replace("§", "").trim();
					if (m.isEmpty() || m.startsWith("/") || BOT.ads.messages.contains(m)) { say("§cThat's empty, a command, or already in the list."); return; }
					BOT.ads.messages.add(m);
					saveMessages();
					say("Added as number " + BOT.ads.messages.size() + ": §7" + BOT.ads.text(m));
				}))))
				.then(literal("remove").then(argument("number", IntegerArgumentType.integer(1)).executes(c -> run(() -> {
					String m = line(IntegerArgumentType.getInteger(c, "number"));
					if (m == null) return;
					BOT.ads.messages.remove(m);
					BOT.ads.off.remove(m);
					saveMessages();
					say("Removed: §7" + BOT.ads.text(m));
				}))))
				.then(literal("every").then(argument("seconds", IntegerArgumentType.integer(MIN_EVERY, 3600)).executes(c -> run(() -> {
					BOT.ads.schedule.every = IntegerArgumentType.getInteger(c, "seconds");
					saveAccount();
					status();
				}))))
				.then(literal("clan").then(argument("name", StringArgumentType.word()).executes(c -> run(() -> {
					BOT.ads.clan = StringArgumentType.getString(c, "name");
					saveAccount();
					status();
				}))))
				.then(literal("duo")
						.executes(c -> run(ExtraCommands::status))
						.then(literal("off").executes(c -> run(() -> duo(0))))
						.then(literal("1").executes(c -> run(() -> duo(1))))
						.then(literal("2").executes(c -> run(() -> duo(2))))));
	}

	private static int run(Runnable r) {
		r.run();
		return 1;
	}

	private static String onOff(boolean on) {
		return on ? "§aON" : "§cOFF";
	}

	private static int totems() {
		var p = Minecraft.getInstance().player;
		return p == null ? 0 : AutoTotem.count(p);
	}

	private static void saveMessages() {
		try {
			BOT.ads.save();
		} catch (java.io.IOException e) {
			say("§cCouldn't save the messages: " + e);
		}
	}

	private static void duo(int n) {
		BOT.ads.schedule.duo = n;
		saveAccount();
		status();
		if (n > 0) say("§7Now do §f/clanad duo " + (3 - n) + "§7 on the other account, with the same /clanad every.");
	}

	private static void status() {
		ClanAds a = BOT.ads;
		int every = a.schedule.every;
		say("Clan messages for §e" + a.clan + "§r: " + onOff(a.on) + "§r, " + a.lines().size() + " of " + a.messages.size() + " lines, every " + every + " s while the bot runs"
				+ (a.schedule.duo == 0 ? "" : ". §dDuo§r: this is account " + a.schedule.duo + ", together one every " + every / 2 + " s")
				+ (a.answer ? ". Answers players who ask for a clan" : "")
				+ (a.on ? ". Next in " + a.schedule.secondsLeft(a.clock.getAsLong()) + " s" : "") + ". Sent: " + a.sent);
	}

	/** Line number n, or null (and says so). */
	private static String line(int n) {
		BOT.ads.loadIfChanged();
		if (n <= BOT.ads.messages.size()) return BOT.ads.messages.get(n - 1);
		say("§cThere are only " + BOT.ads.messages.size() + " lines. /clanad list");
		return null;
	}

	/** "/clanad use 1 4 7": only these lines. */
	private static void use(String numbers) {
		ClanAds a = BOT.ads;
		List<String> keep = new ArrayList<>();
		for (String s : numbers.trim().split("[ ,]+")) {
			if (!s.matches("\\d{1,4}")) { say("§cLike this: /clanad use 1 4 7"); return; }
			String m = s.matches("0+") ? null : line(Integer.parseInt(s));
			if (m == null) return;
			keep.add(m);
		}
		a.off.clear();
		a.off.addAll(a.messages);
		keep.forEach(a.off::remove);
		saveMessages();
		list();
	}

	/** Every line with buttons to click: on/off and say it now. */
	private static void list() {
		ClanAds a = BOT.ads;
		a.loadIfChanged();
		say("§e§lClan lines§r §7(open chat and click)");
		for (int i = 0; i < a.messages.size(); i++) {
			String m = a.messages.get(i);
			boolean on = !a.off.contains(m);
			int[] s = a.stats.getOrDefault(m, new int[2]);
			show(button(on ? "§a[ON]" : "§c[OFF]", "/clanad toggle " + (i + 1), on ? "Stop using this line" : "Use this line")
					.append(button(" §b[SAY]", "/clanad say " + (i + 1), "Say this one now"))
					.append((on ? " §f" : " §8") + (i + 1) + ". " + a.text(m) + " §7(said " + s[0] + "x, " + s[1] + " applied)"));
		}
		int[] r = a.stats.get(ClanAds.ANSWERS);
		if (r != null) say("§7Answers to players who asked: said " + r[0] + "x, " + r[1] + " applied");
		int on = a.lines().size();
		if (on == 0) say("§cAll lines are off, so it only answers players who ask.");
		else if (on < 4) say("§6Only " + on + (on == 1 ? " line is" : " lines are") + " on.§r Repeating the same text gets people muted, 4 or more is safer.");
	}

	private static MutableComponent button(String label, String command, String hint) {
		return Component.literal(label).withStyle(st -> st.withClickEvent(new ClickEvent.RunCommand(command))
				.withHoverEvent(new HoverEvent.ShowText(Component.literal(hint))));
	}

	private static void show(Component c) {
		var p = Minecraft.getInstance().player;
		if (p != null) p.displayClientMessage(Component.empty().append(c), false);
	}
}
