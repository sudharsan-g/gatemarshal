package com.gatemarshal.claude;

/** Claude gave no usable answer: the API failed, or the reply was cut off, refused or not valid JSON. */
public class ClaudeException extends RuntimeException {

    public ClaudeException(String message) {
        super(message);
    }

    public ClaudeException(String message, Throwable cause) {
        super(message, cause);
    }
}
