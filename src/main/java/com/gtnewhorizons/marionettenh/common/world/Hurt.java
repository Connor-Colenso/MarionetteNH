package com.gtnewhorizons.marionettenh.common.world;

import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.DamageSource;

import com.gtnewhorizons.marionettenh.network.CommandException;

/**
 * hurt: damages or kills a player through the game's own damage code, armour, charms and events included. 1.7.10's
 * /kill
 * only works on whoever sends it, and only for an operator.
 */
public final class Hurt {

    private Hurt() {}

    public static Object run(Map<String, Object> args) {
        EntityPlayerMP player = WorldTools.player(args);
        String name = player.getCommandSenderName();
        if (player.getHealth() <= 0) throw new CommandException("dead", name + " is dead already");
        DamageSource source = source((String) args.get("source"));
        if (player.capabilities.disableDamage && !source.canHarmInCreative()) {
            throw new CommandException(
                "creative",
                name + " is in creative, where only outOfWorld hurts. For the rest use command --text \"gamemode 0 "
                    + name
                    + "\" first");
        }
        float before = player.getHealth();
        float amount = args.get("amount") instanceof Number number ? number.floatValue() : Float.MAX_VALUE;
        if (!(amount > 0)) throw new CommandException("bad_args", "amount has to be above 0");
        // Or a hit within half a second of another one does nothing
        player.hurtResistantTime = 0;
        boolean taken = player.attackEntityFrom(source, amount);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("player", name);
        out.put("source", source.getDamageType());
        // False when a mod or a protection cancelled it
        out.put("taken", taken);
        out.put("healthBefore", before);
        out.put("health", player.getHealth());
        out.put("dead", player.getHealth() <= 0);
        return out;
    }

    private static DamageSource source(String name) {
        switch (name) {
            case "generic":
                return DamageSource.generic;
            case "fall":
                return DamageSource.fall;
            case "lava":
                return DamageSource.lava;
            case "onFire":
                return DamageSource.onFire;
            case "drown":
                return DamageSource.drown;
            case "starve":
                return DamageSource.starve;
            case "magic":
                return DamageSource.magic;
            case "wither":
                return DamageSource.wither;
            case "cactus":
                return DamageSource.cactus;
            default:
                return DamageSource.outOfWorld;
        }
    }
}
