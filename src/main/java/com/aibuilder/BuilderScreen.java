package com.aibuilder;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The in-game menu. Its buttons send the same !build and !undo messages you can type in chat. */
public class BuilderScreen extends Screen {
    private static String lastRequest = "";
    private EditBox input;

    public BuilderScreen() {
        super(Component.literal("AI Builder"));
    }

    @Override
    protected void init() {
        int left = width / 2 - 100;
        int top = height / 2 - 50;

        addRenderableWidget(new StringWidget(left, top, 200, 10,
                Component.literal("What should the AI build?"), font));

        input = new EditBox(font, left, top + 16, 200, 20, Component.literal("What to build"));
        input.setMaxLength(240);
        input.setValue(lastRequest);
        addRenderableWidget(input);
        setInitialFocus(input);

        addRenderableWidget(Button.builder(Component.literal("Build"), button -> {
            String request = input.getValue().trim();
            if (request.isEmpty()) return;
            lastRequest = request;
            send("!build " + request);
        }).bounds(left, top + 44, 98, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Undo last"), button -> send("!undo"))
                .bounds(left + 102, top + 44, 98, 20).build());

        addRenderableWidget(Button.builder(Component.literal("Close"), button -> onClose())
                .bounds(left, top + 68, 200, 20).build());
    }

    private void send(String message) {
        Minecraft client = Minecraft.getInstance();
        if (client.player != null) client.player.connection.sendChat(message);
        onClose();
    }
}
