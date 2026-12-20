package com.agentic.shortener.link;

public class LinkNotFoundException extends RuntimeException {

    public LinkNotFoundException(String code) {
        super("no link with code '" + code + "'");
    }
}
