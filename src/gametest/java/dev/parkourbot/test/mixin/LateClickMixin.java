package dev.parkourbot.test.mixin;

import dev.parkourbot.test.LateClicks;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class LateClickMixin {
	@Shadow public ServerPlayer player;

	@Inject(method = "handleContainerClick", at = @At("HEAD"), cancellable = true)
	private void parkourbot$late(ServerboundContainerClickPacket packet, CallbackInfo ci) {
		if (!LateClicks.hold || !player.level().getServer().isSameThread()) return;
		LateClicks.WAITING.add(() -> ((ServerGamePacketListenerImpl) (Object) this).handleContainerClick(packet));
		ci.cancel();
	}
}
