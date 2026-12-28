package com.gtnewhorizons.marionettenh.client.command;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import net.minecraft.client.gui.GuiChat;
import net.minecraft.client.gui.GuiNewChat;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.event.ClickEvent;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.IChatComponent;
import net.minecraftforge.client.ClientCommandHandler;

import com.gtnewhorizons.marionettenh.client.ClientRuntime;
import com.gtnewhorizons.marionettenh.common.command.CommonCommands;
import com.gtnewhorizons.marionettenh.common.command.ServerCommands;
import com.gtnewhorizons.marionettenh.log.WaitGuard;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Phase;

/** Reading, sending and clicking chat. */
final class ChatCommands extends ClientCommands {

    ChatCommands(ClientRuntime runtime) {
        super(runtime);
    }

    private static String rootMessage(Throwable t) {
        while (t.getCause() != null) t = t.getCause();
        return t.getMessage() == null ? String.valueOf(t) : t.getMessage();
    }

    Object chatPrint(Map<String, Object> args) {
        if (mc.thePlayer == null) throw new CommandException("no_player", "not in a world");
        IChatComponent component;
        try {
            component = IChatComponent.Serializer.func_150699_a((String) args.get("json"));
        } catch (RuntimeException e) {
            throw new CommandException("bad_args", "json isn't a chat component: " + rootMessage(e));
        }
        if (component == null) throw new CommandException("bad_args", "the JSON made no component");
        Map<String, Object> out = map();
        out.put(
            "class",
            component.getClass()
                .getName());
        if (Boolean.TRUE.equals(args.get("client-click"))) {
            final String text = component.getUnformattedText();
            try {
                Object click = Class.forName("com.gtnewhorizon.gtnhlib.chat.ClientClickEvent")
                    .getConstructor(Runnable.class)
                    .newInstance((Runnable) () -> runtime.event("client_click", map("text", text)));
                component.getChatStyle()
                    .setChatClickEvent((net.minecraft.event.ClickEvent) click);
                out.put("clientClick", Boolean.TRUE);
            } catch (ReflectiveOperationException e) {
                throw new CommandException("no_client_click", "this GTNHLib has no ClientClickEvent");
            }
        }
        mc.ingameGUI.getChatGUI()
            .printChatMessage(component);
        out.put("formatted", component.getFormattedText());
        out.put("text", component.getUnformattedText());
        return out;
    }

    Object chatClick(Map<String, Object> args) {
        if (mc.thePlayer == null) throw new CommandException("no_player", "not in a world");
        Pattern pattern;
        try {
            pattern = Pattern.compile((String) args.get("text"));
        } catch (PatternSyntaxException e) {
            throw new CommandException("bad_args", "bad text regex: " + e.getDescription());
        }
        // Chat only reports the component under a point while it's open
        if (!(mc.currentScreen instanceof GuiChat)) mc.displayGuiScreen(new GuiChat());
        int nth = intArg(args, "nth");
        int button = mouseButton((String) args.get("button"));
        int settleTicks = intArg(args, "settle-ticks");
        return new Deferred() {

            private int frames;
            private ClickTask click;
            private Map<String, Object> found;

            @Override
            public Object poll(Phase phase) throws Exception {
                if (click == null) {
                    if (phase != Phase.RENDER_START || ++frames < 3) return null;
                    found = findChatText(pattern, nth);
                    int scale = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight).getScaleFactor();
                    click = new ClickTask(
                        runtime,
                        mc.currentScreen,
                        null,
                        ((Number) found.get("rawX")).intValue() / scale,
                        (mc.displayHeight - ((Number) found.get("rawY")).intValue()) / scale,
                        button,
                        false,
                        settleTicks);
                }
                Object result = click.poll(phase);
                if (result == null) return null;
                found.put("click", result);
                return found;
            }

            @Override
            public void cancel() {
                if (click != null) click.cancel();
            }
        };
    }

    /**
     * Scans the open chat for clickable text, newest first. The chat box only knows raw window pixels and hands back
     * one
     * fragment per bit of formatting, and a wrapped message is split over several lines, so this matches one fragment.
     */
    Map<String, Object> findChatText(Pattern pattern, int nth) {
        GuiNewChat chat = mc.ingameGUI.getChatGUI();
        int scale = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight).getScaleFactor();
        // By chat row and text, each hit test hands back a fresh object
        Set<String> seen = new HashSet<>();
        int rowHeight = scale * 9;
        List<String> clickable = new ArrayList<>();
        int matched = 0;
        for (int rawY = 0; rawY < mc.displayHeight; rawY += scale) {
            for (int rawX = 0; rawX < mc.displayWidth; rawX += scale) {
                IChatComponent component = chat.func_146236_a(rawX, rawY);
                if (component == null) continue;
                ClickEvent event = component.getChatStyle()
                    .getChatClickEvent();
                if (event == null) continue;
                String text = EnumChatFormatting.getTextWithoutFormattingCodes(component.getUnformattedTextForChat());
                if (!seen.add(rawY / rowHeight + "|" + text)) continue;
                clickable.add(text);
                if (!pattern.matcher(text)
                    .find() || matched++ < nth) continue;

                // The first pixel hit is the fragment's bottom left, a pixel lost in the GUI round trip would miss it.
                // Aim
                // for the middle
                int endX = rawX;
                while (endX + scale < mc.displayWidth && component.equals(chat.func_146236_a(endX + scale, rawY))) {
                    endX += scale;
                }
                int aimX = (rawX + endX) / 2;
                int topY = rawY;
                while (topY + scale < mc.displayHeight && component.equals(chat.func_146236_a(aimX, topY + scale))) {
                    topY += scale;
                }
                int aimY = (rawY + topY) / 2;

                Map<String, Object> out = map("text", text);
                out.put(
                    "action",
                    event.getAction() == null ? null
                        : event.getAction()
                            .name());
                out.put("value", event.getValue());
                out.put("rawX", (long) aimX);
                out.put("rawY", (long) aimY);
                return out;
            }
        }
        throw new CommandException(
            "not_found",
            "no clickable chat text matching " + pattern + ". Clickable right now: " + clickable);
    }

    /** What C01PacketChatMessage keeps of a message. */
    private static final int MAX_CHAT = 100;

    Object chat(Map<String, Object> args) {
        if (mc.thePlayer == null) throw new CommandException("no_player", "not in a world");
        String text = (String) args.get("text");
        for (int i = 0; i < text.length(); i++) {
            // The server kicks the player for any of these, in singleplayer too
            if (!net.minecraft.util.ChatAllowedCharacters.isAllowedCharacter(text.charAt(i))) {
                throw new CommandException(
                    "bad_args",
                    "chat can't send "
                        + (text.charAt(i) == '\u00a7' ? "a section sign" : "character " + (int) text.charAt(i))
                        + ": the server would kick the player for it. command runs server commands with any text");
            }
        }
        if (text.length() > MAX_CHAT) {
            // The packet would cut it at 100 without a word
            throw new CommandException(
                "bad_args",
                "chat sends at most " + MAX_CHAT
                    + " characters, as the chat box does, and this is "
                    + text.length()
                    + ". command takes longer server commands");
        }
        boolean command = text.startsWith("/");
        // A command that throws logs the stack trace, which is what to show for it.
        WaitGuard guard = command ? CommonCommands.guard(mc.mcDataDir, args, true) : null;
        // The same steps GuiChat takes when you press enter.
        mc.ingameGUI.getChatGUI()
            .addToSentMessages(text);
        long cursor = runtime.events.head();
        int client = ClientCommandHandler.instance.executeCommand(mc.thePlayer, text);
        if (client == 0) {
            mc.thePlayer.sendChatMessage(text);
        }
        Map<String, Object> out = map("sent", Boolean.TRUE);
        if (client != 0) out.put("clientCommand", Boolean.TRUE);
        int replyTicks = intArg(args, "reply-ticks");
        if (replyTicks == 0) {
            if (client < 0) throw new CommandException("command_failed", "the client command " + text + " failed");
            return out;
        }
        long target = runtime.clientTicks() + replyTicks;
        return (Deferred) phase -> {
            if (phase != Phase.CLIENT_END || runtime.clientTicks() < target) return null;
            List<Object> replies = new ArrayList<>();
            String failure = null;
            for (Object event : (List<?>) runtime.events.read(cursor, 200, "chat")
                .get("events")) {
                Map<?, ?> data = (Map<?, ?>) ((Map<?, ?>) event).get("data");
                replies.add(data.get("text"));
                if (failure == null && data.get("commandError") != null) failure = (String) data.get("commandError");
            }
            out.put("replies", replies);
            if (!command) return out;
            Map<String, Object> detail = map("replies", replies);
            Map<String, Object> logged = guard.poll();
            if (logged != null && logged.get("problem") != null) detail.put("problem", logged.get("problem"));
            if (failure != null) {
                detail.put("key", failure);
                String code = ServerCommands.commandFailureCode(failure);
                throw new CommandException(code, text + " failed: " + String.join(" | ", strings(replies)), detail);
            }
            if (client < 0)
                throw new CommandException("command_failed", "the client command " + text + " failed", detail);
            if (logged != null) {
                throw new CommandException("command_failed", text + ": " + WaitGuard.describe(logged), detail);
            }
            return out;
        };
    }

    static List<String> strings(List<Object> values) {
        List<String> out = new ArrayList<>();
        for (Object value : values) out.add(String.valueOf(value));
        return out;
    }
}
