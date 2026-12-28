package com.gtnewhorizons.marionettenh.client.video;

import java.nio.IntBuffer;

import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.shader.Framebuffer;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.ARBFramebufferObject;
import org.lwjgl.opengl.ContextCapabilities;
import org.lwjgl.opengl.EXTFramebufferBlit;
import org.lwjgl.opengl.EXTFramebufferObject;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL21;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GLContext;

import com.gtnewhorizons.marionettenh.network.CommandException;

/**
 * Copies finished frames off the graphics card without making the game wait. The card scales the frame into a small
 * buffer of our own and hands it over in the background, and it's picked up a few frames later. Everything bound along
 * the way is put back, and nothing is allocated per frame. Client thread only.
 */
final class FrameGrabber {

    /** Frames on their way at once. */
    private static final int SLOTS = 3;
    private static final int READ_FRAMEBUFFER = GL30.GL_READ_FRAMEBUFFER;
    private static final int DRAW_FRAMEBUFFER = GL30.GL_DRAW_FRAMEBUFFER;
    private static final int[] PACK = { GL11.GL_PACK_ALIGNMENT, GL11.GL_PACK_ROW_LENGTH, GL11.GL_PACK_SKIP_ROWS,
        GL11.GL_PACK_SKIP_PIXELS, GL11.GL_PACK_SWAP_BYTES };
    private static final int[] PACK_WANTED = { 4, 0, 0, 0, 0 };

    /** Takes a frame as it arrives. The buffer is only good during the call. */
    interface Sink {

        void frame(IntBuffer pixels, long nanos);
    }

    private enum Api {
        CORE,
        ARB,
        EXT
    }

    private final Api api;
    private final int width;
    private final int height;
    private final int framebuffer;
    private final int renderbuffer;
    private final int[] buffers = new int[SLOTS];
    private final boolean[] waiting = new boolean[SLOTS];
    private final long[] taken = new long[SLOTS];
    private final IntBuffer pixels;
    private final int[] packBefore = new int[PACK.length];
    private int next;

    FrameGrabber(int width, int height) {
        api = api();
        this.width = width;
        this.height = height;
        pixels = BufferUtils.createIntBuffer(width * height);
        int readBefore = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int drawBefore = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int renderbufferBefore = GL11.glGetInteger(GL30.GL_RENDERBUFFER_BINDING);
        int packBufferBefore = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        framebuffer = genFramebuffer();
        renderbuffer = genRenderbuffer();
        try {
            bindRenderbuffer(renderbuffer);
            storage();
            bindFramebuffer(DRAW_FRAMEBUFFER, framebuffer);
            attach();
            int status = status();
            if (status != GL30.GL_FRAMEBUFFER_COMPLETE)
                throw new CommandException("not_supported", "the graphics driver won't take a frame buffer: " + status);
            for (int i = 0; i < SLOTS; i++) {
                buffers[i] = GL15.glGenBuffers();
                GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffers[i]);
                GL15.glBufferData(GL21.GL_PIXEL_PACK_BUFFER, 4L * width * height, GL15.GL_STREAM_READ);
            }
        } catch (RuntimeException e) {
            delete();
            throw e;
        } finally {
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, packBufferBefore);
            bindFramebuffer(READ_FRAMEBUFFER, readBefore);
            bindFramebuffer(DRAW_FRAMEBUFFER, drawBefore);
            bindRenderbuffer(renderbufferBefore);
        }
    }

    private static Api api() {
        ContextCapabilities can = GLContext.getCapabilities();
        if (can.OpenGL21 || can.GL_ARB_pixel_buffer_object && can.OpenGL15) {
            if (can.OpenGL30) return Api.CORE;
            if (can.GL_ARB_framebuffer_object) return Api.ARB;
            // What macOS has in the old OpenGL 2.1 games get without a core profile
            if (can.GL_EXT_framebuffer_object && can.GL_EXT_framebuffer_blit) return Api.EXT;
        }
        throw new CommandException("not_supported", "recording needs OpenGL 2.1 with frame buffer objects");
    }

    /** Starts copying the frame that was just drawn, and hands over the oldest one if its place is needed. */
    void grab(Framebuffer from, int screenWidth, int screenHeight, long nanos, Sink sink) {
        boolean offscreen = OpenGlHelper.isFramebufferEnabled();
        int source = offscreen ? from.framebufferObject : 0;
        int sourceWidth = offscreen ? from.framebufferWidth : screenWidth;
        int sourceHeight = offscreen ? from.framebufferHeight : screenHeight;
        int readBefore = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        int drawBefore = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        int packBufferBefore = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
        packForUs();
        try {
            if (scissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
            if (waiting[next]) collect(next, sink);
            bindFramebuffer(READ_FRAMEBUFFER, source);
            bindFramebuffer(DRAW_FRAMEBUFFER, framebuffer);
            // Upside down on purpose, OpenGL's first row is the bottom one
            blit(sourceWidth, sourceHeight);
            bindFramebuffer(READ_FRAMEBUFFER, framebuffer);
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffers[next]);
            GL11.glReadPixels(0, 0, width, height, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, 0L);
            taken[next] = nanos;
            waiting[next] = true;
            next = (next + 1) % SLOTS;
        } finally {
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, packBufferBefore);
            packBack();
            bindFramebuffer(READ_FRAMEBUFFER, readBefore);
            bindFramebuffer(DRAW_FRAMEBUFFER, drawBefore);
            if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
        }
    }

    /** Hands over what's still on its way, oldest first. */
    void drain(Sink sink) {
        int packBufferBefore = GL11.glGetInteger(GL21.GL_PIXEL_PACK_BUFFER_BINDING);
        try {
            for (int i = 0; i < SLOTS; i++) {
                int slot = (next + i) % SLOTS;
                if (waiting[slot]) collect(slot, sink);
            }
        } finally {
            GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, packBufferBefore);
        }
    }

    private void collect(int slot, Sink sink) {
        waiting[slot] = false;
        GL15.glBindBuffer(GL21.GL_PIXEL_PACK_BUFFER, buffers[slot]);
        pixels.clear();
        GL15.glGetBufferSubData(GL21.GL_PIXEL_PACK_BUFFER, 0L, pixels);
        pixels.clear();
        sink.frame(pixels, taken[slot]);
    }

    private void packForUs() {
        for (int i = 0; i < PACK.length; i++) {
            packBefore[i] = GL11.glGetInteger(PACK[i]);
            if (packBefore[i] != PACK_WANTED[i]) GL11.glPixelStorei(PACK[i], PACK_WANTED[i]);
        }
    }

    private void packBack() {
        for (int i = 0; i < PACK.length; i++) {
            if (packBefore[i] != PACK_WANTED[i]) GL11.glPixelStorei(PACK[i], packBefore[i]);
        }
    }

    void delete() {
        for (int i = 0; i < SLOTS; i++) {
            if (buffers[i] != 0) GL15.glDeleteBuffers(buffers[i]);
            buffers[i] = 0;
            waiting[i] = false;
        }
        switch (api) {
            case CORE:
                GL30.glDeleteFramebuffers(framebuffer);
                GL30.glDeleteRenderbuffers(renderbuffer);
                break;
            case ARB:
                ARBFramebufferObject.glDeleteFramebuffers(framebuffer);
                ARBFramebufferObject.glDeleteRenderbuffers(renderbuffer);
                break;
            default:
                EXTFramebufferObject.glDeleteFramebuffersEXT(framebuffer);
                EXTFramebufferObject.glDeleteRenderbuffersEXT(renderbuffer);
        }
    }

    // The same few calls under three names. The constants are the same numbers in all of them.

    private int genFramebuffer() {
        switch (api) {
            case CORE:
                return GL30.glGenFramebuffers();
            case ARB:
                return ARBFramebufferObject.glGenFramebuffers();
            default:
                return EXTFramebufferObject.glGenFramebuffersEXT();
        }
    }

    private int genRenderbuffer() {
        switch (api) {
            case CORE:
                return GL30.glGenRenderbuffers();
            case ARB:
                return ARBFramebufferObject.glGenRenderbuffers();
            default:
                return EXTFramebufferObject.glGenRenderbuffersEXT();
        }
    }

    private void bindFramebuffer(int target, int id) {
        switch (api) {
            case CORE:
                GL30.glBindFramebuffer(target, id);
                break;
            case ARB:
                ARBFramebufferObject.glBindFramebuffer(target, id);
                break;
            default:
                EXTFramebufferObject.glBindFramebufferEXT(target, id);
        }
    }

    private void bindRenderbuffer(int id) {
        switch (api) {
            case CORE:
                GL30.glBindRenderbuffer(GL30.GL_RENDERBUFFER, id);
                break;
            case ARB:
                ARBFramebufferObject.glBindRenderbuffer(GL30.GL_RENDERBUFFER, id);
                break;
            default:
                EXTFramebufferObject.glBindRenderbufferEXT(GL30.GL_RENDERBUFFER, id);
        }
    }

    private void storage() {
        switch (api) {
            case CORE:
                GL30.glRenderbufferStorage(GL30.GL_RENDERBUFFER, GL11.GL_RGBA8, width, height);
                break;
            case ARB:
                ARBFramebufferObject.glRenderbufferStorage(GL30.GL_RENDERBUFFER, GL11.GL_RGBA8, width, height);
                break;
            default:
                EXTFramebufferObject.glRenderbufferStorageEXT(GL30.GL_RENDERBUFFER, GL11.GL_RGBA8, width, height);
        }
    }

    private void attach() {
        int target = DRAW_FRAMEBUFFER;
        int color = GL30.GL_COLOR_ATTACHMENT0;
        switch (api) {
            case CORE:
                GL30.glFramebufferRenderbuffer(target, color, GL30.GL_RENDERBUFFER, renderbuffer);
                break;
            case ARB:
                ARBFramebufferObject.glFramebufferRenderbuffer(target, color, GL30.GL_RENDERBUFFER, renderbuffer);
                break;
            default:
                EXTFramebufferObject.glFramebufferRenderbufferEXT(target, color, GL30.GL_RENDERBUFFER, renderbuffer);
        }
    }

    private int status() {
        switch (api) {
            case CORE:
                return GL30.glCheckFramebufferStatus(DRAW_FRAMEBUFFER);
            case ARB:
                return ARBFramebufferObject.glCheckFramebufferStatus(DRAW_FRAMEBUFFER);
            default:
                return EXTFramebufferObject.glCheckFramebufferStatusEXT(DRAW_FRAMEBUFFER);
        }
    }

    private void blit(int fromWidth, int fromHeight) {
        int color = GL11.GL_COLOR_BUFFER_BIT;
        int linear = GL11.GL_LINEAR;
        switch (api) {
            case CORE:
                GL30.glBlitFramebuffer(0, 0, fromWidth, fromHeight, 0, height, width, 0, color, linear);
                break;
            case ARB:
                ARBFramebufferObject.glBlitFramebuffer(0, 0, fromWidth, fromHeight, 0, height, width, 0, color, linear);
                break;
            default:
                EXTFramebufferBlit
                    .glBlitFramebufferEXT(0, 0, fromWidth, fromHeight, 0, height, width, 0, color, linear);
        }
    }
}
