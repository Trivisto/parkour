package dev.parkourbot;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.Set;

/**
 * Eats while standing on a block, so the food bar never drops to 6 (at 6 or less Minecraft won't let you sprint,
 * and long jumps need a sprint). Picks safe food from the hotbar, the inventory or the offhand.
 */
final class AutoEat {
	/** Start eating at this food level or lower (20 = full). Keeps plenty of room above 6. */
	static final int START_AT = 14;
	private static final Set<Item> BAD = Set.of(Items.ROTTEN_FLESH, Items.SPIDER_EYE, Items.POISONOUS_POTATO,
			Items.PUFFERFISH, Items.CHICKEN, Items.SUSPICIOUS_STEW, Items.CHORUS_FRUIT,
			Items.GOLDEN_APPLE, Items.ENCHANTED_GOLDEN_APPLE);

	private final Minecraft mc = Minecraft.getInstance();
	private boolean active;
	private int ticks, idle;
	private int prevSlot = -1;     // hotbar slot to go back to
	private int swappedFrom = -1;  // inventory slot the food came from (swapped back afterwards)
	private boolean warned;
	private int startFood, cooldown;   // after a try that ate nothing, wait before trying again

	boolean active() {
		return active;
	}

	/** Food level is low and there's something to eat. */
	boolean wantsToEat(LocalPlayer p) {
		if (active) return true;
		if (p.getAbilities().invulnerable) return false;
		if (cooldown > 0) { cooldown--; return false; }
		if (p.getFoodData().getFoodLevel() > START_AT) return false;
		boolean has = bestFood(p) >= 0;
		if (has) warned = false;
		return has;
	}

	/** Out of food and too hungry to sprint: say it once. */
	void warnIfStarving(LocalPlayer p) {
		if (warned || p.getAbilities().mayfly || p.getFoodData().getFoodLevel() > 6 || bestFood(p) >= 0) return;
		warned = true;
		ParkourBot.say("§cOut of food!§r Too hungry to sprint, so the long jumps can't be made. Put food in your inventory and it eats by itself.");
	}

	/** Call every tick while standing still on a block. Returns true while still eating. */
	boolean tick(LocalPlayer p) {
		if (mc.gameMode == null || mc.screen != null) { stop(p); return false; }
		ticks++;
		if (p.isUsingItem()) {
			idle = 0;
			mc.options.keyUse.setDown(true);           // holding right-click keeps it going
			return true;
		}
		// not eating right now: done, or take the next bite
		int food = p.getFoodData().getFoodLevel();
		int slot = bestFood(p);
		boolean first = !active;
		if (slot < 0 || food >= 20 || ticks > 400 || ++idle > 20
				|| (!first && food + nutrition(stackAt(p, slot)) > 21)) {
			stop(p);
			return false;
		}
		if (first) {
			active = true;
			ticks = 0;
			startFood = food;
			ParkourBot.say("§eEating§r (food " + food + "/20), then back to jumping.");
		}
		InteractionHand hand = select(p, slot);
		if (hand == null) { stop(p); return false; }
		mc.options.keyUse.setDown(true);
		mc.gameMode.useItem(p, hand);                  // start straight away, without clicking any block we look at
		return true;
	}

	/** Let go of right-click and put the hotbar back how it was. */
	void stop(LocalPlayer p) {
		mc.options.keyUse.setDown(false);
		if (p != null && mc.gameMode != null) {
			if (p.isUsingItem()) mc.gameMode.releaseUsingItem(p);
			Inventory inv = p.getInventory();
			if (swappedFrom >= 0) {
				mc.gameMode.handleInventoryMouseClick(p.inventoryMenu.containerId, swappedFrom, inv.getSelectedSlot(), ClickType.SWAP, p);
			}
			if (prevSlot >= 0) inv.setSelectedSlot(prevSlot);
			if (active && p.getFoodData().getFoodLevel() <= startFood) cooldown = 100;
		}
		active = false;
		ticks = idle = 0;
		prevSlot = swappedFrom = -1;
	}

	/** Put the food in hand. */
	private InteractionHand select(LocalPlayer p, int slot) {
		Inventory inv = p.getInventory();
		if (slot == Inventory.SLOT_OFFHAND) {
			ItemStack main = inv.getSelectedItem();
			// main hand gets used first: only safe if it does nothing when used in the air
			if (main.isEmpty() || main.getItem() instanceof BlockItem) return InteractionHand.OFF_HAND;
			for (int i = 0; i < 9; i++) {
				if (inv.getItem(i).isEmpty()) {
					if (prevSlot < 0) prevSlot = inv.getSelectedSlot();
					inv.setSelectedSlot(i);
					return InteractionHand.OFF_HAND;
				}
			}
			return null;
		}
		if (slot < 9) {
			if (inv.getSelectedSlot() != slot) {
				if (prevSlot < 0) prevSlot = inv.getSelectedSlot();
				inv.setSelectedSlot(slot);
			}
			return InteractionHand.MAIN_HAND;
		}
		// in the main inventory: swap it into the held hotbar slot (swapped back when done)
		if (swappedFrom >= 0) mc.gameMode.handleInventoryMouseClick(p.inventoryMenu.containerId, swappedFrom, inv.getSelectedSlot(), ClickType.SWAP, p);
		mc.gameMode.handleInventoryMouseClick(p.inventoryMenu.containerId, slot, inv.getSelectedSlot(), ClickType.SWAP, p);
		swappedFrom = slot;
		return InteractionHand.MAIN_HAND;
	}

	/** Best safe food: hotbar first, then offhand, then the rest of the inventory. -1 if none. */
	static int bestFood(LocalPlayer p) {
		Inventory inv = p.getInventory();
		int best = -1;
		double bestScore = -1;
		int[] order = new int[37];
		for (int i = 0; i < 9; i++) order[i] = i;
		order[9] = Inventory.SLOT_OFFHAND;
		for (int i = 9; i < 36; i++) order[i + 1] = i;
		for (int k = 0; k < order.length; k++) {
			int slot = order[k];
			ItemStack st = inv.getItem(slot);
			FoodProperties f = st.isEmpty() || BAD.contains(st.getItem()) ? null : st.get(DataComponents.FOOD);
			if (f == null) continue;
			// more filling is better; things already in reach win ties
			double score = f.nutrition() + f.saturation() - (k >= 10 ? 0.5 : 0);
			if (score > bestScore) {
				bestScore = score;
				best = slot;
			}
		}
		return best;
	}

	private static ItemStack stackAt(LocalPlayer p, int slot) {
		return p.getInventory().getItem(slot);
	}

	private static int nutrition(ItemStack st) {
		FoodProperties f = st.get(DataComponents.FOOD);
		return f == null ? 0 : f.nutrition();
	}
}
