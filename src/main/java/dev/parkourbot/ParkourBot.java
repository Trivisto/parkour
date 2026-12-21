package dev.parkourbot;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

public class ParkourBot implements ClientModInitializer {
	public static final Bot BOT = new Bot();
	public static final AutoTotem TOTEM = new AutoTotem();
	private static KeyMapping toggleKey;
	private int tick;
	private static int errors;

	@Override
	public void onInitializeClient() {
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("parkourbot", "main"));
		toggleKey = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.parkourbot.toggle", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, category));

		// Inputs must be set BEFORE the player moves this tick.
		ClientTickEvents.START_CLIENT_TICK.register(mc -> {
			while (toggleKey.consumeClick()) toggle();
			try {
				TOTEM.tick();
			} catch (Exception e) {
				TOTEM.set(false);
				e.printStackTrace();
				say("§cAuto totem stopped after an error: " + e);
			}
			try {
				BOT.tick();
				errors = 0;
			} catch (Exception e) {
				// one bad tick must not drop us mid-jump: skip it and keep going
				if (++errors == 1) e.printStackTrace();
				if (errors > 100) {
					BOT.setEnabled(false);
					say("§cParkour bot stopped after repeated errors: " + e);
				}
			}
		});
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			BOT.afterTick();
			if (++tick % 4 == 0) BOT.showStatus();
		});
		ClientPlayConnectionEvents.DISCONNECT.register((h, mc) -> BOT.setEnabled(false));
		loadSettings();
		BOT.ads.load();
		ClientPlayConnectionEvents.JOIN.register((h, s, mc) -> loadAccount());
		// server messages (the parkour plugin's "You receive +$5000 to your account")
		net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents.GAME.register((msg, overlay) -> {
			BOT.onServerMessage(msg.getString());
			if (!overlay) BOT.ads.onChat(msg.getString());
		});
		// chat on servers without a chat plugin
		net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents.CHAT.register((msg, signed, from, type, time) -> BOT.ads.onChat("<" + msg.getString()));
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, reg) -> ExtraCommands.register(dispatcher));

		ClientCommandRegistrationCallback.EVENT.register((dispatcher, reg) -> dispatcher.register(literal("parkour")
				.executes(c -> { toggle(); return 1; })
				.then(literal("on").executes(c -> { set(true); return 1; }))
				.then(literal("off").executes(c -> { if (BOT.enabled) toggle(); return 1; }))
				.then(literal("wait")
						.executes(c -> { say((BOT.turbo ? "TURBO mode. " : BOT.elite ? "ELITE mode. " : "") + "Waits " + BOT.settleTicks / 20.0 + "s before each jump (to see the closest block). /parkour wait <seconds>, /parkour wait elite or /parkour wait turbo"); return 1; })
						.then(literal("turbo").executes(c -> {
							BOT.elite = true;
							BOT.turbo = true;
							BOT.settleTicks = 6;
							saveSettings();
							say("§dTURBO mode§r: elite, plus it jumps again the moment it lands (keeping its sprint) when the next block was already in sight and the jump checks out clean. /parkour wait elite or /parkour wait 1 to go back.");
							return 1;
						}))
						.then(literal("elite").executes(c -> {
							BOT.elite = true;
							BOT.turbo = false;
							BOT.settleTicks = 6;
							saveSettings();
							say("§6ELITE mode§r: looks ahead mid-air, jumps the moment it lands, keeps sprinting. /parkour wait 1 for normal.");
							return 1;
						}))
						.then(net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument("seconds", com.mojang.brigadier.arguments.FloatArgumentType.floatArg(0, 10))
								.executes(c -> {
									BOT.settleTicks = Math.round(com.mojang.brigadier.arguments.FloatArgumentType.getFloat(c, "seconds") * 20);
									BOT.elite = false;
									BOT.turbo = false;
									saveSettings();
									say("Now waits " + BOT.settleTicks / 20.0 + "s before each jump.");
									return 1;
								})))
				.then(literal("autowarp")
						.executes(c -> { say("Auto-warp is " + (BOT.warp.on ? "§aON" : "§cOFF") + "§r: off the course it runs /" + BOT.warp.command
								+ ", walks to the nearest gold pressure plate and starts again. /parkour autowarp on|off|now, /parkour autowarp command <command>"); return 1; })
						.then(literal("on").executes(c -> { BOT.warp.on = true; saveSettings(); say("Auto-warp §aON§r (/" + BOT.warp.command + ")"); return 1; }))
						.then(literal("off").executes(c -> { BOT.warp.on = false; BOT.warp.cancel(); saveSettings(); say("Auto-warp §cOFF"); return 1; }))
						.then(literal("now").executes(c -> {
							if (!BOT.enabled) BOT.setEnabled(true);
							BOT.warp.on = true;
							BOT.warpNow();
							return 1;
						}))
						.then(literal("command").then(net.fabricmc.fabric.api.client.command.v2.ClientCommandManager
								.argument("command", com.mojang.brigadier.arguments.StringArgumentType.greedyString())
								.executes(c -> {
									String cmd = com.mojang.brigadier.arguments.StringArgumentType.getString(c, "command").trim();
									while (cmd.startsWith("/")) cmd = cmd.substring(1);
									if (cmd.isEmpty()) return 0;
									BOT.warp.command = cmd;
									saveSettings();
									say("Auto-warp command is now /" + cmd);
									return 1;
								}))))
				.then(literal("cap")
						.executes(c -> { say(BOT.rewardCap > 0 ? "Starts over the moment it reaches §e" + BOT.rewardCap + "§r blocks (the server pays nothing after that). /parkour cap <blocks> (0 = off)" : "Cap is §cOFF§r. /parkour cap <blocks>"); return 1; })
						.then(net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument("blocks", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 100000))
								.executes(c -> {
									BOT.rewardCap = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "blocks");
									saveSettings();
									say(BOT.rewardCap > 0 ? "Now starts over at " + BOT.rewardCap + " blocks." : "Cap OFF.");
									return 1;
								})))
				.then(literal("reward")
						.executes(c -> { say(BOT.rewardEvery > 0 ? "Warps and starts over after §e" + BOT.rewardEvery + "§r blocks with no \"You receive $...\" message. /parkour reward <blocks> (0 = off)"
								: "Reward check is §cOFF§r. /parkour reward <blocks> to turn it on"); return 1; })
						.then(net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument("blocks", com.mojang.brigadier.arguments.IntegerArgumentType.integer(0, 10000))
								.executes(c -> {
									BOT.rewardEvery = com.mojang.brigadier.arguments.IntegerArgumentType.getInteger(c, "blocks");
									saveSettings();
									say(BOT.rewardEvery > 0 ? "Now warps after " + BOT.rewardEvery + " blocks with no money reward." : "Reward check OFF.");
									return 1;
								})))
				.then(literal("stats").executes(c -> { say("Jumps: " + BOT.jumps + ", landings: " + BOT.landings + (BOT.turbo ? ", turbo chain jumps: " + BOT.turboChains : "") + ", warps: " + BOT.warp.warps + ", rewards: " + BOT.rewards + ", runs lost: " + BOT.losses); return 1; }))));
	}

	private static void toggle() {
		if (!BOT.enabled) { set(true); return; }
		if (BOT.stopping) { set(false); return; }          // second press: stop right now
		BOT.requestStop();
		if (BOT.enabled) say("§eStopping after this landing§r (press J again to stop instantly)");
		else say("§cParkour bot OFF");
	}

	private static void set(boolean on) {
		BOT.setEnabled(on);
		say(on ? "§aParkour bot ON§r - stand on the first block and look roughly where the course goes. Press J to stop."
				: "§cParkour bot OFF");
		if (on && BOT.ads.on) say("§7It also tells chat about " + BOT.ads.clan + " every " + BOT.ads.schedule.every + " s. /clanad off to stop that.");
	}

	// ------------------------------------------------------------------ settings (config/parkourbot.properties)

	private static java.nio.file.Path settingsFile() {
		return net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("parkourbot.properties");
	}

	static void loadSettings() {
		java.nio.file.Path f = settingsFile();
		if (!java.nio.file.Files.exists(f)) return;
		java.util.Properties pr = new java.util.Properties();
		try (var in = java.nio.file.Files.newBufferedReader(f)) {
			pr.load(in);
			String mode = pr.getProperty("mode", "normal");
			BOT.elite = mode.equals("elite") || mode.equals("turbo");
			BOT.turbo = mode.equals("turbo");
			BOT.settleTicks = BOT.elite ? 6 : Math.max(0, Math.min(200, Integer.parseInt(pr.getProperty("waitTicks", "20").trim())));
			BOT.warp.on = Boolean.parseBoolean(pr.getProperty("autowarp", "true").trim());
			String cmd = pr.getProperty("warpCommand", "warp parkour").trim();
			while (cmd.startsWith("/")) cmd = cmd.substring(1);
			if (!cmd.isEmpty()) BOT.warp.command = cmd;
			BOT.rewardEvery = Math.max(0, Integer.parseInt(pr.getProperty("rewardEvery", "100").trim()));
			BOT.rewardCap = Math.max(0, Integer.parseInt(pr.getProperty("rewardCap", "2000").trim()));
		} catch (Exception e) {
			System.err.println("[parkourbot] couldn't read " + f + ": " + e);   // keep the defaults
		}
	}

	static void saveSettings() {
		java.util.Properties pr = new java.util.Properties();
		pr.setProperty("mode", BOT.turbo ? "turbo" : BOT.elite ? "elite" : "normal");
		pr.setProperty("waitTicks", Integer.toString(BOT.settleTicks));
		pr.setProperty("autowarp", Boolean.toString(BOT.warp.on));
		pr.setProperty("warpCommand", BOT.warp.command);
		pr.setProperty("rewardEvery", Integer.toString(BOT.rewardEvery));
		pr.setProperty("rewardCap", Integer.toString(BOT.rewardCap));
		try (var out = java.nio.file.Files.newBufferedWriter(settingsFile())) {
			pr.store(out, "Parkour Bot settings (also changed in game with /parkour wait and /parkour autowarp)");
		} catch (Exception e) {
			System.err.println("[parkourbot] couldn't save settings: " + e);
		}
	}

	// ------------------------------------------------------------------ settings of this account
	// (two accounts can run from the same .minecraft folder, so these can't be in the shared file)

	private static java.nio.file.Path accountFile;

	static void loadAccount() {
		String name = Minecraft.getInstance().getUser().getName().replaceAll("[^A-Za-z0-9_.-]", "_");
		java.nio.file.Path f = net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("parkourbot-account-" + name + ".properties");
		if (f.equals(accountFile)) return;            // already loaded: a rejoin must not undo "stopped, you were muted"
		accountFile = f;
		if (!java.nio.file.Files.exists(f)) return;
		java.util.Properties pr = new java.util.Properties();
		try (var in = java.nio.file.Files.newBufferedReader(f)) {
			pr.load(in);
			TOTEM.set(Boolean.parseBoolean(pr.getProperty("autototem", "false")));
			ClanAds ads = BOT.ads;
			ads.set(Boolean.parseBoolean(pr.getProperty("clanad", "false")));
			ads.answer = Boolean.parseBoolean(pr.getProperty("answer", "true"));
			ads.clan = pr.getProperty("clan", ads.clan);
			ads.schedule.every = Math.max(ExtraCommands.MIN_EVERY, Math.min(3600, Integer.parseInt(pr.getProperty("every", "60"))));
			ads.schedule.duo = Math.max(0, Math.min(2, Integer.parseInt(pr.getProperty("duo", "0"))));
			ads.stats.clear();
			for (String k : pr.stringPropertyNames()) {
				if (!k.startsWith("stats.")) continue;
				String[] v = pr.getProperty(k).split(",");
				ads.stats.put(k.substring(6), new int[]{Integer.parseInt(v[0]), Integer.parseInt(v[1])});
			}
		} catch (Exception e) {
			System.err.println("[parkourbot] couldn't read " + f + ": " + e);
		}
	}

	static void saveAccount() {
		if (accountFile == null) return;
		java.util.Properties pr = new java.util.Properties();
		ClanAds ads = BOT.ads;
		pr.setProperty("autototem", Boolean.toString(TOTEM.on));
		pr.setProperty("clanad", Boolean.toString(ads.wanted));
		pr.setProperty("answer", Boolean.toString(ads.answer));
		pr.setProperty("clan", ads.clan);
		pr.setProperty("every", Integer.toString(ads.schedule.every));
		pr.setProperty("duo", Integer.toString(ads.schedule.duo));
		ads.stats.forEach((m, s) -> pr.setProperty("stats." + m, s[0] + "," + s[1]));
		try (var out = java.nio.file.Files.newBufferedWriter(accountFile)) {
			pr.store(out, "Parkour Bot settings of this account (/autototem and /clanad)");
		} catch (Exception e) {
			System.err.println("[parkourbot] couldn't save " + accountFile + ": " + e);
		}
	}

	static void say(String s) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null) mc.player.displayClientMessage(Component.literal(s), false);
	}
}
