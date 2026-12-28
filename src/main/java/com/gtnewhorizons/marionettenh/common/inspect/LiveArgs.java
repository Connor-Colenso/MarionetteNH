package com.gtnewhorizons.marionettenh.common.inspect;

import java.util.List;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraftforge.common.DimensionManager;

import com.gtnewhorizons.marionettenh.network.CommandException;

import cpw.mods.fml.common.FMLCommonHandler;

/**
 * Live objects as peek call arguments, for the methods that want a player, a world or a tile: @player, @player:Name,
 * @world, @world:dim, @tile:x:y:z, @tile:x:y:z:dim, @server, @class:full.Name and @root, each with a path after it if
 * need be, such as @player.inventory. A class takes its path after a #, since its own name has dots.
 */
public final class LiveArgs {

    /** The client's own player and world. A dedicated server has neither class, so the client hands them in. */
    public interface ClientSide {

        EntityPlayer player();

        World world();
    }

    public static ClientSide client;

    private LiveArgs() {}

    static Object resolve(Object root, String text) throws ReflectiveOperationException {
        boolean isClass = text.startsWith("@class:");
        int end = text.indexOf(isClass ? '#' : '.');
        String head = end < 0 ? text : text.substring(0, end);
        String path = end < 0 ? "" : text.substring(end + 1);
        String[] parts = head.substring(1)
            .split(":", -1);
        Object value = start(root, parts, text, !path.isEmpty());
        return path.isEmpty() ? value : Peek.walk(value, path);
    }

    private static Object start(Object root, String[] parts, String text, boolean hasPath)
        throws ReflectiveOperationException {
        switch (parts[0]) {
            case "root":
                if (parts.length == 1) return root;
                break;
            case "server":
                if (parts.length == 1) return server();
                break;
            case "player":
                if (parts.length <= 2) return player(parts.length == 2 ? parts[1] : null);
                break;
            case "world":
                if (parts.length <= 2) return world(parts.length == 2 ? (Integer) number(parts[1], text) : null);
                break;
            case "tile":
                if (parts.length == 4 || parts.length == 5) {
                    World world = world(parts.length == 5 ? (Integer) number(parts[4], text) : null);
                    TileEntity tile = world
                        .getTileEntity(number(parts[1], text), number(parts[2], text), number(parts[3], text));
                    if (tile == null) throw new CommandException("not_found", "no tile entity at " + text);
                    return tile;
                }
                break;
            case "class":
                if (parts.length == 2) {
                    Class<?> type = Class.forName(parts[1], false, LiveArgs.class.getClassLoader());
                    return hasPath ? new Peek.Statics(type) : type;
                }
                break;
            default:
        }
        throw new CommandException(
            "bad_args",
            text + " isn't a live object. There are @player, @player:Name, @world, @world:dim, @tile:x:y:z,"
                + " @tile:x:y:z:dim, @server, @class:full.Name and @root");
    }

    private static int number(String text, String whole) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            throw new CommandException("bad_args", text + " in " + whole + " isn't a whole number");
        }
    }

    private static boolean onClient() {
        return client != null && FMLCommonHandler.instance()
            .getEffectiveSide()
            .isClient();
    }

    private static MinecraftServer server() {
        MinecraftServer server = MinecraftServer.getServer();
        if (server == null) throw new CommandException("no_server", "no server is running");
        return server;
    }

    private static Object player(String name) {
        if (onClient()) {
            EntityPlayer me = client.player();
            if (me == null) throw new CommandException("no_player", "not in a world");
            if (name == null || name.equals(me.getCommandSenderName())) return me;
            EntityPlayer other = client.world()
                .getPlayerEntityByName(name);
            if (other == null) throw new CommandException("no_player", "the client can't see " + name);
            return other;
        }
        List<?> players = server().getConfigurationManager().playerEntityList;
        for (Object player : players) {
            if (name != null && name.equalsIgnoreCase(((EntityPlayer) player).getCommandSenderName())) return player;
        }
        if (name != null) throw new CommandException("no_player", name + " is not online");
        if (players.size() == 1) return players.get(0);
        throw new CommandException(
            players.isEmpty() ? "no_player" : "bad_args",
            players.isEmpty() ? "nobody is online" : "more than one player is on, say which with @player:Name");
    }

    private static World world(Integer dim) {
        if (onClient()) {
            World world = client.world();
            if (world == null) throw new CommandException("no_player", "not in a world");
            if (dim != null && dim != world.provider.dimensionId) {
                throw new CommandException("bad_args", "the client only has dimension " + world.provider.dimensionId);
            }
            return world;
        }
        World world = DimensionManager.getWorld(dim == null ? 0 : dim);
        if (world == null) throw new CommandException("not_found", "dimension " + dim + " isn't loaded");
        return world;
    }
}
