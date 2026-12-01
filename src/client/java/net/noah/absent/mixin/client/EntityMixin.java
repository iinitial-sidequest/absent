package net.noah.absent.mixin.client;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.noah.absent.client.macro.MacroManager;
import net.noah.absent.client.recorder.Recorder;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Blocks mouse-look for the local player while a macro is RUNNING, so a stray
 * mouse bump can't change the farming angle.  Pausing (including the auto-pause
 * when the Absent menu opens) or stopping the macro unlocks the mouse again.
 *
 * Entity#turn is what MouseHandler calls to apply mouse movement; setYRot/setXRot
 * (used by the Automatic Mousemat) are unaffected.
 */
@Mixin(Entity.class)
public abstract class EntityMixin {

    @Inject(method = "turn", at = @At("HEAD"), cancellable = true)
    private void absent$lockMouseWhileMacroRuns(double yRot, double xRot, CallbackInfo ci) {
        if ((Object) this instanceof LocalPlayer && MacroManager.isRunning()) {
            ci.cancel();
        }
    }

    /**
     * Feeds raw mouse movement to the session recorder (a no-op unless recording).
     * The first argument becomes yaw, the second pitch.
     */
    @Inject(method = "turn", at = @At("HEAD"))
    private void absent$recordMouse(double mouseX, double mouseY, CallbackInfo ci) {
        if ((Object) this instanceof LocalPlayer && Recorder.isRecording() && !MacroManager.isRunning()) {
            Recorder.onMouseTurn(mouseX, mouseY);
        }
    }
}