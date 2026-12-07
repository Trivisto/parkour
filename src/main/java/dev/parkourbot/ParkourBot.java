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

		ClientCommandRegistrationCallback.EVENT.register((dispatcher, reg) -> dispatcher.register(literal("parkour")
				.executes(c -> { toggle(); return 1; })
				.then(literal("on").executes(c -> { set(true); return 1; }))
				.then(literal("off").executes(c -> { if (BOT.enabled) toggle(); return 1; }))
				.then(literal("wait")
						.executes(c -> { say((BOT.elite ? "ELITE mode. " : "") + "Waits " + BOT.settleTicks / 20.0 + "s before each jump (to see the closest block). /parkour wait <seconds> or /parkour wait elite"); return 1; })
						.then(literal("elite").executes(c -> {
							BOT.elite = true;
							BOT.settleTicks = 6;
							say("§6ELITE mode§r: looks ahead mid-air, jumps the moment it lands, keeps sprinting. /parkour wait 1 for normal.");
							return 1;
						}))
						.then(net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument("seconds", com.mojang.brigadier.arguments.FloatArgumentType.floatArg(0, 10))
								.executes(c -> {
									BOT.settleTicks = Math.round(com.mojang.brigadier.arguments.FloatArgumentType.getFloat(c, "seconds") * 20);
									BOT.elite = false;
									say("Now waits " + BOT.settleTicks / 20.0 + "s before each jump.");
									return 1;
								})))
				.then(literal("stats").executes(c -> { say("Jumps: " + BOT.jumps + ", landings: " + BOT.landings); return 1; }))));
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
	}

	static void say(String s) {
		Minecraft mc = Minecraft.getInstance();
		if (mc.player != null) mc.player.displayClientMessage(Component.literal(s), false);
	}
}
