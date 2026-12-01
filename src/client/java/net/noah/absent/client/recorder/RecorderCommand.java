package net.noah.absent.client.recorder;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.minecraft.network.chat.Component;

/**
 * /absent record                 toggle: start if idle, stop if recording
 * /absent record start [label]   start (label becomes part of the file name)
 * /absent record stop            stop and save
 * /absent record status          what is being recorded right now
 * /absent record mark <text>     drop a note into the log at this moment
 *
 * Registered as an extra "absent" literal; Brigadier merges it with the
 * existing "/absent <crop> ..." commands, and a literal match wins over the
 * crop argument, so "record" never gets mistaken for a crop name.
 */
public final class RecorderCommand {

    private RecorderCommand() {}

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommands.literal("absent")
                        .then(ClientCommands.literal("record")

                                .executes(ctx -> {
                                    String msg = Recorder.isRecording()
                                            ? Recorder.stop("stopped by command")
                                            : Recorder.start(null);
                                    ctx.getSource().sendFeedback(Component.literal(msg));
                                    return 1;
                                })

                                .then(ClientCommands.literal("start")
                                        .executes(ctx -> {
                                            ctx.getSource().sendFeedback(Component.literal(Recorder.start(null)));
                                            return 1;
                                        })
                                        .then(ClientCommands.argument("label", StringArgumentType.word())
                                                .executes(ctx -> {
                                                    String label = StringArgumentType.getString(ctx, "label");
                                                    ctx.getSource().sendFeedback(Component.literal(Recorder.start(label)));
                                                    return 1;
                                                })))

                                .then(ClientCommands.literal("stop")
                                        .executes(ctx -> {
                                            ctx.getSource().sendFeedback(Component.literal(Recorder.stop("stopped by command")));
                                            return 1;
                                        }))

                                .then(ClientCommands.literal("status")
                                        .executes(ctx -> {
                                            ctx.getSource().sendFeedback(Component.literal(Recorder.status()));
                                            return 1;
                                        }))

                                .then(ClientCommands.literal("mark")
                                        .then(ClientCommands.argument("text", StringArgumentType.greedyString())
                                                .executes(ctx -> {
                                                    String text = StringArgumentType.getString(ctx, "text");
                                                    ctx.getSource().sendFeedback(Component.literal(Recorder.mark(text)));
                                                    return 1;
                                                }))))));
    }
}
