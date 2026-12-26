package com.gatemarshal.claude;

/** Claude Code is not signed in (or its sign-in expired). Retrying does not help; someone has to run /login. */
public class ClaudeSignInException extends ClaudeException {

    public ClaudeSignInException(String message) {
        super(message);
    }
}
