package com.gtnewhorizons.marionettenh.network;

import java.util.Map;

/** A command failed in a way the caller should be told about. The code is stable, the message is for reading. */
public class CommandException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public final String code;
    /** More fields for the reply's error object, or null. */
    public final transient Map<String, Object> detail;

    public CommandException(String code, String message) {
        this(code, message, null);
    }

    public CommandException(String code, String message, Map<String, Object> detail) {
        super(message);
        this.code = code;
        this.detail = detail;
    }
}
