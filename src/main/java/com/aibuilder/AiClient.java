package com.aibuilder;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Asks any OpenAI-compatible chat API for a building plan and checks the answer. */
public class AiClient {
    /** One box of a single block, with coordinates relative to the build's centre. */
    public record Box(int x1, int y1, int z1, int x2, int y2, int z2, String block) {
        public int volume() {
            return (x2 - x1 + 1) * (y2 - y1 + 1) * (z2 - z1 + 1);
        }
    }

    private static final int MAX_BOXES = 600;
    private static final int MAX_BLOCKS = 100_000;
    // Strict on purpose: the block name goes into a command, so nothing else may sneak in.
    private static final Pattern BLOCK = Pattern.compile("(minecraft:)?[a-z0-9_]+(\\[[a-z0-9_=,]+])?");

    private static final Pattern OBJECT = Pattern.compile("\\{[^{}]*}");

    private static final String FORMAT = """
            {"type":"json_schema","json_schema":{"name":"plan","strict":true,"schema":{
              "type":"object","required":["boxes"],"properties":{"boxes":{"type":"array","items":{
                "type":"object","required":["x1","y1","z1","x2","y2","z2","block"],"properties":{
                  "x1":{"type":"integer"},"y1":{"type":"integer"},"z1":{"type":"integer"},
                  "x2":{"type":"integer"},"y2":{"type":"integer"},"z2":{"type":"integer"},
                  "block":{"type":"string"}}}}}}}}
            """;

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();

    private static final String PROMPT = """
            You design Minecraft Java Edition builds. Reply with ONLY JSON, no other text:
            {"boxes":[{"x1":0,"y1":0,"z1":0,"x2":0,"y2":0,"z2":0,"block":"oak_planks"}]}
            Each box is filled solid with one block. Boxes are placed in order, later ones overwrite earlier ones.
            Coordinates are integers. x is east, y is up, z is south. y=0 is the ground floor.
            Keep x and z between -16 and 16, and y between 0 and 32.
            To make a hollow room, place a solid box, then an "air" box inside it.
            Use real block ids. States go in brackets, such as oak_stairs[facing=north].
            A door needs two one-block boxes: oak_door[half=lower] and above it oak_door[half=upper].
            Add detail: floor, walls, windows, a doorway, a roof, lights.
            The player looks at the build from the %s side, so put the front there.
            """;

    public static CompletableFuture<List<Box>> plan(Config config, String request, String side) {
        JsonArray messages = new JsonArray();
        messages.add(message("system", PROMPT.formatted(side)));
        messages.add(message("user", "Build: " + request));
        JsonObject body = new JsonObject();
        body.addProperty("model", config.model);
        body.add("messages", messages);
        if (config.url.contains(":11434")) {
            // Ollama can be held to an exact reply format, and told not to spend time "thinking".
            body.add("response_format", JsonParser.parseString(FORMAT).getAsJsonObject());
            body.addProperty("reasoning_effort", "none");
        }

        HttpRequest.Builder http = HttpRequest.newBuilder(URI.create(config.url))
                .timeout(Duration.ofMinutes(5))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        if (config.apiKey != null && !config.apiKey.isBlank()) {
            http.header("Authorization", "Bearer " + config.apiKey);
        }

        return HTTP.sendAsync(http.build(), HttpResponse.BodyHandlers.ofString()).thenApply(response -> {
            if (response.statusCode() != 200) {
                String text = response.body();
                throw new IllegalStateException("AI returned error " + response.statusCode() + ": "
                        + text.substring(0, Math.min(200, text.length())));
            }
            String reply = JsonParser.parseString(response.body()).getAsJsonObject()
                    .getAsJsonArray("choices").get(0).getAsJsonObject()
                    .getAsJsonObject("message").get("content").getAsString();
            // Keep the last reply, so a failed build can be looked into.
            try {
                Files.writeString(FabricLoader.getInstance().getConfigDir().resolve("aibuilder-last-reply.txt"), reply);
            } catch (IOException e) {
                // Not needed for building.
            }
            return parse(reply);
        });
    }

    static List<Box> parse(String reply) {
        String text = reply.replaceAll("(?s)<think>.*?</think>", "");

        List<Box> boxes = new ArrayList<>();
        long total = 0;
        // Read the boxes one at a time, so one typo does not spoil the whole plan.
        Matcher found = OBJECT.matcher(text);
        while (found.find()) {
            JsonObject o;
            String block;
            try {
                o = JsonParser.parseString(found.group()).getAsJsonObject();
                // "Oak Planks" is meant to be oak_planks.
                block = o.get("block").getAsString().trim().toLowerCase(Locale.ROOT).replace(' ', '_');
                for (String key : new String[] {"x1", "y1", "z1", "x2", "y2", "z2"}) o.get(key).getAsInt();
            } catch (RuntimeException e) {
                continue;
            }
            if (!BLOCK.matcher(block).matches()) continue;
            int x1 = clamp(o, "x1", -16, 16), x2 = clamp(o, "x2", -16, 16);
            int y1 = clamp(o, "y1", 0, 32), y2 = clamp(o, "y2", 0, 32);
            int z1 = clamp(o, "z1", -16, 16), z2 = clamp(o, "z2", -16, 16);
            Box box = new Box(Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2),
                    Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2), block);
            total += box.volume();
            if (boxes.size() >= MAX_BOXES || total > MAX_BLOCKS) break;
            boxes.add(box);
        }
        if (boxes.isEmpty()) throw new IllegalStateException("The AI did not send a usable plan. Try again.");
        return boxes;
    }

    private static int clamp(JsonObject o, String key, int min, int max) {
        return Math.max(min, Math.min(max, o.get(key).getAsInt()));
    }

    private static JsonObject message(String role, String content) {
        JsonObject message = new JsonObject();
        message.addProperty("role", role);
        message.addProperty("content", content);
        return message;
    }
}
