package net.noah.absent.client.macro;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

import java.util.HashSet;
import java.util.Set;

/**
 * Base interface for all macros.
 *
 * In addition to the lifecycle contract (start / stop / pause / unpause / tick)
 * this interface bundles the key-input simulation helpers that were previously
 * spread across KeyInputSimulator and MacroBase, eliminating those extra files.
 *
 * Default methods are provided so every implementor automatically has:
 *   holdKey(mapping)      – simulate the player holding a key
 *   releaseKey(mapping)   – release a held key
 *   releaseAllKeys()      – emergency cleanup, releases every tracked key
 *   isPlayerStuck()       – velocity-based stuck detection
 *   setRotation(yaw, pitch)
 */
public interface Macro {

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    /** Called once when the macro is started. Receives the crop/macro name. */
    void start(String name);

    /** Called every game tick while the macro is running. */
    void tick();

    /** Stop and clean up; implementations must call releaseAllKeys(). */
    void stop();

    /** Pause — release keys and skip tick() logic until unpaused. */
    void pause();

    /** Resume after a pause. */
    void unpause();

    // ── Key simulation ────────────────────────────────────────────────────────

    /** Keys currently held by any running macro (static so cleanup is global). */
    Set<KeyMapping> HELD_KEYS = new HashSet<>();

    /** Simulate holding a key down. Safe to call repeatedly while already held. */
    default void holdKey(KeyMapping key) {
        if (key == null) return;
        key.setDown(true);
        HELD_KEYS.add(key);
    }

    /** Release a single held key. */
    default void releaseKey(KeyMapping key) {
        if (key == null) return;
        key.setDown(false);
        HELD_KEYS.remove(key);
    }

    /**
     * Release every movement / action key and clear the tracking set.
     * Call this in stop() and pause() to guarantee no keys get stuck.
     */
    default void releaseAllKeys() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.options != null) {
            for (KeyMapping k : new KeyMapping[]{
                    mc.options.keyUp, mc.options.keyDown,
                    mc.options.keyLeft, mc.options.keyRight,
                    mc.options.keyAttack, mc.options.keyJump,
                    mc.options.keySprint, mc.options.keyUse
            }) {
                if (k != null) k.setDown(false);
            }
        }
        for (KeyMapping k : HELD_KEYS) {
            try { k.setDown(false); } catch (Exception ignored) {}
        }
        HELD_KEYS.clear();
    }

    // ── Player utilities ──────────────────────────────────────────────────────

    /**
     * Returns true when the player's horizontal velocity is near zero —
     * meaning they hit a wall or the edge of the farm and need to switch lanes.
     */
    default boolean isPlayerStuck() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return false;
        double vx = Math.abs(mc.player.getDeltaMovement().x);
        double vz = Math.abs(mc.player.getDeltaMovement().z);
        return vx < 0.01 && vz < 0.01;
    }

    /** Rotate the player's head to an exact yaw / pitch. */
    default void setRotation(float yaw, float pitch) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        mc.player.setYRot(yaw);
        mc.player.setXRot(pitch);
    }
}