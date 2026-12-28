package com.aibuilder;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.state.BlockState;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionException;

public class AiBuilderMod implements ModInitializer {
    private record Undo(ServerLevel level, Map<BlockPos, BlockState> blocks) {}

    private final Map<UUID, Undo> undos = new HashMap<>();
    /** Players waiting for the AI, with the time their request started. */
    private final Map<UUID, Long> busy = new HashMap<>();
    private int ticks;

    @Override
    public void onInitialize() {
        // Refresh the progress bars about once a second.
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (++ticks % 20 != 0) return;
            busy.forEach((id, start) -> updateBar(server, id, start));
        });

        ServerMessageEvents.ALLOW_CHAT_MESSAGE.register((message, player, params) -> {
            String text = message.signedContent().trim();
            if (text.equalsIgnoreCase("!undo")) {
                if (allowed(player)) undo(player);
                return false;
            }
            if (text.toLowerCase().startsWith("!build ")) {
                if (allowed(player)) build(player, text.substring(7).trim());
                return false;
            }
            return true;
        });
    }

    private boolean allowed(ServerPlayer player) {
        try {
            List<String> names = Config.load().allowedPlayers;
            boolean ok = names == null || names.isEmpty()
                    ? !player.level().getServer().isDedicatedServer()
                    : names.contains(player.getName().getString());
            if (!ok) say(player, "You are not allowed to use AI Builder.");
            return ok;
        } catch (Exception e) {
            say(player, "Could not read config/aibuilder.json: " + e.getMessage());
            return false;
        }
    }

    private void build(ServerPlayer player, String request) {
        UUID id = player.getUUID();
        if (busy.containsKey(id)) {
            say(player, "Still working on your last build.");
            return;
        }
        ServerLevel level = player.level();
        MinecraftServer server = level.getServer();

        // Put the build in front of the player, far enough that it does not bury them.
        int facing = Math.floorMod(Math.round(player.getYRot() / 90f), 4); // 0=S 1=W 2=N 3=E
        int[] dx = {0, -1, 0, 1};
        int[] dz = {1, 0, -1, 0};
        String[] side = {"north", "east", "south", "west"};
        BlockPos origin = player.blockPosition().offset(dx[facing] * 22, 0, dz[facing] * 22);

        try {
            Config config = Config.load();
            long start = System.currentTimeMillis();
            showBar(server, player);
            busy.put(id, start);
            updateBar(server, id, start);
            say(player, "Designing: " + request + " (this can take a few minutes)");
            AiClient.plan(config, request, side[facing]).whenComplete((boxes, error) -> server.execute(() -> {
                busy.remove(id);
                command(server, "bossbar remove " + barId(id));
                if (error != null) {
                    Throwable cause = error instanceof CompletionException ? error.getCause() : error;
                    say(player, "Failed: " + (cause.getMessage() != null ? cause.getMessage()
                            : "cannot reach the AI. Is it running?"));
                } else {
                    saveTime((System.currentTimeMillis() - start) / 1000);
                    place(player, level, origin, boxes);
                }
            }));
        } catch (Exception e) {
            busy.remove(id);
            say(player, "Failed: " + e.getMessage());
        }
    }

    private static String barId(UUID id) {
        return "aibuilder:p" + id.toString().replace("-", "");
    }

    private static void command(MinecraftServer server, String command) {
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withSuppressedOutput(), command);
    }

    private void showBar(MinecraftServer server, ServerPlayer player) {
        String bar = barId(player.getUUID());
        command(server, "bossbar remove " + bar); // one may be left over if the game closed mid-build
        command(server, "bossbar add " + bar + " \"AI Builder\"");
        command(server, "bossbar set " + bar + " color green");
        command(server, "bossbar set " + bar + " players " + player.getName().getString());
    }

    private void updateBar(MinecraftServer server, UUID id, long start) {
        long passed = (System.currentTimeMillis() - start) / 1000;
        long usual = usualTime();
        String text;
        long percent;
        if (usual <= 0) {
            // Nothing to go on yet: the bar counts towards the 5 minute limit.
            text = "Designing: " + clock(passed) + " so far (first build, timing your PC)";
            percent = passed * 100 / 300;
        } else if (passed < usual) {
            text = "Designing: about " + clock(usual - passed) + " left of " + clock(usual);
            percent = passed * 100 / usual;
        } else {
            text = "Designing: taking longer than usual (" + clock(passed) + ")";
            percent = 99;
        }
        command(server, "bossbar set " + barId(id) + " name \"" + text + "\"");
        command(server, "bossbar set " + barId(id) + " value " + Math.min(99, percent));
    }

    private static String clock(long seconds) {
        return String.format("%d:%02d", seconds / 60, seconds % 60);
    }

    private static Path timeFile() {
        return FabricLoader.getInstance().getConfigDir().resolve("aibuilder-time.txt");
    }

    /** How many seconds a design usually takes on this computer, or 0 if not known yet. */
    private static long usualTime() {
        try {
            return Long.parseLong(Files.readString(timeFile()).trim());
        } catch (Exception e) {
            return 0;
        }
    }

    private static void saveTime(long seconds) {
        long usual = usualTime();
        try {
            Files.writeString(timeFile(), Long.toString(usual <= 0 ? seconds : (usual + seconds) / 2));
        } catch (Exception e) {
            // Only the estimate is lost, so the build carries on.
        }
    }

    private void place(ServerPlayer player, ServerLevel level, BlockPos origin, List<AiClient.Box> boxes) {
        MinecraftServer server = level.getServer();
        CommandSourceStack source = server.createCommandSourceStack().withLevel(level).withSuppressedOutput();

        // Remember what was there first, so !undo can put it back.
        Map<BlockPos, BlockState> before = new LinkedHashMap<>();
        for (AiClient.Box b : boxes) {
            for (int x = b.x1(); x <= b.x2(); x++)
                for (int y = b.y1(); y <= b.y2(); y++)
                    for (int z = b.z1(); z <= b.z2(); z++) {
                        BlockPos pos = origin.offset(x, y, z);
                        before.putIfAbsent(pos, level.getBlockState(pos));
                    }
        }

        for (AiClient.Box b : boxes) {
            BlockPos a = origin.offset(b.x1(), b.y1(), b.z1());
            BlockPos z = origin.offset(b.x2(), b.y2(), b.z2());
            // /fill handles at most 32768 blocks, which every box here fits (33 x 33 x 30 at a time).
            for (int y = a.getY(); y <= z.getY(); y += 30) {
                int top = Math.min(y + 29, z.getY());
                server.getCommands().performPrefixedCommand(source, "fill "
                        + a.getX() + " " + y + " " + a.getZ() + " "
                        + z.getX() + " " + top + " " + z.getZ() + " " + b.block());
            }
        }

        long changed = before.entrySet().stream()
                .filter(e -> level.getBlockState(e.getKey()) != e.getValue()).count();
        undos.put(player.getUUID(), new Undo(level, before));
        say(player, changed == 0
                ? "Nothing was placed. The AI may have used block names that do not exist. Try again."
                : "Done! Changed " + changed + " blocks. Type !undo to remove it.");
    }

    private void undo(ServerPlayer player) {
        Undo undo = undos.remove(player.getUUID());
        if (undo == null) {
            say(player, "Nothing to undo.");
            return;
        }
        undo.blocks().forEach((pos, state) -> undo.level().setBlock(pos, state, 2));
        say(player, "Removed.");
    }

    private static void say(ServerPlayer player, String text) {
        player.sendSystemMessage(Component.literal("[AI Builder] " + text));
    }
}
