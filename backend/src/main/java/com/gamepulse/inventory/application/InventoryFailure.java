package com.gamepulse.inventory.application;

public final class InventoryFailure extends RuntimeException {
    public enum Reason { INVALID_REQUEST, RESOURCE_NOT_FOUND, HOST_NOT_EMPTY, SELECTOR_ALREADY_EXISTS, MACHINE_ID_MISMATCH }

    private final Reason reason;

    public InventoryFailure(Reason reason) {
        super(reason.name());
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
