package com.gtnewhorizons.marionettenh.client;

import java.awt.Point;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumChatFormatting;

import codechicken.lib.gui.GuiDraw;
import codechicken.nei.guihook.GuiContainerManager;
import codechicken.nei.guihook.IContainerObjectHandler;
import codechicken.nei.guihook.IContainerTooltipHandler;

/**
 * Listens at the end of NEI's tooltip handler chain while a command is hovering. The list NEI passes through here is
 * the one it goes on to draw, and NEI keeps editing it in place afterwards (hotkey lines, line spacing), so this holds
 * on to the list and reads it at the end of the frame instead of copying it now.
 *
 * Only loaded when NEI is installed.
 */
final class TooltipCapture implements IContainerTooltipHandler {

    private List<String> captured;
    private ItemStack stack;
    private GuiContainerManager manager;
    /** Where NEI thinks the mouse is, for telling a failed hover apart from an empty slot. */
    int seenX = -1;
    int seenY = -1;

    void install(GuiContainer gui) {
        GuiContainerManager.tooltipHandlers.add(this);
        manager = GuiContainerManager.getManager(gui);
        // Screens that are themselves tooltip handlers get a private copy of the list made when they opened.
        if (manager != null && manager.instanceTooltipHandlers != GuiContainerManager.tooltipHandlers) {
            manager.instanceTooltipHandlers.add(this);
        }
    }

    void remove() {
        GuiContainerManager.tooltipHandlers.remove(this);
        if (manager != null && manager.instanceTooltipHandlers != GuiContainerManager.tooltipHandlers) {
            manager.instanceTooltipHandlers.remove(this);
        }
        manager = null;
    }

    void clear() {
        captured = null;
        stack = null;
    }

    boolean hasTooltip() {
        return captured != null && !captured.isEmpty();
    }

    ItemStack stack() {
        return stack;
    }

    List<String> lines() {
        return captured == null ? new ArrayList<String>() : new ArrayList<>(captured);
    }

    static List<String> plain(List<String> lines) {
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
        captured = currenttip;
        stack = null;
        seenX = mousex;
        seenY = mousey;
        probe(gui, mousex, mousey);
        return currenttip;
    }

    @Override
    public List<String> handleItemTooltip(GuiContainer gui, ItemStack itemstack, int mousex, int mousey,
        List<String> currenttip) {
        captured = currenttip;
        stack = itemstack;
        return currenttip;
    }

    /** Why NEI would or would not show an item tooltip this frame, for debugging a hover that lands on nothing. */
    Map<String, Object> debug;

    private void probe(GuiContainer gui, int mousex, int mousey) {
        Map<String, Object> out = new LinkedHashMap<>();
        Point mouse = GuiDraw.getMousePosition();
        out.put("guiDrawX", (long) mouse.x);
        out.put("guiDrawY", (long) mouse.y);
        out.put("guiDrawWidth", (long) GuiDraw.displaySize().width);
        out.put("guiDrawDisplayWidth", (long) GuiDraw.displayRes().width);
        out.put("shouldShow", GuiContainerManager.shouldShowTooltip(gui));
        ItemStack over = GuiContainerManager.getStackMouseOver(gui);
        out.put("stackOver", over == null ? null : over.toString());
        List<String> veto = new ArrayList<>();
        List<String> covering = new ArrayList<>();
        for (IContainerObjectHandler handler : GuiContainerManager.objectHandlers) {
            if (!handler.shouldShowTooltip(gui)) veto.add(handler.getClass().getName());
            if (handler.objectUnderMouse(gui, mouse.x, mouse.y)) covering.add(handler.getClass().getName());
        }
        out.put("vetoedBy", veto);
        out.put("objectUnderMouse", covering);
        debug = out;
    }

    /** NEI's own path for one stack, without the mouse. Used by the fast dump mode. */
    static List<String> neiTooltip(ItemStack stack, GuiContainer gui) {
        List<String> tip = GuiContainerManager.itemDisplayNameMultiline(stack, gui, true);
        GuiContainerManager.applyItemCountDetails(tip, stack);
        for (IContainerTooltipHandler handler : GuiContainerManager.tooltipHandlers) {
            tip = handler.handleItemTooltip(gui, stack, 0, 0, tip);
        }
        return tip;
    }
}
