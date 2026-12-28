package com.gtnewhorizons.marionettenh.compat.nei;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumChatFormatting;

import codechicken.lib.gui.GuiDraw;
import codechicken.nei.guihook.GuiContainerManager;
import codechicken.nei.guihook.IContainerTooltipHandler;

/**
 * Listens at the end of NEI's tooltip handler chain while a command is hovering. The list NEI passes through here is
 * the one it goes on to draw, and NEI keeps editing it in place afterwards (hotkey lines, line spacing), so this holds
 * on to the list and reads it at the end of the frame instead of copying it now.
 *
 * Only loaded when NEI is installed.
 */
public final class TooltipCapture implements IContainerTooltipHandler {

    private List<String> captured;
    /** A copy taken as the list passes through, because packs can empty the live list once it has been drawn. */
    private List<String> snapshot = new ArrayList<>();
    private ItemStack stack;
    private GuiContainerManager manager;
    /** Where NEI thinks the mouse is, for telling a failed hover apart from an empty slot. */
    public int seenX = -1;
    public int seenY = -1;

    public void install(GuiContainer gui) {
        GuiContainerManager.tooltipHandlers.add(this);
        manager = GuiContainerManager.getManager(gui);
        // Screens that are themselves tooltip handlers get a private copy of the list made when they opened.
        if (manager != null && manager.instanceTooltipHandlers != GuiContainerManager.tooltipHandlers) {
            manager.instanceTooltipHandlers.add(this);
        }
    }

    public void remove() {
        GuiContainerManager.tooltipHandlers.remove(this);
        if (manager != null && manager.instanceTooltipHandlers != GuiContainerManager.tooltipHandlers) {
            manager.instanceTooltipHandlers.remove(this);
        }
        manager = null;
    }

    public void clear() {
        captured = null;
        snapshot = new ArrayList<>();
        stack = null;
    }

    public boolean hasTooltip() {
        return !lines().isEmpty();
    }

    public ItemStack stack() {
        return stack;
    }

    public List<String> lines() {
        // The live list is preferred because NEI adds hotkey lines and spacing after the handlers have run.
        return captured != null && !captured.isEmpty() ? new ArrayList<>(captured) : new ArrayList<>(snapshot);
    }

    public static List<String> plain(List<String> lines) {
        List<String> out = new ArrayList<>(lines.size());
        for (String line : lines) {
            if (line.startsWith(GuiDraw.TOOLTIP_HANDLER)) {
                out.add("[custom line]");
            } else {
                out.add(EnumChatFormatting.getTextWithoutFormattingCodes(line.replace(GuiDraw.TOOLTIP_LINESPACE, "")));
            }
        }
        return out;
    }

    @Override
    public List<String> handleTooltip(GuiContainer gui, int mousex, int mousey, List<String> currenttip) {
        seenX = mousex;
        seenY = mousey;
        // Packs can run this chain twice in a frame, and the second pass must not wipe an item tooltip already caught.
        if (stack == null || !currenttip.isEmpty()) {
            captured = currenttip;
            if (!currenttip.isEmpty()) {
                stack = null;
                snapshot = new ArrayList<>(currenttip);
            }
        }
        return currenttip;
    }

    @Override
    public List<String> handleItemTooltip(GuiContainer gui, ItemStack itemstack, int mousex, int mousey,
        List<String> currenttip) {
        if (itemstack != null) {
            captured = currenttip;
            snapshot = new ArrayList<>(currenttip);
            stack = itemstack;
        }
        return currenttip;
    }

    /** NEI's own path for one stack, without the mouse. Used by the fast dump mode. */
    public static List<String> neiTooltip(ItemStack stack, GuiContainer gui) {
        List<String> tip = GuiContainerManager.itemDisplayNameMultiline(stack, gui, true);
        GuiContainerManager.applyItemCountDetails(tip, stack);
        for (IContainerTooltipHandler handler : GuiContainerManager.tooltipHandlers) {
            tip = handler.handleItemTooltip(gui, stack, 0, 0, tip);
        }
        return tip;
    }
}
