package dev.parkourbot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

/**
 * "/autototem on": keeps a totem in the offhand, all the time (also when the parkour bot is off). When one is used up
 * the next one goes in on the following tick. What was in the offhand goes to where the totem was.
 */
public final class AutoTotem {
	private static final int OFFHAND_BUTTON = 40;   // "press F over this slot"
	private static final int LOW = 3;

	public boolean on;
	public int used;                 // totems used up since the game started
	private boolean had;             // there was a totem in the offhand last tick
	private int hadTicks;            // for how long
	private int lastTotal, lastInHand;
	private int undone, wait;        // times in a row the server took our swap back, ticks until the next try
	private boolean warnedOut;

	void set(boolean enable) {
		on = enable;
		had = false;
		hadTicks = undone = wait = 0;
		warnedOut = false;
	}

	void tick() {
		Minecraft mc = Minecraft.getInstance();
		LocalPlayer p = mc.player;
		if (!on || p == null || mc.gameMode == null || !p.isAlive() || p.isSpectator()) {
			had = false;
			return;
		}
		int total = count(p), inHand = isTotem(p.getOffhandItem()) ? p.getOffhandItem().getCount() : 0;
		if (wait > 0) wait--;

		if (had && inHand < lastInHand && total < lastTotal && mc.screen == null) {
			used++;
			undone = wait = 0;
			ParkourBot.say(total == 0 ? "§c§lThat was your last totem!" : "§6Totem used!§r " + (total <= LOW ? "§c" : "§a") + total + " left");
			if (total == 0) warnedOut = true;
		} else if (had && inHand == 0 && total >= lastTotal && hadTicks <= 20) {
			// it was there for a moment and jumped back: the server refused the swap. Don't fight it every tick.
			wait = Math.min(100, 10 * ++undone);
		}
		had = inHand > 0;
		hadTicks = had ? hadTicks + 1 : 0;
		if (hadTicks > 20) undone = 0;
		lastTotal = total;
		lastInHand = inHand;
		if (had) {
			warnedOut = false;
			return;
		}
		if (total == 0) {
			if (!warnedOut) ParkourBot.say("§cAuto totem: no totems in your inventory.§r It puts one in your offhand as soon as you get one.");
			warnedOut = true;
			return;
		}
		// Only with our own inventory: in a shop or chest menu a click could buy, sell or move something.
		if (wait > 0 || p.containerMenu != p.inventoryMenu) return;
		int slot = find(p);
		if (slot >= 0) mc.gameMode.handleInventoryMouseClick(p.inventoryMenu.containerId, slot, OFFHAND_BUTTON, ClickType.SWAP, p);
		if (isTotem(p.getOffhandItem())) {
			had = true;
			lastTotal = count(p);
			lastInHand = p.getOffhandItem().getCount();
		}
	}

	/** Menu slot of the totem to use next: from the backpack first, the hotbar last. -1 if none. */
	private static int find(LocalPlayer p) {
		Inventory inv = p.getInventory();
		int hotbar = -1;
		for (Slot s : p.inventoryMenu.slots) {
			int i = s.getContainerSlot();
			if (s.container != inv || i < 0 || i >= 36 || !isTotem(s.getItem())) continue;
			if (i >= 9) return s.index;
			if (hotbar < 0 || i != inv.getSelectedSlot()) hotbar = s.index;
		}
		return hotbar;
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
