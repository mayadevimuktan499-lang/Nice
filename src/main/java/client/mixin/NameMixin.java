package client.mixin;

import client.StarterClient;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Player.class)
public class NameMixin {
    @Inject(method = "getDisplayName", at = @At("HEAD"), cancellable = true)
    private void rename(CallbackInfoReturnable<Component> cir) {
        if ((Object) this == Minecraft.getInstance().player && !StarterClient.fakeName.isBlank())
            cir.setReturnValue(Component.literal(StarterClient.fakeName));
    }
}
