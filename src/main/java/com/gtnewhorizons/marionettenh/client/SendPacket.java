package com.gtnewhorizons.marionettenh.client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.JsonToNBT;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTException;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.PacketBuffer;

import com.gtnewhorizons.marionettenh.command.Json;
import com.gtnewhorizons.marionettenh.server.CommandException;

import cpw.mods.fml.common.network.FMLEmbeddedChannel;
import cpw.mods.fml.common.network.FMLOutboundHandler;
import cpw.mods.fml.common.network.NetworkRegistry;
import cpw.mods.fml.common.network.internal.FMLProxyPacket;
import cpw.mods.fml.common.registry.GameData;
import cpw.mods.fml.relauncher.Side;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

/**
 * send-packet: write a payload by hand and send it to the server on a mod's FML channel, the way a modified client
 * would. The bytes go out through the channel's own outbound pipeline (FMLProxyPacket passes the mod's codec
 * untouched), so the server decodes and handles them exactly as if the mod had sent them.
 */
final class SendPacket {

    private static final int MAX_PAYLOAD = 32767;
    private static final int HEX_SHOWN = 256;

    private SendPacket() {}

    static Object send(Map<String, Object> args) {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.getNetHandler() == null) {
            throw new CommandException("no_player", "not connected to a world");
        }
        String channel = (String) args.get("channel");
        FMLEmbeddedChannel embedded = NetworkRegistry.INSTANCE.getChannel(channel, Side.CLIENT);
        if (embedded == null) {
            throw new CommandException("no_channel", "no FML channel called " + channel + ". Known: " + channels());
        }
        Object parsed;
        try {
            parsed = Json.parse((String) args.get("parts"));
        } catch (Json.ParseException e) {
            throw new CommandException("bad_args", "parts is not JSON: " + e.getMessage());
        }
        if (!(parsed instanceof List)) throw new CommandException("bad_args", "parts is a JSON array");
        ByteBuf payload = Unpooled.buffer();
        writeAll(payload, (List<?>) parsed);
        int size = payload.readableBytes();
        if (size > MAX_PAYLOAD) {
            throw new CommandException(
                "too_big",
                size + " bytes, a client to server custom payload holds at most " + MAX_PAYLOAD);
        }
        int count = ((Long) args.get("count")).intValue();
        for (int i = 0; i < count; i++) {
            FMLProxyPacket packet = new FMLProxyPacket(payload.copy(), channel);
            embedded.attr(FMLOutboundHandler.FML_MESSAGETARGET)
                .set(FMLOutboundHandler.OutboundTarget.TOSERVER);
            embedded.writeAndFlush(packet);
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("channel", channel);
        out.put("bytes", size);
        out.put("sent", count);
        out.put("hex", hex(payload, HEX_SHOWN));
        if (size > HEX_SHOWN) out.put("hexTruncated", Boolean.TRUE);
        return out;
    }

    private static String channels() {
        // NetworkRegistry has no public list of channel names, so read its map.
        try {
            java.lang.reflect.Field field = NetworkRegistry.class.getDeclaredField("channels");
            field.setAccessible(true);
            Object sides = field.get(NetworkRegistry.INSTANCE);
            Object client = ((Map<?, ?>) sides).get(Side.CLIENT);
            TreeSet<String> names = new TreeSet<>();
            for (Object key : ((Map<?, ?>) client).keySet()) names.add(String.valueOf(key));
            return names.toString();
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "(could not list them: " + e + ")";
        }
    }

    private static void writeAll(ByteBuf buf, List<?> parts) {
        for (Object part : parts) write(buf, part);
    }

    private static void write(ByteBuf buf, Object part) {
        if (part instanceof List) {
            group(buf, (List<?>) part);
            return;
        }
        if (!(part instanceof String)) {
            throw new CommandException(
                "bad_args",
                "each part is \"type:value\" or [\"varlen\", parts...], got " + part);
        }
        String text = (String) part;
        int colon = text.indexOf(':');
        if (colon < 0) throw new CommandException("bad_args", "part " + text + " needs type:value");
        String type = text.substring(0, colon);
        String value = text.substring(colon + 1);
        try {
            switch (type) {
                case "byte" -> buf.writeByte((int) number(value));
                case "short" -> buf.writeShort((int) number(value));
                case "int" -> buf.writeInt((int) number(value));
                case "long" -> buf.writeLong(number(value));
                case "float" -> buf.writeFloat(Float.parseFloat(value));
                case "double" -> buf.writeDouble(Double.parseDouble(value));
                case "bool" -> buf.writeBoolean(bool(value));
                case "varint" -> varint(buf, (int) number(value));
                case "utf" -> {
                    byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
                    varint(buf, bytes.length);
                    buf.writeBytes(bytes);
                }
                case "text" -> buf.writeBytes(value.getBytes(StandardCharsets.UTF_8));
                case "hex" -> buf.writeBytes(unhex(value));
                case "item" -> new PacketBuffer(buf).writeItemStackToBuffer(stack(value));
                case "nbt" -> new PacketBuffer(buf).writeNBTTagCompoundToBuffer(compound(value));
                case "gzipnbt" -> {
                    NBTTagCompound tag = compound(value);
                    if (tag == null) throw new CommandException("bad_args", "gzipnbt needs a compound");
                    buf.writeBytes(CompressedStreamTools.compress(tag));
                }
                default -> throw new CommandException(
                    "bad_args",
                    "unknown part type " + type
                        + ". Types: byte short int long float double bool varint utf text hex item nbt gzipnbt,"
                        + " and the groups varlen shortlen intlen");
            }
        } catch (IOException e) {
            throw new CommandException("bad_args", "could not write " + text + ": " + e);
        } catch (NumberFormatException e) {
            throw new CommandException("bad_args", "bad number in " + text);
        }
    }

    /** ["varlen", parts...]: the parts, after their length in bytes as a varint, short or int. */
    private static void group(ByteBuf buf, List<?> group) {
        if (group.isEmpty() || !(group.get(0) instanceof String)) {
            throw new CommandException("bad_args", "a group starts with varlen, shortlen or intlen");
        }
        String kind = (String) group.get(0);
        ByteBuf inner = Unpooled.buffer();
        writeAll(inner, group.subList(1, group.size()));
        int length = inner.readableBytes();
        switch (kind) {
            case "varlen" -> varint(buf, length);
            case "shortlen" -> buf.writeShort(length);
            case "intlen" -> buf.writeInt(length);
            default -> throw new CommandException("bad_args", "a group starts with varlen, shortlen or intlen");
        }
        buf.writeBytes(inner);
    }

    /** A plain number, or #modid:name for an item's registry id, or #block:modid:name for a block's. */
    private static long number(String value) {
        if (value.startsWith("#block:")) {
            String name = value.substring(7);
            Block block = GameData.getBlockRegistry()
                .getObject(name);
            if (block == null || !GameData.getBlockRegistry()
                .containsKey(name)) throw new CommandException("bad_args", "no block called " + name);
            return Block.getIdFromBlock(block);
        }
        if (value.startsWith("#")) {
            String name = value.substring(1);
            Item item = GameData.getItemRegistry()
                .getObject(name);
            if (item == null) throw new CommandException("bad_args", "no item called " + name);
            return Item.getIdFromItem(item);
        }
        return Long.decode(value);
    }

    private static boolean bool(String value) {
        if (value.equals("true") || value.equals("1")) return true;
        if (value.equals("false") || value.equals("0")) return false;
        throw new CommandException("bad_args", "bool is true or false, got " + value);
    }

    private static void varint(ByteBuf buf, int value) {
        while ((value & ~0x7F) != 0) {
            buf.writeByte((value & 0x7F) | 0x80);
            value >>>= 7;
        }
        buf.writeByte(value);
    }

    private static byte[] unhex(String value) {
        String clean = value.replaceAll("[\\s:]", "");
        if (clean.length() % 2 != 0) throw new CommandException("bad_args", "hex needs whole bytes: " + value);
        byte[] out = new byte[clean.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(clean.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    private static NBTTagCompound compound(String value) {
        if (value.equals("null")) return null;
        try {
            NBTBase tag = JsonToNBT.func_150315_a(value);
            if (!(tag instanceof NBTTagCompound)) throw new CommandException("bad_args", "nbt has to be a {compound}");
            return (NBTTagCompound) tag;
        } catch (NBTException e) {
            throw new CommandException("bad_args", "bad nbt " + value + ": " + e.getMessage());
        }
    }

    /** modid:name@meta{nbt}*count, or null. Count and meta are written as given, unchecked. */
    static ItemStack stack(String spec) {
        String s = spec.trim();
        if (s.equals("null")) return null;
        int count = 1;
        int star = s.lastIndexOf('*');
        if (star > 0 && star > s.lastIndexOf('}')) {
            try {
                count = Integer.parseInt(s.substring(star + 1));
            } catch (NumberFormatException e) {
                throw new CommandException("bad_args", "bad count in " + spec);
            }
            s = s.substring(0, star);
        }
        NBTTagCompound tag = null;
        int brace = s.indexOf('{');
        if (brace > 0) {
            tag = compound(s.substring(brace));
            s = s.substring(0, brace);
        }
        int meta = 0;
        int at = s.lastIndexOf('@');
        if (at > 0) {
            try {
                meta = Integer.parseInt(s.substring(at + 1));
            } catch (NumberFormatException e) {
                throw new CommandException("bad_args", "bad meta in " + spec);
            }
            s = s.substring(0, at);
        }
        if (s.indexOf(':') < 0) s = "minecraft:" + s;
        Item item = GameData.getItemRegistry()
            .getObject(s);
        if (item == null) throw new CommandException("bad_args", "no item called " + s);
        ItemStack stack = new ItemStack(item, count, meta);
        stack.setTagCompound(tag);
        return stack;
    }

    private static String hex(ByteBuf buf, int max) {
        StringBuilder out = new StringBuilder();
        int n = Math.min(buf.readableBytes(), max);
        for (int i = 0; i < n; i++) {
            out.append(String.format("%02x", buf.getUnsignedByte(buf.readerIndex() + i)));
        }
        return out.toString();
    }
}
