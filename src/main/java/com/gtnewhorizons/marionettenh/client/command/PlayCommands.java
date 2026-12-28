package com.gtnewhorizons.marionettenh.client.command;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import net.minecraft.block.material.Material;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.util.MathHelper;
import net.minecraft.util.Vec3;

import org.lwjgl.input.Keyboard;

import com.gtnewhorizons.marionettenh.client.ClientRuntime;
import com.gtnewhorizons.marionettenh.client.input.KeyNames;
import com.gtnewhorizons.marionettenh.client.input.PlayScript;
import com.gtnewhorizons.marionettenh.client.input.PlayScript.Condition;
import com.gtnewhorizons.marionettenh.client.input.PlayScript.Step;
import com.gtnewhorizons.marionettenh.common.world.Coordinates;
import com.gtnewhorizons.marionettenh.network.CommandException;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Deferred;
import com.gtnewhorizons.marionettenh.network.Dispatcher.Phase;

/**
 * play: a list of timed inputs that runs inside the game, a tick at a time. From outside, every command costs a round
 * trip of a few frames, which is too slow and too uneven to jump a gap or fight anything.
 */
final class PlayCommands extends ClientCommands {

    private static final int MAX_REPORTED = 200;
    /** A repeat whose steps take no time would never let go of the tick. */
    private static final int MAX_STEPS_A_TICK = 1000;
    /** LWJGL 2 has room for 50 events between ticks. */
    private static final int MAX_EVENTS_A_TICK = 30;
    private static final double ARRIVED = 0.35;
    /** How long go may get no closer before it gives up. */
    private static final int STUCK_TICKS = 60;

    private final KeyboardCommands keyboard;

    PlayCommands(ClientRuntime runtime, KeyboardCommands keyboard) {
        super(runtime);
        this.keyboard = keyboard;
    }

    Object play(Map<String, Object> args) {
        if (mc.thePlayer == null) throw new CommandException("no_player", "not in a world");
        if (runtime.ticks.frozen())
            throw new CommandException("frozen", "the world is frozen, so nothing would move: tick-unfreeze first");
        List<Step> steps;
        try {
            steps = PlayScript.parse((String) args.get("steps"));
        } catch (IllegalArgumentException e) {
            throw new CommandException("bad_args", e.getMessage());
        }
        Map<String, Integer> codes = new HashMap<>();
        resolve(steps, codes);
        return new Play(steps, codes, intArg(args, "trace"), ((Number) args.get("timeout")).doubleValue());
    }

    /** Every key the steps name, looked up before the first one goes down. */
    private void resolve(List<Step> steps, Map<String, Integer> codes) {
        for (Step step : steps) {
            for (String key : step.keys) codes.computeIfAbsent(key, name -> code(step, name));
            if (step.verb == PlayScript.Verb.GO) {
                for (String key : new String[] { "forward", "jump" })
                    codes.computeIfAbsent(key, name -> code(step, name));
            }
            if (step.verb == PlayScript.Verb.SLOT) codes
                .computeIfAbsent("slot" + step.count, name -> bound(step, mc.gameSettings.keyBindsHotbar[step.count]));
            resolve(step.body, codes);
        }
    }

    /** What the player does (forward, attack), through whichever key it's bound to, or else a key by name. */
    private int code(Step step, String name) {
        GameSettings settings = mc.gameSettings;
        switch (name) {
            case "forward":
                return bound(step, settings.keyBindForward);
            case "back":
                return bound(step, settings.keyBindBack);
            case "left":
                return bound(step, settings.keyBindLeft);
            case "right":
                return bound(step, settings.keyBindRight);
            case "jump":
                return bound(step, settings.keyBindJump);
            case "sneak":
                return bound(step, settings.keyBindSneak);
            case "sprint":
                return bound(step, settings.keyBindSprint);
            case "attack":
                return bound(step, settings.keyBindAttack);
            case "use":
                return bound(step, settings.keyBindUseItem);
            case "pick":
                return bound(step, settings.keyBindPickBlock);
            case "drop":
                return bound(step, settings.keyBindDrop);
            case "inventory":
                return bound(step, settings.keyBindInventory);
            default:
                int code = KeyNames.code(name.toUpperCase(Locale.ROOT));
                if (code != Keyboard.KEY_NONE) return code;
                throw new CommandException(
                    "bad_args",
                    "bad step \"" + step.text + "\": " + name + " is neither a step nor a key. See help play");
        }
    }

    private static int bound(Step step, KeyBinding binding) {
        if (binding.getKeyCode() != Keyboard.KEY_NONE) return binding.getKeyCode();
        throw new CommandException(
            "unbound",
            "\"" + step.text
                + "\" needs "
                + binding.getKeyDescription()
                + ", which has no key in this game's controls");
    }

    /** A list of steps being worked through, with how often it still goes round. */
    private static final class Block {

        final List<Step> steps;
        final Step repeat;
        int at;
        int left;
        /** What damage had been taken by then, for until hurt. */
        final float damageBefore;

        Block(List<Step> steps, Step repeat, float damageBefore) {
            this.damageBefore = damageBefore;
            this.steps = steps;
            this.repeat = repeat;
            this.left = repeat == null ? 1 : repeat.count;
        }
    }

    /**
     * Works at the end of each client tick. What it queues there is read at the start of the next one, however many
     * ticks or none a frame has, so a step lasts exactly the ticks it says. A turn made there is drawn smoothly too,
     * from the angle of the tick before.
     */
    private final class Play implements Deferred {

        private final Map<String, Integer> codes;
        private final int traceEvery;
        private final long deadline;
        private final Deque<Block> blocks = new ArrayDeque<>();
        /** Keys down now, in the order they went down. */
        private final Set<Integer> down = new LinkedHashSet<>();
        /** The ones hold put down, which a tap of the same key doesn't let go. */
        private final Set<Integer> kept = new LinkedHashSet<>();
        private final List<Object> done = new ArrayList<>();
        private final List<Object> trace = new ArrayList<>();
        private boolean started;
        private boolean finished;
        private boolean forcedFocus;
        private long tick;
        private long stepsDone;
        private Step step;
        private long stepStart;
        private float fromYaw;
        private float fromPitch;
        private float byYaw;
        private float byPitch;
        private double closest;
        private long closestAt;
        private String tracking;
        private Entity tracked;
        private boolean hadTracked;
        private Object from;
        private float lastHealth;
        private float damage;
        private float damageBefore;
        private int events;
        private boolean screenWasOpen;
        private double highest;

        Play(List<Step> steps, Map<String, Integer> codes, int traceEvery, double timeoutSeconds) {
            this.codes = codes;
            this.traceEvery = traceEvery;
            this.deadline = System.currentTimeMillis() + (long) (timeoutSeconds * 1000);
            blocks.push(new Block(steps, null, 0));
        }

        @Override
        public Object poll(Phase phase) {
            if (phase != Phase.CLIENT_END) return null;
            if (!started && !runtime.input.acquire(this)) return null;
            EntityClientPlayerMP player = mc.thePlayer;
            if (player == null) throw stopped("no_player", "the world was left");
            if (runtime.ticks.frozen()) {
                throw stopped("frozen", "the game was frozen, tick-unfreeze starts it again");
            }
            if (mc.isGamePaused()) throw stopped("game_paused", screenName() + " paused the game");
            if (System.currentTimeMillis() > deadline) throw stopped("timeout", "out of time");
            if (!started) {
                started = true;
                from = spot(player);
                lastHealth = player.getHealth();
                highest = feet(player);
            } else {
                tick++;
            }
            events = 0;
            watch(player);
            focus();
            aimAtTracked(player);
            for (int i = 0; i < MAX_STEPS_A_TICK; i++) {
                if (step == null) {
                    step = next(player);
                    if (step == null) return result(player);
                    stepStart = tick;
                    damageBefore = damage;
                    begin(player);
                }
                if (!over(player)) return null;
                report(player);
                step = null;
            }
            throw stopped("no_time_passes", "a repeat whose steps take no ticks");
        }

        private void watch(EntityClientPlayerMP player) {
            float health = player.getHealth();
            if (health < lastHealth) {
                damage += lastHealth - health;
            }
            lastHealth = health;
            highest = Math.max(highest, feet(player));
            if (traceEvery > 0 && tick % traceEvery == 0 && trace.size() < 5000) {
                trace.add(
                    Arrays.asList(
                        tick,
                        round(player.posX),
                        round(feet(player)),
                        round(player.posZ),
                        round(player.rotationYaw),
                        round(player.rotationPitch),
                        player.onGround));
            }
        }

        /** Attack held down only counts while the game thinks it has focus, and a driven window often doesn't. */
        private void focus() {
            if (mc.currentScreen != null) {
                screenWasOpen = true;
                return;
            }
            if (screenWasOpen) {
                screenWasOpen = false;
                // Opening one lets go of every binding, and nothing presses a key that never came up again
                for (int code : down) KeyBinding.setKeyBindState(code, true);
            }
            if (mc.inGameHasFocus) return;
            forcedFocus = true;
            mc.inGameHasFocus = true;
        }

        /** The next step to run, going into and round repeats. Null at the end. */
        private Step next(EntityClientPlayerMP player) {
            for (int passes = 0; !blocks.isEmpty(); passes++) {
                // Repeats inside repeats can go round without ever coming to a step
                if (passes > MAX_STEPS_A_TICK) throw stopped("no_time_passes", "a repeat whose steps take no ticks");
                Block block = blocks.peek();
                if (block.at == 0 && block.repeat != null) {
                    boolean stop = block.repeat.until != null ? holds(block.repeat.until, player, block.damageBefore)
                        : block.left == 0;
                    if (stop) {
                        blocks.pop();
                        continue;
                    }
                    if (block.repeat.until == null) block.left--;
                }
                if (block.at == block.steps.size()) {
                    if (block.repeat == null) return null;
                    block.at = 0;
                    continue;
                }
                Step next = block.steps.get(block.at++);
                if (next.verb != PlayScript.Verb.REPEAT) return next;
                blocks.push(new Block(next.body, next, damage));
            }
            return null;
        }

        private void begin(EntityClientPlayerMP player) {
            switch (step.verb) {
                case TAP:
                    for (String key : step.keys) press(codes.get(key));
                    break;
                case HOLD:
                    for (String key : step.keys) {
                        press(codes.get(key));
                        kept.add(codes.get(key));
                    }
                    break;
                case RELEASE:
                    List<Integer> up = new ArrayList<>();
                    if (step.keys.isEmpty()) up.addAll(down);
                    for (String key : step.keys) up.add(codes.get(key));
                    for (int code : up) {
                        kept.remove(code);
                        lift(code);
                    }
                    break;
                case SLOT:
                    press(codes.get("slot" + step.count));
                    break;
                case LOOK:
                    turnBy(
                        player,
                        MathHelper.wrapAngleTo180_float(Coordinates.yaw(step.numbers[0]) - player.rotationYaw),
                        (float) step.numbers[1] - player.rotationPitch);
                    break;
                case TURN:
                    turnBy(player, (float) step.numbers[0], (float) step.numbers[1]);
                    break;
                case LOOK_AT:
                    float[] angles = towards(player, step.numbers[0], step.numbers[1], step.numbers[2]);
                    turnBy(
                        player,
                        MathHelper.wrapAngleTo180_float(angles[0] - player.rotationYaw),
                        angles[1] - player.rotationPitch);
                    break;
                case TRACK:
                    tracking = step.name;
                    tracked = null;
                    hadTracked = false;
                    aimAtTracked(player);
                    if (tracking != null && tracked == null) {
                        throw stopped("no_entity", "no living entity called " + tracking + " is loaded here");
                    }
                    break;
                case GO:
                    closest = Double.MAX_VALUE;
                    for (String key : step.keys) press(codes.get(key));
                    break;
                default:
            }
        }

        /** Whether the step that is running has had its time. Lets go of what it pressed when it has. */
        private boolean over(EntityClientPlayerMP player) {
            long ticks = tick - stepStart;
            switch (step.verb) {
                case TAP:
                    if (ticks < step.count) return false;
                    for (String key : step.keys) letGo(codes.get(key));
                    return true;
                case SLOT:
                    if (ticks < 1) return false;
                    letGo(codes.get("slot" + step.count));
                    return true;
                case WAIT:
                    return ticks >= step.count;
                case LOOK:
                case TURN:
                case LOOK_AT:
                    if (ticks < step.count) {
                        // This tick's share goes on now and is seen by the tick after
                        float part = (ticks + 1) / (float) step.count;
                        player.rotationYaw = fromYaw + byYaw * part;
                        player.rotationPitch = clampPitch(fromPitch + byPitch * part);
                        return false;
                    }
                    return true;
                case GO:
                    return arrived(player, ticks);
                case UNTIL:
                    if (holds(step.until, player, damageBefore)) return true;
                    if (ticks < step.count) return false;
                    throw stopped("condition_not_met", "it didn't happen within " + step.count + " ticks");
                default:
                    return true;
            }
        }

        private boolean arrived(EntityClientPlayerMP player, long ticks) {
            double dx = step.numbers[0] - player.posX;
            double dz = step.numbers[1] - player.posZ;
            double distance = Math.sqrt(dx * dx + dz * dz);
            int forward = codes.get("forward");
            int jump = codes.get("jump");
            // Where the player would slide to if the keys came up now, so a sprint doesn't run on past the point
            double slide = Math.sqrt(player.motionX * player.motionX + player.motionZ * player.motionZ);
            if (distance < Math.max(ARRIVED, slide)) {
                letGo(forward);
                letGo(jump);
                for (String key : step.keys) letGo(codes.get(key));
                return true;
            }
            if (distance < closest - 0.05) {
                closest = distance;
                closestAt = ticks;
            } else if (ticks - closestAt > STUCK_TICKS) {
                throw stopped(
                    "stuck",
                    "no closer than " + round(closest)
                        + " blocks for "
                        + STUCK_TICKS
                        + " ticks, something is in the way");
            }
            if (tracking == null) {
                player.rotationYaw += MathHelper
                    .wrapAngleTo180_float((float) (Math.toDegrees(Math.atan2(dz, dx)) - 90) - player.rotationYaw);
            }
            press(forward);
            // Over a step up or a fence of one block, as anyone would
            if (player.isCollidedHorizontally && player.onGround || player.isInWater()) press(jump);
            else letGo(jump);
            return false;
        }

        private void turnBy(EntityClientPlayerMP player, float yaw, float pitch) {
            fromYaw = player.rotationYaw;
            fromPitch = player.rotationPitch;
            byYaw = yaw;
            byPitch = pitch;
        }

        private void aimAtTracked(EntityClientPlayerMP player) {
            if (tracking == null) return;
            if (tracked == null || !living(tracked)) tracked = nearest(player);
            if (tracked == null) return;
            hadTracked = true;
            // Where it will be drawn next tick, or a fast one is always just missed
            float[] angles = towards(
                player,
                tracked.posX + (tracked.posX - tracked.lastTickPosX),
                tracked.boundingBox.minY + tracked.height * 0.7,
                tracked.posZ + (tracked.posZ - tracked.lastTickPosZ));
            player.rotationYaw += MathHelper.wrapAngleTo180_float(angles[0] - player.rotationYaw);
            player.rotationPitch = angles[1];
        }

        private boolean living(Entity entity) {
            return entity.worldObj == mc.theWorld && entity.isEntityAlive()
                && mc.theWorld.loadedEntityList.contains(entity);
        }

        private Entity nearest(EntityClientPlayerMP player) {
            Entity best = null;
            double nearest = Double.MAX_VALUE;
            for (Object object : mc.theWorld.loadedEntityList) {
                if (!(object instanceof Entity entity) || entity == player || !entity.isEntityAlive()) continue;
                String name = EntityList.getEntityString(entity);
                if (!tracking.equalsIgnoreCase(
                    entity.getClass()
                        .getSimpleName())
                    && !tracking.equalsIgnoreCase(name)
                    && !tracking.equalsIgnoreCase(entity.getCommandSenderName())) continue;
                double distance = distance(player, entity);
                if (distance < nearest) {
                    nearest = distance;
                    best = entity;
                }
            }
            return best;
        }

        private boolean holds(Condition condition, EntityClientPlayerMP player, float damageBefore) {
            switch (condition.what) {
                case "ground":
                    return player.onGround;
                case "air":
                    return !player.onGround;
                case "water":
                    return player.isInsideOfMaterial(Material.water) || player.isInWater();
                case "blocked":
                    return player.isCollidedHorizontally;
                case "hurt":
                    return damage > damageBefore;
                case "gone":
                    needsTracking(condition);
                    return hadTracked && tracked == null;
                case "screen":
                    return named(
                        condition.text,
                        mc.currentScreen == null ? null
                            : mc.currentScreen.getClass()
                                .getName());
                case "target":
                    Map<String, Object> target = target();
                    if (target == null || condition.text.equalsIgnoreCase("none"))
                        return target == null && condition.text.equalsIgnoreCase("none");
                    return named(condition.text, (String) target.get("block"))
                        || named(condition.text, (String) target.get("entity"))
                        || condition.text.equalsIgnoreCase((String) target.get("name"));
                case "distance":
                    needsTracking(condition);
                    // Dead is as close as it will ever get, the repeat round this says what then
                    return tracked == null || condition.compare(distance(player, tracked));
                case "x":
                    return condition.compare(player.posX);
                case "y":
                    return condition.compare(feet(player));
                case "z":
                    return condition.compare(player.posZ);
                case "health":
                    return condition.compare(player.getHealth());
                case "food":
                    return condition.compare(
                        player.getFoodStats()
                            .getFoodLevel());
                case "fall":
                    return condition.compare(player.fallDistance);
                default:
                    double dx = player.posX - player.prevPosX;
                    double dz = player.posZ - player.prevPosZ;
                    return condition.compare(Math.sqrt(dx * dx + dz * dz) * 20);
            }
        }

        private void needsTracking(Condition condition) {
            if (tracking == null)
                throw stopped("bad_args", condition.what + " is about the tracked entity, so track one first");
        }

        /** The whole name, or its last part: GuiChest for a class, stone for minecraft:stone. */
        private boolean named(String wanted, String name) {
            if (name == null) return wanted.equalsIgnoreCase("none");
            String lower = name.toLowerCase(Locale.ROOT);
            String want = wanted.toLowerCase(Locale.ROOT);
            return lower.equals(want) || lower.endsWith("." + want) || lower.endsWith(":" + want);
        }

        private void press(int code) {
            if (down.contains(code)) return;
            if (code == Keyboard.KEY_ESCAPE) {
                try {
                    keyboard.refuseBareEscape(code, map());
                } catch (CommandException e) {
                    throw stopped(e.code, "no screen is open, so Escape would open the pause menu and stop the game");
                }
            }
            countEvent();
            down.add(code);
            if (code < 0) {
                runtime.input.button(code + 100, true);
            } else {
                runtime.input.key(code, KeyboardCommands.keyChar(code), true);
                runtime.input.hold(code);
            }
        }

        private void countEvent() {
            if (++events > MAX_EVENTS_A_TICK) {
                throw stopped(
                    "too_fast",
                    "more than " + MAX_EVENTS_A_TICK + " presses and releases in one tick, put a wait between them");
            }
        }

        private void letGo(int code) {
            if (!kept.contains(code)) lift(code);
        }

        private void lift(int code) {
            if (!down.contains(code)) return;
            if (!finished) countEvent();
            down.remove(code);
            if (code < 0) {
                runtime.input.button(code + 100, false);
            } else {
                runtime.input.unhold(code);
                runtime.input.key(code, '\0', false);
            }
        }

        private void report(EntityClientPlayerMP player) {
            stepsDone++;
            if (done.size() >= MAX_REPORTED) return;
            Map<String, Object> out = map("step", step.text);
            out.put("tick", stepStart);
            out.put("ticks", tick - stepStart);
            out.put("at", spot(player));
            done.add(out);
        }

        private Map<String, Object> result(EntityClientPlayerMP player) {
            Map<String, Object> out = summary(player);
            cancel();
            out.put("screen", screenName());
            runtime.event("play", map("ticks", tick));
            return out;
        }

        private Map<String, Object> summary(EntityClientPlayerMP player) {
            Map<String, Object> out = map("ticks", tick);
            out.put("stepsDone", stepsDone);
            out.put("from", from);
            if (player != null) {
                out.put("to", spot(player));
                out.put("highestY", round(highest));
                out.put("onGround", player.onGround);
                out.put("health", (double) player.getHealth());
                out.put("damageTaken", (double) damage);
                out.put("target", target());
            }
            out.put("steps", done);
            if (done.size() < stepsDone) out.put("stepsLeftOut", stepsDone - done.size());
            if (traceEvery > 0) out.put("trace", trace);
            return out;
        }

        private CommandException stopped(String code, String why) {
            Map<String, Object> detail = summary(mc.thePlayer);
            String at = step == null ? "" : " at \"" + step.text + "\"";
            if (step != null) detail.put("step", step.text);
            cancel();
            return new CommandException(code, "stopped" + at + " after " + tick + " ticks: " + why, detail);
        }

        @Override
        public void cancel() {
            if (finished) return;
            finished = true;
            try {
                for (int code : new ArrayList<>(down)) {
                    try {
                        lift(code);
                    } catch (RuntimeException e) {
                        // The binding is let go all the same, and the other keys still have to come up
                    }
                }
                if (forcedFocus && mc.currentScreen == null) mc.inGameHasFocus = false;
            } finally {
                runtime.input.release(this);
            }
        }
    }

    /** Feet to feet, as posY is the player's eyes on a client. */
    private static double distance(EntityClientPlayerMP player, Entity entity) {
        double dx = entity.posX - player.posX;
        double dy = entity.boundingBox.minY - feet(player);
        double dz = entity.posZ - player.posZ;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static float clampPitch(float pitch) {
        return Math.max(-90, Math.min(90, pitch));
    }

    /** Yaw and pitch from the eye to a point. */
    private static float[] towards(EntityClientPlayerMP player, double x, double y, double z) {
        Vec3 eye = player.getPosition(1.0F);
        double dx = x - eye.xCoord;
        double dy = y - eye.yCoord;
        double dz = z - eye.zCoord;
        return new float[] { (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90),
            clampPitch((float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)))) };
    }

    /** posY is the eyes on a client. */
    private static double feet(EntityClientPlayerMP player) {
        return player.boundingBox.minY;
    }

    private static List<Double> spot(EntityClientPlayerMP player) {
        return Arrays.asList(round(player.posX), round(feet(player)), round(player.posZ));
    }

    private static double round(double value) {
        return Math.round(value * 1000) / 1000.0;
    }
}
