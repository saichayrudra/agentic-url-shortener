package com.agentic.shortener.link;

public class AliasConflictException extends RuntimeException {

    public AliasConflictException(String alias) {
        super("alias '" + alias + "' is already in use");
    }
}
