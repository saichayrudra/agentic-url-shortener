package com.agentic.shortener.link;

/** The link existed but has expired or was deactivated, so it answers 410 rather than 404. */
public class LinkGoneException extends RuntimeException {

    public LinkGoneException(String code, String reason) {
        super("link '" + code + "' is " + reason);
    }
}
