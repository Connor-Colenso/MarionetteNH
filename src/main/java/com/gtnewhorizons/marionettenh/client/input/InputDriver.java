package com.gtnewhorizons.marionettenh.client.input;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.lwjgl.input.Mouse;

import com.gtnewhorizons.marionettenh.common.Reflect;

/**
 * Feeds input in underneath LWJGL so the game's real input path runs: GuiScreen.handleInput, NEI's hooks, KeyBinding
 * and so on. Two backends, because Java 8 packs run LWJGL2 and Java 17+ packs run lwjgl3ify, which replaces the
 * internals of org.lwjgl.input.Mouse and Keyboard.
 *
 * Client thread only.
 */
public final class InputDriver {

    private interface Backend {

        String name();

        void setMouse(int rawX, int rawY) throws Exception;

        /** The mouse belongs to the real cursor again. */
        void clearMouse();

        /** When not pinned the event carries no position, for clicks in the world with the mouse grabbed. */
        void button(int button, boolean down, boolean pinned, int rawX, int rawY) throws Exception;

        void key(int key, char character, boolean down) throws Exception;

        void setKeyHeld(int key, boolean held) throws Exception;

        /** What Mouse.isButtonDown says. GuiSlot lists poll that instead of using click events. */
        void setButtonHeld(int button, boolean held) throws Exception;

        /** One notch of the wheel, up when positive, as an event and in getDWheel like a real wheel. */
        void wheel(int direction, boolean pinned, int rawX, int rawY) throws Exception;

        /** Starts or stops dropping input that didn't come from here. */
        void setLocked(boolean locked) throws Exception;

        /** Runs each tick and frame while locked, to wipe any real key or button state that got through. */
        void scrub() throws Exception;
    }

    private final Backend backend;
    private Object owner;
    private boolean pinned;
    private int pinX;
    private int pinY;
    private final Set<Integer> held = new HashSet<>();
    private final Set<Integer> heldButtons = new HashSet<>();
    private boolean locked;

    public InputDriver() {
        backend = createBackend();
    }

    private static Backend createBackend() {
        try {
            Class<?> mouse = Class.forName("org.lwjglx.input.Mouse", false, Mouse.class.getClassLoader());
            return new Lwjgl3ifyBackend(mouse);
        } catch (ClassNotFoundException e) {
            return new Lwjgl2Backend();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("lwjgl3ify input internals have changed", e);
        }
    }

    public String backendName() {
        return backend.name();
    }

    /**
     * Locks the real mouse and keyboard out. Their events get read and thrown away at LWJGL's level, while ours keep
     * going in underneath, so the game only ever sees Marionette.
     */
    public void setLocked(boolean value) {
        locked = value;
        try {
            backend.setLocked(value);
        } catch (Exception e) {
            throw new IllegalStateException("could not switch the input lock", e);
        }
        if (value) applyPins();
    }

    public boolean locked() {
        return locked;
    }

    /** Input is one physical mouse, so one command drives it at a time. */
    public boolean acquire(Object who) {
        if (owner == null || owner == who) {
            owner = who;
            return true;
        }
        return false;
    }

    public void release(Object who) {
        if (owner != who) return;
        owner = null;
        pinned = false;
        // Cleared before letting go, so one key the backend fails on can't leave the rest held down by every
        // applyPins from now on, a stuck shift say.
        List<Integer> keys = new ArrayList<>(held);
        List<Integer> buttons = new ArrayList<>(heldButtons);
        held.clear();
        heldButtons.clear();
        RuntimeException first = null;
        try {
            backend.clearMouse();
        } catch (RuntimeException e) {
            first = e;
        }
        // Still held here means the command ended early (cancelled, failed, its caller gone). The up event goes too,
        // since
        // KeyBinding only lets go on one: without it a killed key --key W walked on for good.
        for (int key : keys) {
            try {
                setHeld(key, false);
                key(key, '\0', false);
            } catch (RuntimeException e) {
                if (first == null) first = e;
            }
        }
        for (int button : buttons) {
            try {
                setButtonHeld(button, false);
                button(button, false);
            } catch (RuntimeException e) {
                if (first == null) first = e;
            }
        }
        if (first != null) throw first;
    }

    public void pin(int rawX, int rawY) {
        pinned = true;
        pinX = rawX;
        pinY = rawY;
        applyPins();
    }

    /** Called at the start of each client tick and frame, because LWJGL's poll overwrites the mouse every frame. */
    public void applyPins() {
        try {
            if (locked) {
                backend.scrub();
                // Catches anything that grabs the mouse without going through MouseHelper.
                if (Mouse.isGrabbed()) Mouse.setGrabbed(false);
            }
            if (pinned) backend.setMouse(pinX, pinY);
            for (int key : held) {
                backend.setKeyHeld(key, true);
            }
            for (int button : heldButtons) {
                backend.setButtonHeld(button, true);
            }
        } catch (Exception e) {
            throw new IllegalStateException("could not set input state", e);
        }
    }

    public void hold(int key) {
        held.add(key);
        setHeld(key, true);
    }

    /** Lets go of one key held with hold, before the command finishes. */
    public void unhold(int key) {
        if (!held.remove(key)) return;
        setHeld(key, false);
    }

    private void setHeld(int key, boolean value) {
        try {
            backend.setKeyHeld(key, value);
        } catch (Exception e) {
            throw new IllegalStateException("could not set key state", e);
        }
    }

    /** Keeps Mouse.isButtonDown true until releaseButton, the way a finger on the button would. */
    public void holdButton(int button) {
        heldButtons.add(button);
        setButtonHeld(button, true);
    }

    public void releaseButton(int button) {
        if (!heldButtons.remove(button)) return;
        setButtonHeld(button, false);
    }

    private void setButtonHeld(int button, boolean value) {
        try {
            backend.setButtonHeld(button, value);
        } catch (Exception e) {
            throw new IllegalStateException("could not set mouse button state", e);
        }
    }

    public void wheel(int direction) {
        try {
            backend.wheel(direction, pinned, pinX, pinY);
        } catch (Exception e) {
            throw new IllegalStateException("could not inject wheel event", e);
        }
    }

    public void button(int button, boolean down) {
        try {
            backend.button(button, down, pinned, pinX, pinY);
        } catch (Exception e) {
            throw new IllegalStateException("could not inject mouse event", e);
        } finally {
            if (!down) letGoOfBinding(button - 100);
        }
    }

    public void key(int key, char character, boolean down) {
        try {
            backend.key(key, character, down);
        } catch (Exception e) {
            throw new IllegalStateException("could not inject key event", e);
        } finally {
            if (!down) letGoOfBinding(key);
        }
    }

    /**
     * A key that went down in the world and comes up while a screen is open has its up event eaten by the screen, so
     * its KeyBinding stayed pressed: after a world --leave mid-hold, the player walked off on their own in the next
     * world. A real window clears every binding when a screen opens, but only while it has focus, which a driven game
     * often hasn't. Letting go of the binding here is what a real key-up ends up doing either way.
     */
    private static void letGoOfBinding(int code) {
        try {
            net.minecraft.client.settings.KeyBinding.setKeyBindState(code, false);
        } catch (RuntimeException e) {
            // no binding table yet, early in startup
        }
    }

    /** Appends one event to an LWJGL2 read buffer, which sits flipped between polls. */
    private interface EventWriter {

        void write(ByteBuffer buffer);
    }

    private static void append(ByteBuffer buffer, int eventSize, EventWriter writer) {
        if (buffer.capacity() - buffer.limit() < eventSize) {
            // What was read is only cleared away once a frame, and a slow frame can hold ten ticks of input
            buffer.compact();
            buffer.flip();
        }
        int position = buffer.position();
        int limit = buffer.limit();
        if (buffer.capacity() - limit < eventSize) {
            throw new IllegalStateException("LWJGL input buffer full");
        }
        buffer.limit(buffer.capacity());
        buffer.position(limit);
        writer.write(buffer);
        int end = buffer.position();
        buffer.limit(end);
        buffer.position(position);
    }

    private static final class Lwjgl2Backend implements Backend {

        private static final int MOUSE_EVENT_SIZE = 22;
        private static final int KEY_EVENT_SIZE = 18;

        private final Field x;
        private final Field y;
        private final Field mouseBuffer;
        private final Field keyBuffer;
        private final Field keyDown;
        private final Field implementation;
        private final Field buttons;
        private final Field dwheel;
        private final Field keyImplementation;
        private Object proxy;
        private volatile Object real;
        private volatile boolean locked;
        private final boolean[] heldKeys = new boolean[256];
        private ByteBuffer scratch;
        private volatile int heldMask;
        private volatile boolean pollPinned;
        private volatile int pollX;
        private volatile int pollY;

        Lwjgl2Backend() {
            implementation = Reflect.field(Mouse.class, "implementation");
            x = Reflect.field(Mouse.class, "x");
            y = Reflect.field(Mouse.class, "y");
            mouseBuffer = Reflect.field(Mouse.class, "readBuffer");
            keyBuffer = Reflect.field(org.lwjgl.input.Keyboard.class, "readBuffer");
            keyDown = Reflect.field(org.lwjgl.input.Keyboard.class, "keyDownBuffer");
            buttons = Reflect.field(Mouse.class, "buttons");
            dwheel = Reflect.field(Mouse.class, "dwheel");
            keyImplementation = Reflect.field(org.lwjgl.input.Keyboard.class, "implementation");
        }

        @Override
        public String name() {
            return "lwjgl2";
        }

        @Override
        public void setMouse(int rawX, int rawY) throws Exception {
            pollX = rawX;
            pollY = rawY;
            pollPinned = true;
            installPollProxy();
            x.setInt(null, rawX);
            y.setInt(null, rawY);
        }

        @Override
        public void clearMouse() {
            pollPinned = false;
        }

        /**
         * Setting Mouse.x only lasts until the next poll, and packs can poll in the middle of a frame (Angelica's
         * MainThreadPump does). Wrapping LWJGL's input implementation pins the position for every poll, whoever makes
         * it. The input lock filters at the same spot. Checked every time, since recreating the display (F11) puts
         * a fresh implementation back.
         */
        private void installPollProxy() throws Exception {
            if (proxy == null) {
                Class<?> type = implementation.getType();
                proxy = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, this::intercept);
            }
            Object current = implementation.get(null);
            if (current != proxy) {
                real = current;
                implementation.set(null, proxy);
            }
            // Keyboard only needs it for the lock. It holds the same object as Mouse.
            if (locked && keyImplementation.get(null) != proxy) keyImplementation.set(null, proxy);
        }

        private Object forward(Method method, Object[] args) throws Throwable {
            try {
                method.setAccessible(true);
                return method.invoke(real, args);
            } catch (InvocationTargetException e) {
                throw e.getCause();
            }
        }

        private Object intercept(Object self, Method method, Object[] args) throws Throwable {
            String name = method.getName();
            if (locked) {
                switch (name) {
                    case "readMouse":
                    case "readKeyboard":
                        // Real events, still read out so LWJGL's own queue doesn't fill up, then dropped. Ours were
                        // appended straight to the read buffer and stay in it.
                        ByteBuffer target = (ByteBuffer) args[0];
                        if (scratch == null || scratch.capacity() < target.capacity()) {
                            scratch = ByteBuffer.allocate(target.capacity());
                        }
                        scratch.clear();
                        forward(method, new Object[] { scratch });
                        return null;
                    case "setCursorPosition":
                        // Moves the real cursor, wherever the user has it.
                        return null;
                    default:
                        break;
                }
            }
            Object result = forward(method, args);
            if ("pollMouse".equals(name)) {
                IntBuffer coords = (IntBuffer) args[0];
                ByteBuffer state = (ByteBuffer) args[1];
                if (pollPinned && !Mouse.isGrabbed()) {
                    coords.put(0, pollX);
                    coords.put(1, pollY);
                } else if (locked) {
                    // Stays where it was, so the real cursor moving over the window neither hovers nor turns the camera
                    boolean grabbed = Mouse.isGrabbed();
                    coords.put(0, grabbed ? 0 : x.getInt(null));
                    coords.put(1, grabbed ? 0 : y.getInt(null));
                }
                if (locked) {
                    coords.put(2, 0);
                    for (int i = 0; i < state.limit(); i++) {
                        state.put(i, (byte) 0);
                    }
                }
                int mask = heldMask;
                for (int i = 0; mask != 0; i++, mask >>>= 1) {
                    if ((mask & 1) != 0) state.put(i, (byte) 1);
                }
            } else if (locked && "pollKeyboard".equals(name)) {
                wipeKeys((ByteBuffer) args[0]);
            }
            return result;
        }

        private void wipeKeys(ByteBuffer keys) {
            for (int i = 0; i < keys.limit(); i++) {
                keys.put(i, (byte) (i < heldKeys.length && heldKeys[i] ? 1 : 0));
            }
        }

        @Override
        public void setLocked(boolean value) throws Exception {
            locked = value;
            installPollProxy();
        }

        @Override
        public void scrub() throws Exception {
            installPollProxy();
            wipeKeys((ByteBuffer) keyDown.get(null));
            ByteBuffer state = (ByteBuffer) buttons.get(null);
            for (int i = 0; i < state.limit(); i++) {
                state.put(i, (byte) ((heldMask >>> i & 1) != 0 ? 1 : 0));
            }
        }

        @Override
        public void button(int button, boolean down, boolean pinned, int rawX, int rawY) throws Exception {
            // A grabbed mouse reads these as deltas and an ungrabbed one as a position, so leave it where it is.
            int eventX = pinned ? rawX : Mouse.isGrabbed() ? 0 : Mouse.getX();
            int eventY = pinned ? rawY : Mouse.isGrabbed() ? 0 : Mouse.getY();
            append((ByteBuffer) mouseBuffer.get(null), MOUSE_EVENT_SIZE, b -> {
                b.put((byte) button);
                b.put((byte) (down ? 1 : 0));
                b.putInt(eventX);
                b.putInt(eventY);
                b.putInt(0);
                b.putLong(System.nanoTime());
            });
        }

        @Override
        public void setButtonHeld(int button, boolean held) throws Exception {
            heldMask = held ? heldMask | (1 << button) : heldMask & ~(1 << button);
            installPollProxy();
            ((ByteBuffer) buttons.get(null)).put(button, (byte) (held ? 1 : 0));
        }

        @Override
        public void wheel(int direction, boolean pinned, int rawX, int rawY) throws Exception {
            // 120 a notch is what Windows hands LWJGL2, and the game only ever looks at the sign
            int delta = direction > 0 ? 120 : -120;
            int eventX = pinned ? rawX : Mouse.isGrabbed() ? 0 : Mouse.getX();
            int eventY = pinned ? rawY : Mouse.isGrabbed() ? 0 : Mouse.getY();
            append((ByteBuffer) mouseBuffer.get(null), MOUSE_EVENT_SIZE, b -> {
                b.put((byte) -1);
                b.put((byte) 0);
                b.putInt(eventX);
                b.putInt(eventY);
                b.putInt(delta);
                b.putLong(System.nanoTime());
            });
            dwheel.setInt(null, dwheel.getInt(null) + delta);
        }

        @Override
        public void key(int key, char character, boolean down) throws Exception {
            append((ByteBuffer) keyBuffer.get(null), KEY_EVENT_SIZE, b -> {
                b.putInt(key);
                b.put((byte) (down ? 1 : 0));
                b.putInt(character);
                b.putLong(System.nanoTime());
                b.put((byte) 0);
            });
        }

        @Override
        public void setKeyHeld(int key, boolean held) throws Exception {
            if (key >= 0 && key < heldKeys.length) heldKeys[key] = held;
            ((ByteBuffer) keyDown.get(null)).put(key, (byte) (held ? 1 : 0));
        }
    }

    private static final class Lwjgl3ifyBackend implements Backend {

        private final Field x;
        private final Field y;
        private final Field latestX;
        private final Field latestY;
        private final Method addButton;
        private final Method addKey;
        private final Constructor<?> keyEvent;
        private final Object press;
        private final Object release;
        private final Field keyArray;
        private final Method toScancode;
        private final Field buttonFlags;
        private final Method toSdlButton;
        private final Method addWheel;
        private final Class<?> config;
        private final ClassLoader loader;
        private int heldBits;
        private boolean locked;
        private ByteBuffer realKeys;
        private ByteBuffer lockedKeys;
        /** lwjgl3ify's text input, which text fields, signs and books read. Null in a version without it. */
        private Method onTextInput;
        private Constructor<?> textEvent;

        Lwjgl3ifyBackend(Class<?> mouse) throws ReflectiveOperationException {
            loader = mouse.getClassLoader();
            x = Reflect.field(mouse, "x");
            y = Reflect.field(mouse, "y");
            latestX = Reflect.field(mouse, "latestX");
            latestY = Reflect.field(mouse, "latestY");
            addButton = mouse.getMethod("addButtonEvent", int.class, boolean.class);
            Class<?> keyboard = Class.forName("org.lwjglx.input.Keyboard", false, loader);
            Class<?> event = Class.forName("org.lwjglx.input.Keyboard$KeyEvent", false, loader);
            Class<?> state = Class.forName("org.lwjglx.input.Keyboard$KeyState", false, loader);
            addKey = keyboard.getMethod("addRawKeyEvent", event);
            try {
                // What SDL's text input goes through, to text fields, signs and books alike
                Class<?> text = Class.forName("me.eigenraven.lwjgl3ify.api.InputEvents$TextEvent", false, loader);
                onTextInput = Class.forName("me.eigenraven.lwjgl3ify.api.InputEvents", false, loader)
                    .getMethod("injectTextEvent", text);
                textEvent = text.getConstructor(String.class);
            } catch (ReflectiveOperationException | LinkageError e) {
                onTextInput = null;
            }
            keyEvent = event.getConstructor(int.class, int.class, int.class, state, long.class);
            press = enumConstant(state, "PRESS");
            release = enumConstant(state, "RELEASE");
            keyArray = Reflect.field(keyboard, "sdlKeyPressedArray");
            toScancode = Class.forName("org.lwjglx.input.KeyCodes", false, loader)
                .getMethod("lwjglToSdlScancode", int.class);
            buttonFlags = Reflect.field(mouse, "sdlMouseButtonFlags");
            toSdlButton = mouse.getMethod("lwjglToSdlMouseButton", int.class);
            addWheel = mouse.getMethod("addWheelEvent", double.class);
            Class<?> found;
            try {
                found = Class.forName("me.eigenraven.lwjgl3ify.core.Config", false, loader);
            } catch (ClassNotFoundException e) {
                found = null;
            }
            config = found;
        }

        private Object configValue(String name) {
            if (config == null) return null;
            try {
                return Reflect.field(config, name)
                    .get(null);
            } catch (ReflectiveOperationException | RuntimeException e) {
                return null;
            }
        }

        private static Object enumConstant(Class<?> type, String name) {
            for (Object constant : type.getEnumConstants()) {
                if (((Enum<?>) constant).name()
                    .equals(name)) return constant;
            }
            throw new IllegalStateException("no enum constant " + name + " on " + type);
        }

        @Override
        public String name() {
            return "lwjgl3ify";
        }

        @Override
        public void setMouse(int rawX, int rawY) throws Exception {
            x.setInt(null, rawX);
            y.setInt(null, rawY);
            latestX.setInt(null, rawX);
            latestY.setInt(null, rawY);
        }

        @Override
        public void clearMouse() {
            // Mouse.poll copies latestX, so the next real SDL motion event takes over by itself.
        }

        @Override
        public void button(int button, boolean down, boolean pinned, int rawX, int rawY) throws Exception {
            // addButtonEvent stamps the event with latestX and latestY, so those have to be right first.
            if (pinned) setMouse(rawX, rawY);
            addButton.invoke(null, button, down);
        }

        @Override
        public void setButtonHeld(int button, boolean held) throws Exception {
            // lwjgl3ify overwrites this from SDL every time it pumps events, which is why applyPins keeps setting it
            int bit = 1 << (((Number) toSdlButton.invoke(null, button)).intValue() - 1);
            heldBits = held ? heldBits | bit : heldBits & ~bit;
            int flags = buttonFlags.getInt(null);
            buttonFlags.setInt(null, held ? flags | bit : flags & ~bit);
        }

        @Override
        public void wheel(int direction, boolean pinned, int rawX, int rawY) throws Exception {
            if (pinned) setMouse(rawX, rawY);
            // addWheelEvent applies the player's invert and speed settings, so undo them to get exactly one notch
            double delta = direction > 0 ? 1 : -1;
            if (Boolean.TRUE.equals(configValue("INPUT_INVERT_WHEEL"))) delta = -delta;
            Object speed = configValue("INPUT_SCROLL_SPEED");
            if (speed instanceof Number && ((Number) speed).doubleValue() > 0) {
                delta /= ((Number) speed).doubleValue();
            }
            addWheel.invoke(null, delta);
        }

        /**
         * Real input reaches lwjgl3ify as SDL events, and ours never goes through SDL, so switching those event types
         * off in SDL drops exactly the real ones. SDL still tracks key state for them, so isKeyDown gets a blank
         * array of our own while locked.
         */
        @Override
        public void setLocked(boolean value) throws Exception {
            Class<?> events = Class.forName("org.lwjgl.sdl.SDLEvents", true, loader);
            Method setEnabled = events.getMethod("SDL_SetEventEnabled", int.class, boolean.class);
            for (String type : new String[] { "SDL_EVENT_KEY_DOWN", "SDL_EVENT_KEY_UP", "SDL_EVENT_TEXT_EDITING",
                "SDL_EVENT_TEXT_INPUT", "SDL_EVENT_MOUSE_MOTION", "SDL_EVENT_MOUSE_BUTTON_DOWN",
                "SDL_EVENT_MOUSE_BUTTON_UP", "SDL_EVENT_MOUSE_WHEEL" }) {
                setEnabled.invoke(
                    null,
                    events.getField(type)
                        .getInt(null),
                    !value);
            }
            locked = value;
            if (value) {
                scrub();
            } else if (lockedKeys != null && keyArray.get(null) == lockedKeys) {
                keyArray.set(null, realKeys);
            }
        }

        @Override
        public void scrub() throws Exception {
            if (!locked) return;
            Object current = keyArray.get(null);
            // A new window brings a new SDL array, so swap again when it isn't ours.
            if (current != null && current != lockedKeys) {
                realKeys = (ByteBuffer) current;
                lockedKeys = ByteBuffer.allocateDirect(realKeys.limit());
                keyArray.set(null, lockedKeys);
            }
            // lwjgl3ify copies SDL's real button state in after every pump.
            buttonFlags.setInt(null, heldBits);
        }

        @Override
        public void key(int key, char character, boolean down) throws Exception {
            // lwjgl3ify stops a text field, sign or book writing the character of a key event, and writes what SDL's
            // text input sends instead, which ours never goes through: type into chat or a sign left it empty. So
            // the character goes in as text input first, and the key event follows it as a real keystroke's would.
            if (down && character != '\0'
                && onTextInput != null
                && net.minecraft.util.ChatAllowedCharacters.isAllowedCharacter(character)) {
                onTextInput.invoke(null, textEvent.newInstance(String.valueOf(character)));
            }
            addKey.invoke(
                null,
                keyEvent.newInstance(key, key, (int) character, down ? press : release, System.nanoTime()));
        }

        @Override
        public void setKeyHeld(int key, boolean held) throws Exception {
            ByteBuffer array = (ByteBuffer) keyArray.get(null);
            int scancode = (Integer) toScancode.invoke(null, key);
            if (array != null && scancode > 0 && scancode < array.limit()) {
                array.put(scancode, (byte) (held ? 1 : 0));
            }
        }
    }
}
