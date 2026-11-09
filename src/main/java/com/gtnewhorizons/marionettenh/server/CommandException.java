package com.gtnewhorizons.marionettenh.server;

/** A command failed in a way the caller should be told about. The code is stable, the message is for reading. */
public class CommandException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public final String code;

    public CommandException(String code, String message) {
        super(message);
        this.code = code;
    }
}
