package com.cup.opsagent.executor.restricted;

final class CapabilityUnavailableException extends RuntimeException {
    CapabilityUnavailableException(String message) {
        super(message);
    }
}
