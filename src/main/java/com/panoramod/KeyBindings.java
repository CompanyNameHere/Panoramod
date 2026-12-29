package com.panoramod;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.lwjgl.glfw.GLFW;

public final class KeyBindings {
    public static final KeyMapping CAPTURE_PANORAMA = new KeyMapping(
            "key.panoramod.capture",
            KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM,
            GLFW.GLFW_KEY_F9,
            "key.categories.panoramod"
    );

    public static void register(RegisterKeyMappingsEvent event) {
        event.register(CAPTURE_PANORAMA);
    }

    private KeyBindings() {}
}
