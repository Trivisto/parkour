package dev.parkourbot.mixin;

import dev.parkourbot.ParkourBot;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells the bot about every block the server places or removes, in the order it happens. */
@Mixin(ClientLevel.class)
abstract class BlockNewsMixin {
	@Inject(method = "setServerVerifiedBlockState", at = @At("HEAD"))
	private void parkourbot$news(BlockPos pos, BlockState now, int flags, CallbackInfo ci) {
		ParkourBot.BOT.onBlock(pos, ((ClientLevel) (Object) this).getBlockState(pos), now);
	}
}
