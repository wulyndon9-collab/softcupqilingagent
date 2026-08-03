package com.cup.opsagent.os;

public record CommandCapability(String name, String absolutePath, String version, boolean available) {
    public static CommandCapability unavailable(String name) {
        return new CommandCapability(name, "", "", false);
    }
}
