package dev.parkourbot.mixin;

import dev.parkourbot.ParkourBot;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundContainerSetContentPacket;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells auto totem when a totem was really used, and when the server sent the whole inventory. */
@Mixin(ClientPacketListener.class)
abstract class ServerNewsMixin {
	@Inject(method = "handleEntityEvent", at = @At("TAIL"))
	private void parkourbot$totem(ClientboundEntityEventPacket packet, CallbackInfo ci) {
		Minecraft mc = Minecraft.getInstance();
		if (packet.getEventId() == 35 && mc.level != null && mc.player != null && packet.getEntity(mc.level) == mc.player) ParkourBot.TOTEM.onUsed();
	}

	@Inject(method = "handleContainerContent", at = @At("TAIL"))
	private void parkourbot$inventory(ClientboundContainerSetContentPacket packet, CallbackInfo ci) {
		if (packet.containerId() == 0) ParkourBot.TOTEM.onFullInventory();
	}
}
