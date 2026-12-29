package com.panoramod;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

public final class Events {

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        while (KeyBindings.CAPTURE_PANORAMA.consumeClick()) {
            PanoramaCapture.requestCapture(null);
        }
    }

    @SubscribeEvent
    public static void onRenderFramePre(RenderFrameEvent.Pre event) {
        PanoramaCapture.onPreRender();
    }

    @SubscribeEvent
    public static void onRenderFramePost(RenderFrameEvent.Post event) {
        PanoramaCapture.onPostRender();
    }

    @SubscribeEvent
    public static void onComputeFov(ViewportEvent.ComputeFov event) {
        if (PanoramaCapture.isCapturing()) {
            event.setFOV(90.0);
        }
    }

    // ---- Command registration ------------------------------------------------------------------

    private static final SuggestionProvider<net.minecraft.commands.CommandSourceStack> TIME_SUGGESTIONS =
            (ctx, b) -> SharedSuggestionProvider.suggest(
                    new String[]{"day", "noon", "sunset", "night", "midnight", "sunrise", "none"}, b);

    private static final SuggestionProvider<net.minecraft.commands.CommandSourceStack> WEATHER_SUGGESTIONS =
            (ctx, b) -> SharedSuggestionProvider.suggest(
                    new String[]{"clear", "rain", "thunder", "none"}, b);

    private static final SuggestionProvider<net.minecraft.commands.CommandSourceStack> ONOFF_SUGGESTIONS =
            (ctx, b) -> SharedSuggestionProvider.suggest(new String[]{"on", "off"}, b);

    private static final SuggestionProvider<net.minecraft.commands.CommandSourceStack> HELP_TOPIC_SUGGESTIONS =
            (ctx, b) -> SharedSuggestionProvider.suggest(
                    new String[]{"capture", "res", "time", "weather", "pause", "warmup", "settle", "status", "reset"}, b);

    @SubscribeEvent
    public static void onRegisterClientCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(
                Commands.literal("panorama")
                        // /panorama
                        .executes(ctx -> {
                            PanoramaCapture.requestCapture(null);
                            return Command.SINGLE_SUCCESS;
                        })

                        // /panorama help
                        .then(Commands.literal("help")
                                .executes(ctx -> {
                                    sendHelpOverview(ctx.getSource());
                                    return Command.SINGLE_SUCCESS;
                                })
                                .then(Commands.argument("topic", StringArgumentType.word())
                                        .suggests(HELP_TOPIC_SUGGESTIONS)
                                        .executes(ctx -> {
                                            sendHelpTopic(ctx.getSource(),
                                                    StringArgumentType.getString(ctx, "topic"));
                                            return Command.SINGLE_SUCCESS;
                                        })))

                        // /panorama res <size>
                        .then(Commands.literal("res")
                                .then(Commands.argument("size",
                                                IntegerArgumentType.integer(PanoramaCapture.MIN_FACE_SIZE, PanoramaCapture.MAX_FACE_SIZE))
                                        .executes(ctx -> {
                                            int n = IntegerArgumentType.getInteger(ctx, "size");
                                            PanoramaCapture.setFaceSize(n);
                                            feedback(ctx.getSource(),
                                                    "Face resolution set to " + PanoramaCapture.getFaceSize() + "²",
                                                    ChatFormatting.GREEN);
                                            return Command.SINGLE_SUCCESS;
                                        })))

                        // /panorama time <preset>
                        .then(Commands.literal("time")
                                .then(Commands.argument("preset", StringArgumentType.word())
                                        .suggests(TIME_SUGGESTIONS)
                                        .executes(ctx -> {
                                            String s = StringArgumentType.getString(ctx, "preset").toLowerCase();
                                            if (s.equals("none")) {
                                                PanoramaCapture.setTimeOverride(null);
                                                feedback(ctx.getSource(), "Time override cleared.", ChatFormatting.GREEN);
                                            } else if (PanoramaCapture.TIME_PRESETS.containsKey(s)) {
                                                PanoramaCapture.setTimeOverride(s);
                                                feedback(ctx.getSource(),
                                                        "Time override set to " + s + " (will /time set during capture).",
                                                        ChatFormatting.GREEN);
                                            } else {
                                                feedback(ctx.getSource(),
                                                        "Unknown time preset. Try: day, noon, sunset, night, midnight, sunrise, none.",
                                                        ChatFormatting.RED);
                                            }
                                            return Command.SINGLE_SUCCESS;
                                        })))

                        // /panorama weather <preset>
                        .then(Commands.literal("weather")
                                .then(Commands.argument("preset", StringArgumentType.word())
                                        .suggests(WEATHER_SUGGESTIONS)
                                        .executes(ctx -> {
                                            String s = StringArgumentType.getString(ctx, "preset").toLowerCase();
                                            if (s.equals("none")) {
                                                PanoramaCapture.setWeatherOverride(null);
                                                feedback(ctx.getSource(), "Weather override cleared.", ChatFormatting.GREEN);
                                            } else {
                                                boolean valid = false;
                                                for (String w : PanoramaCapture.WEATHER_OPTIONS) if (w.equals(s)) { valid = true; break; }
                                                if (!valid) {
                                                    feedback(ctx.getSource(),
                                                            "Unknown weather. Try: clear, rain, thunder, none.",
                                                            ChatFormatting.RED);
                                                } else {
                                                    PanoramaCapture.setWeatherOverride(s);
                                                    feedback(ctx.getSource(),
                                                            "Weather override set to " + s + " (will /weather during capture).",
                                                            ChatFormatting.GREEN);
                                                }
                                            }
                                            return Command.SINGLE_SUCCESS;
                                        })))

                        // /panorama pause <on|off>
                        .then(Commands.literal("pause")
                                .then(Commands.argument("value", StringArgumentType.word())
                                        .suggests(ONOFF_SUGGESTIONS)
                                        .executes(ctx -> {
                                            String s = StringArgumentType.getString(ctx, "value").toLowerCase();
                                            boolean on = s.equals("on") || s.equals("true") || s.equals("1");
                                            PanoramaCapture.setPauseDuring(on);
                                            feedback(ctx.getSource(),
                                                    "Pause during capture: " + (on ? "ON" : "OFF") + " (uses /tick freeze).",
                                                    ChatFormatting.GREEN);
                                            return Command.SINGLE_SUCCESS;
                                        })))

                        // /panorama warmup <n>
                        .then(Commands.literal("warmup")
                                .then(Commands.argument("frames",
                                                IntegerArgumentType.integer(0, PanoramaCapture.MAX_WARMUP))
                                        .executes(ctx -> {
                                            int n = IntegerArgumentType.getInteger(ctx, "frames");
                                            PanoramaCapture.setPerFaceWarmup(n);
                                            feedback(ctx.getSource(),
                                                    "Per-face warmup: " + n + " frames (~"
                                                            + String.format("%.2f", n / 60.0) + "s per face at 60fps).",
                                                    ChatFormatting.GREEN);
                                            return Command.SINGLE_SUCCESS;
                                        })))

                        // /panorama settle <n>   (extra frames held after weather is applied, before face 0)
                        .then(Commands.literal("settle")
                                .then(Commands.argument("frames",
                                                IntegerArgumentType.integer(0, PanoramaCapture.MAX_SETTLE))
                                        .executes(ctx -> {
                                            int n = IntegerArgumentType.getInteger(ctx, "frames");
                                            PanoramaCapture.setSettleDelay(n);
                                            feedback(ctx.getSource(),
                                                    "Settle delay: " + n + " frames (~"
                                                            + String.format("%.2f", n / 60.0) + "s at 60fps). "
                                                            + "Applied once before face 0 whenever a time or weather override is set.",
                                                    ChatFormatting.GREEN);
                                            return Command.SINGLE_SUCCESS;
                                        })))

                        // /panorama status
                        .then(Commands.literal("status")
                                .executes(ctx -> {
                                    sendStatus(ctx.getSource());
                                    return Command.SINGLE_SUCCESS;
                                }))

                        // /panorama reset
                        .then(Commands.literal("reset")
                                .executes(ctx -> {
                                    PanoramaCapture.resetSettings();
                                    feedback(ctx.getSource(),
                                            "Panoramod settings reset to defaults.", ChatFormatting.GREEN);
                                    return Command.SINGLE_SUCCESS;
                                }))

                        // /panorama <name>  -- must be last so literal subcommands take priority
                        .then(Commands.argument("name", StringArgumentType.greedyString())
                                .executes(ctx -> {
                                    String name = StringArgumentType.getString(ctx, "name");
                                    PanoramaCapture.requestCapture(name);
                                    return Command.SINGLE_SUCCESS;
                                }))
        );
    }

    // ---- Feedback helpers ----------------------------------------------------------------------

    private static void feedback(net.minecraft.commands.CommandSourceStack src, String msg, ChatFormatting color) {
        src.sendSuccess(() -> Component.literal(msg).withStyle(color), false);
    }

    private static void sendStatus(net.minecraft.commands.CommandSourceStack src) {
        src.sendSuccess(() -> Component.literal("=== Panoramod settings ===").withStyle(ChatFormatting.GOLD), false);
        src.sendSuccess(() -> line("Resolution",  PanoramaCapture.getFaceSize() + "² px"), false);
        src.sendSuccess(() -> line("Warmup/face", PanoramaCapture.getPerFaceWarmup() + " frames"), false);
        src.sendSuccess(() -> line("Time",        s(PanoramaCapture.getTimeOverride())), false);
        src.sendSuccess(() -> line("Weather",     s(PanoramaCapture.getWeatherOverride())), false);
        src.sendSuccess(() -> line("Pause world", PanoramaCapture.isPauseDuring() ? "on (via /tick freeze)" : "off"), false);
    }

    private static String s(String v) { return v == null ? "(none — use world's current)" : v; }

    private static Component line(String key, String value) {
        return Component.literal("  " + key + ": ").withStyle(ChatFormatting.GRAY)
                .append(Component.literal(value).withStyle(ChatFormatting.WHITE));
    }

    private static void sendHelpOverview(net.minecraft.commands.CommandSourceStack src) {
        src.sendSuccess(() -> Component.literal("=== Panoramod commands ===").withStyle(ChatFormatting.GOLD), false);
        src.sendSuccess(() -> hl("/panorama",            "capture with current settings (timestamp folder)"), false);
        src.sendSuccess(() -> hl("/panorama <name>",     "capture into panorama/<name>/"), false);
        src.sendSuccess(() -> hl("/panorama res <size>", "set face resolution (256–4096; default 1024)"), false);
        src.sendSuccess(() -> hl("/panorama time <…>",   "force time-of-day during capture"), false);
        src.sendSuccess(() -> hl("/panorama weather <…>","force weather during capture"), false);
        src.sendSuccess(() -> hl("/panorama pause on|off","freeze world ticks during capture (uses /tick freeze)"), false);
        src.sendSuccess(() -> hl("/panorama warmup <n>", "frames per face before capture (DH/Iris dial)"), false);
        src.sendSuccess(() -> hl("/panorama status",     "show current settings"), false);
        src.sendSuccess(() -> hl("/panorama reset",      "restore defaults"), false);
        src.sendSuccess(() -> Component.literal("Type ").withStyle(ChatFormatting.GRAY)
                .append(Component.literal("/panorama help <topic>").withStyle(ChatFormatting.AQUA))
                .append(Component.literal(" for details on a single option.").withStyle(ChatFormatting.GRAY)), false);
    }

    private static Component hl(String cmd, String desc) {
        return Component.literal("  " + cmd).withStyle(ChatFormatting.AQUA)
                .append(Component.literal(" — " + desc).withStyle(ChatFormatting.GRAY));
    }

    private static void sendHelpTopic(net.minecraft.commands.CommandSourceStack src, String topic) {
        String t = topic.toLowerCase();
        switch (t) {
            case "capture", "name" -> {
                title(src, "/panorama [name]");
                body(src, "Capture a 6-face panorama at the player's current position. With no name, the");
                body(src, "folder is the current timestamp; with a name, it goes to panorama/<name>/.");
                body(src, "F9 (rebindable in Controls) is the no-name shortcut.");
                body(src, "Sanitization: only letters, digits, space, dot, dash, underscore are kept.");
                body(src, "Examples: /panorama   |   /panorama spawn-island   |   /panorama sunset over base");
            }
            case "res", "resolution" -> {
                title(src, "/panorama res <size>");
                body(src, "Sets the resolution of each cube face. Range: "
                        + PanoramaCapture.MIN_FACE_SIZE + "–" + PanoramaCapture.MAX_FACE_SIZE + ". Default 1024.");
                body(src, "Vanilla menu panoramas are 1024². 2048 gives noticeably crisper textures at the");
                body(src, "cost of ~4× VRAM during capture and ~4× larger PNGs.");
                body(src, "Examples: /panorama res 1024   |   /panorama res 2048   |   /panorama res 512");
            }
            case "time" -> {
                title(src, "/panorama time <preset>");
                body(src, "Forces world time-of-day for the duration of the capture, then restores it.");
                body(src, "Presets: day (1000), noon (6000), sunset (12000), night (13000),");
                body(src, "         midnight (18000), sunrise (23000), none.");
                body(src, "Internally runs /time set <ticks>, so it works in singleplayer with cheats on,");
                body(src, "or on multiplayer where you have op. Without permission, your panorama still");
                body(src, "captures, just at whatever the world's current time happens to be.");
                body(src, "Examples: /panorama time noon   |   /panorama time none");
            }
            case "weather" -> {
                title(src, "/panorama weather <preset>");
                body(src, "Forces weather for the capture. Presets: clear, rain, thunder, none.");
                body(src, "Runs /weather <preset> 600 (a 30s window — plenty for the ~2s capture).");
                body(src, "On finish, the original weather state is re-applied. Singleplayer-cheats or op.");
                body(src, "Examples: /panorama weather clear   |   /panorama weather thunder");
            }
            case "pause", "freeze" -> {
                title(src, "/panorama pause <on|off>");
                body(src, "When on, runs /tick freeze before the first face and /tick unfreeze after the");
                body(src, "last. This freezes all world ticks: clouds stop drifting, mobs stop walking,");
                body(src, "leaves stop animating, the sun stays put. All 6 faces are captured at the same");
                body(src, "instant of world-time, eliminating drift between them (especially noticeable at");
                body(src, "sunset/sunrise). Singleplayer-cheats or op. Has no effect on a server you don't");
                body(src, "have permission on — the panorama still captures, just unpaused.");
                body(src, "Examples: /panorama pause on   |   /panorama pause off");
            }
            case "warmup" -> {
                title(src, "/panorama warmup <frames>");
                body(src, "Frames rendered at each face's orientation before that face is captured. Higher");
                body(src, "= more reliable, longer total capture. Range 0–" + PanoramaCapture.MAX_WARMUP + ", default "
                        + PanoramaCapture.DEFAULT_PER_FACE_WARMUP + ".");
                body(src, "Use this when you see incomplete terrain, missing chunks, or wrong shadow maps:");
                body(src, "  • vanilla, render distance ≤ 16:    10–20");
                body(src, "  • Iris shaders:                     20–40");
                body(src, "  • Distant Horizons high quality:    60–100+");
                body(src, "Total capture time ≈ 6 × (warmup + 1) frames, plus a 20-frame initial settle.");
                body(src, "Example: /panorama warmup 60");
            }
            case "status" -> {
                title(src, "/panorama status");
                body(src, "Prints the current values of every Panoramod setting.");
            }
            case "reset" -> {
                title(src, "/panorama reset");
                body(src, "Restores all settings to their defaults (resolution 1024, no time/weather override,");
                body(src, "pause on, warmup " + PanoramaCapture.DEFAULT_PER_FACE_WARMUP + ").");
            }
            default -> feedback(src, "Unknown help topic: " + topic + ". Try /panorama help for the list.",
                    ChatFormatting.RED);
        }
    }

    private static void title(net.minecraft.commands.CommandSourceStack src, String t) {
        src.sendSuccess(() -> Component.literal(t).withStyle(ChatFormatting.GOLD), false);
    }

    private static void body(net.minecraft.commands.CommandSourceStack src, String b) {
        src.sendSuccess(() -> Component.literal(b).withStyle(ChatFormatting.GRAY), false);
    }

    private Events() {}
}
