package com.aibuilder;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Settings, saved in config/aibuilder.json. Re-read on every build, so no restart is needed. */
public class Config {
    public String url = "http://localhost:11434/v1/chat/completions";
    public String model = "qwen3:8b";
    public String apiKey = "";
    /** Player names allowed to build. Empty means everyone in singleplayer or LAN, nobody on a server. */
    public List<String> allowedPlayers = new ArrayList<>();

    public static Config load() throws IOException {
        Path path = FabricLoader.getInstance().getConfigDir().resolve("aibuilder.json");
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        if (Files.exists(path)) {
            Config config = gson.fromJson(Files.readString(path), Config.class);
            if (config != null) return config;
        }
        Config config = new Config();
        Files.writeString(path, gson.toJson(config));
        return config;
    }
}
