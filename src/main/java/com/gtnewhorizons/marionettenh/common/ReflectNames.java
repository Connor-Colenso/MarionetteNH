package com.gtnewhorizons.marionettenh.common;

import java.lang.reflect.Field;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiContainer;

/** Every private game field Marionette reads, with its MCP name first and SRG name second. */
public final class ReflectNames {

    static final Object[][] ALL = { { Minecraft.class, "isGamePaused", "field_71445_n" },
        { GuiContainer.class, "guiLeft", "field_147003_i" }, { GuiContainer.class, "guiTop", "field_147009_r" },
        { GuiContainer.class, "xSize", "field_146999_f" }, { GuiContainer.class, "ySize", "field_147000_g" },
        { GuiContainer.class, "theSlot", "field_147006_u" }, { GuiScreen.class, "buttonList", "field_146292_n" },
        { GuiButton.class, "width", "field_146120_f" }, { GuiButton.class, "height", "field_146121_g" } };

    public static final Field GAME_PAUSED = field(0);
    public static final Field GUI_LEFT = field(1);
    public static final Field GUI_TOP = field(2);
    public static final Field X_SIZE = field(3);
    public static final Field Y_SIZE = field(4);
    public static final Field THE_SLOT = field(5);
    public static final Field BUTTON_LIST = field(6);
    public static final Field BUTTON_WIDTH = field(7);
    public static final Field BUTTON_HEIGHT = field(8);

    private ReflectNames() {}

    private static Field field(int row) {
        return Reflect.field((Class<?>) ALL[row][0], (String) ALL[row][1], (String) ALL[row][2]);
    }
}
