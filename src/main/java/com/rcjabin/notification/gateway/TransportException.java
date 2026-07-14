package com.rcjabin.notification.gateway;

public class TransportException extends RuntimeException {
    private final boolean outcomeUnknown;

    public TransportException(String message, boolean outcomeUnknown, Throwable cause) {
        super(message, cause);
        this.outcomeUnknown = outcomeUnknown;
    }

    public boolean isOutcomeUnknown() { return outcomeUnknown; }
}
