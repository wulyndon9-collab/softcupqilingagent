package com.cup.opsagent.auth;

public class InvalidActorClaimsException extends SecurityException {

    public InvalidActorClaimsException(String message) {
        super(message);
    }

    public InvalidActorClaimsException(String message, Throwable cause) {
        super(message, cause);
    }
}
