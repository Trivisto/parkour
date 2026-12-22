package dev.parkourbot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * "/autototem on": keeps a totem in the offhand, all the time (also when the parkour bot is off). When one is used up
 * the next one goes in on the following tick. What was in the offhand goes to where the totem was.
 *
 * The click for that means "swap these two", not "put a totem in". An inventory update that was already on its way
 * can make the offhand look empty while the server has the totem there, and a second click would then take it back
 * out. So after every swap we have the server send the whole inventory, give that time to get here before believing an
 * empty offhand, and use another totem for the next try, which can only ever swap a totem for a totem.
 */
public final class AutoTotem {
	private static final int OFFHAND_BUTTON = 40;   // "press F over this slot"
	private static final int LOW = 3;
	private static final int NO_ANSWER = 100;       // ticks without an answer before we try again anyway

	public boolean on;
	public int used;                 // totems used up since the game started
	int swaps;                       // swap clicks sent
	private long now;
	private long swapAt = -1;        // tick of the last swap that isn't confirmed yet, -1 = none
	private boolean answered;        // an inventory from the server came after that swap (maybe still an older one)
	private int lastSlot = -1;       // where the last totem came from
	private int answerTicks;         // how long the server's answer took last time
	private int newlyUsed;
	private int refused, wait;       // times in a row the server really took it back, ticks until the next try
	private boolean warnedOut;

	void set(boolean enable) {
		on = enable;
		swapAt = -1;
		newlyUsed = refused = wait = 0;
		warnedOut = false;
	}

	/** The server says our totem just saved us. */
	public void onUsed() {
		if (!on) return;
		newlyUsed++;
		swapAt = -1;                 // it took the one in the offhand, so that swap did arrive
		refused = wait = 0;
		lastSlot = -1;
	}

	/** The server sent our whole inventory. */
	public void onFullInventory() {
		if (swapAt >= 0) answered = true;
	}

	/** By now the real answer to a swap is here. */
	private int patience() {
		LocalPlayer p = Minecraft.getInstance().player;
		PlayerInfo i = p == null ? null : p.connection.getPlayerInfo(p.getUUID());
		return Math.min(60, 10 + 2 * Math.max(answerTicks, i == null ? 0 : i.getLatency() / 50));
	}

	void tick() {
		now++;
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer p = mc.player;
		if (!on || p == null || mc.gameMode == null || !p.isAlive() || p.isSpectator()) {
			swapAt = -1;
			newlyUsed = 0;
			return;
		}
		if (wait > 0) wait--;
		boolean there = isTotem(p.getOffhandItem());
		int total = count(p);
		if (newlyUsed > 0) {
			used += newlyUsed;
			newlyUsed = 0;
			ParkourBot.say(total == 0 ? "§c§lThat was your last totem!" : "§6Totem used!§r " + (total <= LOW ? "§c" : "§a") + total + " left");
			if (total == 0) warnedOut = true;
		}
		if (there) {
			warnedOut = false;
			if (swapAt >= 0 && answered) {       // in, and the server agrees
				answerTicks = (int) Math.min(40, now - swapAt);
				swapAt = -1;
				lastSlot = -1;
				refused = 0;
			}
			return;
		}
		if (swapAt >= 0) {
			if (now - swapAt < (answered ? patience() : NO_ANSWER)) return;   // looks empty, but that may be old news: don't touch it
			swapAt = -1;
			wait = Math.min(100, 10 * refused++);                // the server really took it back: don't fight it every tick
		}
		if (total == 0) {
			if (!warnedOut) ParkourBot.say("§cAuto totem: no totems in your inventory.§r It puts one in your offhand as soon as you get one.");
			warnedOut = true;
			return;
		}
		// Only with our own inventory: in a shop or chest menu a click could buy, sell or move something.
		if (wait > 0 || p.containerMenu != p.inventoryMenu) return;
		int slot = find(p, lastSlot);
		if (slot < 0) return;
		lastSlot = slot;
		// An inventory number the server doesn't know makes it answer with everything it has, right after the swap.
		p.inventoryMenu.stateId = (p.inventoryMenu.stateId + 16384) & 32767;
		mc.gameMode.handleInventoryMouseClick(p.inventoryMenu.containerId, slot, OFFHAND_BUTTON, ClickType.SWAP, p);
		swaps++;
		swapAt = now;
		answered = false;
	}

	/** Menu slot of the totem to use next: from the backpack first, the hotbar last, and not the avoided one if there's another. */
	private static int find(LocalPlayer p, int avoid) {
		Inventory inv = p.getInventory();
		int hotbar = -1, avoided = -1;
		for (Slot s : p.inventoryMenu.slots) {
			int i = s.getContainerSlot();
			if (s.container != inv || i < 0 || i >= 36 || !isTotem(s.getItem())) continue;
			if (s.index == avoid) { avoided = avoid; continue; }
			if (i >= 9) return s.index;
			if (hotbar < 0 || i != inv.getSelectedSlot()) hotbar = s.index;
		}
		return hotbar >= 0 ? hotbar : avoided;
	}

	static boolean isTotem(ItemStack st) {
		return !st.isEmpty() && st.has(DataComponents.DEATH_PROTECTION);
	}

	/** Totems on us, offhand and mouse cursor included. */
	static int count(LocalPlayer p) {
		Inventory inv = p.getInventory();
		int n = 0;
		for (int i = 0; i < 36; i++) if (isTotem(inv.getItem(i))) n += inv.getItem(i).getCount();
		if (isTotem(p.getOffhandItem())) n += p.getOffhandItem().getCount();
		if (isTotem(p.containerMenu.getCarried())) n += p.containerMenu.getCarried().getCount();
		return n;
	}
}
