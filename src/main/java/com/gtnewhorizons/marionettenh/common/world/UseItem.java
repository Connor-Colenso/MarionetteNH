package com.gtnewhorizons.marionettenh.common.world;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.FakePlayerFactory;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizons.marionettenh.common.command.ServerCommands;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.mojang.authlib.GameProfile;

import cpw.mods.fml.common.registry.GameData;

/**
 * Right-click a block face with an item as a fake player, on the server. Places things the way a player would, so
 * multiparts (ProjectRed wires and gates, covers), item blocks with their own placement logic and tools all work
 * without a client or a real player in the world.
 */
public final class UseItem {

    private static final GameProfile PROFILE = new GameProfile(
        UUID.nameUUIDFromBytes("Marionette".getBytes(java.nio.charset.StandardCharsets.UTF_8)),
        "[Marionette]");
    private static final String[] SIDES = { "down", "up", "north", "south", "west", "east" };

    private UseItem() {}

    public static Object run(Map<String, Object> args) {
        WorldServer world = ServerCommands.world(args);
        int x = Coordinates.block(args, "x"), y = Coordinates.block(args, "y"), z = Coordinates.block(args, "z");
        Chunks.load(world, x, z);
        int side = side((String) args.get("side"));
        ItemStack stack = stack((String) args.get("item"));
        boolean sneak = Boolean.TRUE.equals(args.get("sneak"));
        float yaw = args.containsKey("yaw") ? Coordinates.yaw(((Number) args.get("yaw")).doubleValue()) : 0f;
        float pitch = args.containsKey("pitch") ? ((Number) args.get("pitch")).floatValue() : 0f;
        ForgeDirection face = ForgeDirection.getOrientation(side);
        float hx = 0.5f + face.offsetX * 0.5f, hy = 0.5f + face.offsetY * 0.5f, hz = 0.5f + face.offsetZ * 0.5f;

        FakePlayer player = FakePlayerFactory.get(world, PROFILE);
        // Stand a little out from the clicked face, looking the way asked, so placement code that reads the
        // player's facing (gates, pistons, furnaces) gets something sensible.
        player.setLocationAndAngles(
            x + 0.5 + face.offsetX * 1.5,
            y + 0.5 + face.offsetY * 1.5 - player.getEyeHeight(),
            z + 0.5 + face.offsetZ * 1.5,
            yaw,
            pitch);
        player.rotationYawHead = yaw;
        player.setSneaking(sneak);
        player.inventory.currentItem = 0;
        player.inventory.setInventorySlotContents(0, stack);
        int before = stack.stackSize;
        boolean used;
        ItemStack left;
        NetHandlerPlayServer noOne = player.playerNetServerHandler;
        // A click a mod cancels is answered with a packet
        player.playerNetServerHandler = new NowhereHandler(world.func_73046_m(), player);
        try {
            used = player.theItemInWorldManager.activateBlockOrUseItem(player, world, stack, x, y, z, side, hx, hy, hz);
            left = player.inventory.getStackInSlot(0);
        } finally {
            player.playerNetServerHandler = noOne;
            player.setSneaking(false);
            player.inventory.setInventorySlotContents(0, null);
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("used", used);
        out.put("consumed", (long) (before - (left == null ? 0 : left.stackSize)));
        out.put("clicked", block(world, x, y, z));
        out.put("side", SIDES[side]);
        out.put("placedAt", block(world, x + face.offsetX, y + face.offsetY, z + face.offsetZ));
        return out;
    }

    private static final class NowhereHandler extends NetHandlerPlayServer {

        NowhereHandler(MinecraftServer server, FakePlayer player) {
            super(server, new NetworkManager(false), player);
        }

        @Override
        public void sendPacket(Packet packet) {}
    }

    private static Map<String, Object> block(WorldServer world, int x, int y, int z) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("x", (long) x);
        out.put("y", (long) y);
        out.put("z", (long) z);
        Block block = world.getBlock(x, y, z);
        out.put(
            "block",
            GameData.getBlockRegistry()
                .getNameForObject(block));
        out.put("meta", (long) world.getBlockMetadata(x, y, z));
        TileEntity tile = world.getTileEntity(x, y, z);
        if (tile != null) out.put(
            "tile",
            tile.getClass()
                .getName());
        return out;
    }

    private static int side(String name) {
        if (name == null) return 1;
        for (int i = 0; i < SIDES.length; i++) if (SIDES[i].equals(name)) return i;
        throw new CommandException("bad_args", "side is one of down, up, north, south, west, east");
    }

    private static ItemStack stack(String key) {
        int at = key.lastIndexOf('@');
        String name = at < 0 ? key : key.substring(0, at);
        int meta = 0;
        if (at >= 0) {
            try {
                meta = Integer.parseInt(key.substring(at + 1));
            } catch (NumberFormatException e) {
                throw new CommandException("bad_args", "bad meta in " + key + ", use modid:name@meta");
            }
        }
        if (name.indexOf(':') < 0) name = "minecraft:" + name;
        Item item = GameData.getItemRegistry()
            .getObject(name);
        if (item == null) throw new CommandException("bad_args", "no item called " + name + ", items finds the name");
        return new ItemStack(item, 1, meta);
    }
}
