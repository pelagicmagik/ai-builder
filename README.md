# AI Builder (Fabric, Minecraft Java 26.4.1)

Press **B** in game to open the menu, type what you want and click Build.
You can also type `!build a small stone castle` or `!undo` in chat.

## 1. Make the mod file
1. Install Java 25 (JDK), for example from https://adoptium.net
2. Unzip this folder, open a terminal inside it, and run:
   - Windows: `.\gradlew.bat build`
   - Mac/Linux: `sh gradlew build`
3. The mod is `build/libs/ai-builder-1.0.0.jar` (not the `-sources` one).

The first build downloads a lot and takes a while.

## 2. Install it
1. Install Fabric Loader for 26.4.1: https://fabricmc.net/use/installer/
2. Put `ai-builder-1.0.0.jar` and Fabric API (26.4.1) in your `.minecraft/mods` folder.

## 3. Give it an AI
**Free, on your own computer:** install Ollama (https://ollama.com), then run
`ollama pull qwen3:8b`. Keep Ollama open while you play. It needs a fairly strong PC.

**Online AI instead:** click "Undo last" once in game to create `config/aibuilder.json`,
then set `url`, `model` and `apiKey` for any OpenAI-compatible service.
For Claude: url `https://api.anthropic.com/v1/chat/completions`,
model `claude-sonnet-5-6`, and an API key (paid, billed separately from the Claude app).
Never share your config file, because it holds your key.

## Good to know
- Try it in a creative test world first. Builds replace whatever is in the way.
- `!undo` restores blocks, but not items inside chests, and is forgotten when you quit.
- On a multiplayer server, add player names to `allowedPlayers` in the config.
