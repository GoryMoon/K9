package com.tterrag.k9.commands.api;

import com.tterrag.k9.util.PassthroughException;

public class CommandException extends PassthroughException {

    public CommandException(String message) {
        super(message);
    }
    
    public CommandException(Throwable parent) {
        super(parent);
    }
    
    public CommandException(String message, Throwable parent) {
        super(message, parent);
    }
}
