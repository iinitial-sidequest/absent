package net.noah.absent.mixin.client;

import net.minecraft.client.KeyMapping;
import net.noah.absent.client.recorder.Recorder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Feeds the session recorder every key / mouse-button press and release with
 * exact timing (the 20 Hz tick sample alone would blur short presses).
 * Does nothing unless a recording is active.
 */
@Mixin(KeyMapping.class)
public abstract class KeyMappingMixin {

    @Inject(method = "setDown", at = @At("HEAD"))
    private void absent$recordKey(boolean down, CallbackInfo ci) {
        if (Recorder.isRecording()) {
            Recorder.onKey(((KeyMapping) (Object) this).getName(), down);
        }
    }
}
