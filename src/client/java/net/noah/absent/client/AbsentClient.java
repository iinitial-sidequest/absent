package net.noah.absent.client;

import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.noah.absent.client.gui.AbsentScreen;
import net.noah.absent.client.gui.widget.DropdownWidget;
import net.noah.absent.client.gui.widget.ToggleWidget;
import net.noah.absent.client.gui.widget.Widget;
import net.noah.absent.client.gui.widget.WidgetManager;
import net.noah.absent.client.macro.Farming;
import net.noah.absent.client.macro.MacroManager;
import net.noah.absent.client.macro.Mining;
import net.noah.absent.client.gui.MiningHud;
import net.noah.absent.client.recorder.Recorder;
import net.noah.absent.client.recorder.RecorderCommand;
import net.noah.absent.client.recorder.RecorderHud;
import net.noah.absent.client.render.WaypointRenderer;
import com.mojang.brigadier.arguments.StringArgumentType;
import org.lwjgl.glfw.GLFW;

public class AbsentClient implements ClientModInitializer {

	private KeyMapping openMenu;
	private KeyMapping startMacro;
	private KeyMapping pauseMacro;

	@Override
	public void onInitializeClient() {
		WidgetManager.init();
		ConfigManager.load();
		initKeybinds();
		initCommands();
		RecorderCommand.register();

		// Register the waypoint renderer's world-render event listener.
		WaypointRenderer.register();

		// Register the HUD overlay.
		net.noah.absent.client.gui.AbsentHUD.register();
		RecorderHud.register();
		MiningHud.register();

		// Session recorder: capture in-game messages (chat / action bar).
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
			Recorder.onMessage(message, overlay);
			Mining.onGameMessage(message, overlay);
		});

		// Reset all macro selectors and deselect when the player disconnects.
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			Recorder.stop("disconnected");
			MacroManager.deselect();
			for (DropdownWidget selector : WidgetManager.MACRO_SELECTORS) {
				selector.resetToDefault();
			}
			Farming.refreshWaypoints(null);
		});

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			// Sync "Start/End Waypoints" toggle to the renderer each tick.
			WaypointRenderer.setEnabled(isWaypointsEnabled());

			while (openMenu.consumeClick()) {
				client.gui.setScreen(new AbsentScreen());
			}
			if (client.gui.screen() == null) {
				while (startMacro.consumeClick()) {
					MacroManager.toggleStartStop();
				}
				while (pauseMacro.consumeClick()) {
					MacroManager.togglePause();
				}
			}
			MacroManager.tick();
			Recorder.tick();

			// Drive any active mousemat sequence regardless of macro run state.
			// This is what allows "Set Garden Spawn" to complete even when no
			// macro is currently running (MacroManager.state == STOPPED).
			Farming activeFarming = Farming.getActive();
			if (activeFarming != null && activeFarming.isMousematSequenceActive()) {
				activeFarming.tickMousematIfActive();
			}
		});

		// Camera motion runs every rendered frame (not every 20 Hz tick) so it is continuous like a real mouse.
		LevelRenderEvents.BEFORE_GIZMOS.register(context -> {
			Mining mining = Mining.getActive();
			if (mining != null && MacroManager.isRunning()) mining.frame();
		});
	}

	// ── Waypoints toggle ──────────────────────────────────────────────────────

	private static boolean isWaypointsEnabled() {
		for (Widget w : WidgetManager.WIDGETS) {
			if (w instanceof ToggleWidget tw
					&& "Start/End Waypoints".equals(w.getName())
					&& "General".equals(w.getSubCategory())) {
				return tw.isEnabled();
			}
		}
		return true; // default on
	}

	// ── Keybinds ──────────────────────────────────────────────────────────────

	public void initKeybinds() {
		KeyMapping.Category CATEGORY = KeyMapping.Category.register(
				Identifier.fromNamespaceAndPath("absent", "keybinds")
		);
		openMenu = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.absent.open_menu",
				InputConstants.Type.KEYSYM,
				GLFW.GLFW_KEY_M,
				CATEGORY
		));
		startMacro = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.absent.start_macro",
				InputConstants.Type.KEYSYM,
				GLFW.GLFW_KEY_N,
				CATEGORY
		));
		pauseMacro = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.absent.pause_macro",
				InputConstants.Type.KEYSYM,
				GLFW.GLFW_KEY_P,
				CATEGORY
		));
	}

	// ── Commands ──────────────────────────────────────────────────────────────

	/**
	 * /absent <crop> startpos   — set (or move) the Start waypoint to your position
	 * /absent <crop> addpos     — append a waypoint at your position
	 * /absent <crop> endpos     — set (or move) the End waypoint (warping farms)
	 */
	public void initCommands() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
				dispatcher.register(ClientCommands.literal("absent")
						.then(ClientCommands.argument("crop", StringArgumentType.word())
								.suggests((ctx, builder) -> {
									for (String crop : WidgetManager.CROPS)
										builder.suggest(crop);
									return builder.buildFuture();
								})
								.then(ClientCommands.literal("startpos")
										.executes(ctx -> {
											String crop = StringArgumentType.getString(ctx, "crop");
											LocalPlayer player = ctx.getSource().getPlayer();
											boolean ok = Farming.setStartPos(crop, player.getX(), player.getY(), player.getZ());
											ctx.getSource().sendFeedback(Component.literal(
													ok ? "Start position set for " + crop : "Unknown crop: " + crop));
											return ok ? 1 : 0;
										})
								)
								.then(ClientCommands.literal("addpos")
										.executes(ctx -> {
											String crop = StringArgumentType.getString(ctx, "crop");
											LocalPlayer player = ctx.getSource().getPlayer();
											boolean ok = Farming.addWaypoint(crop, player.getX(), player.getY(), player.getZ());
											ctx.getSource().sendFeedback(Component.literal(
													ok ? "Waypoint added for " + crop : "Unknown crop: " + crop));
											return ok ? 1 : 0;
										})
								)
								.then(ClientCommands.literal("endpos")
										.executes(ctx -> {
											String crop = StringArgumentType.getString(ctx, "crop");
											LocalPlayer player = ctx.getSource().getPlayer();
											boolean ok = Farming.setEndPos(crop, player.getX(), player.getY(), player.getZ());
											ctx.getSource().sendFeedback(Component.literal(
													ok ? "End position set for " + crop : "Unknown crop: " + crop));
											return ok ? 1 : 0;
										})
								)
						)
				)
		);
	}
}