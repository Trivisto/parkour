package dev.parkourbot.mixin;

import dev.parkourbot.ParkourBot;
import net.minecraft.client.player.KeyboardInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Opening the chat or a menu lets go of every key for a tick, enough to miss a long jump: press them again. */
@Mixin(KeyboardInput.class)
abstract class KeysMixin {
	@Inject(method = "tick", at = @At("HEAD"))
	private void parkourbot$press(CallbackInfo ci) {
		ParkourBot.BOT.pressKeys();
	}
}
