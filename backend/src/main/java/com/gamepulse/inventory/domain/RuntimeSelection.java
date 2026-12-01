package com.gamepulse.inventory.domain;

import java.util.regex.Pattern;

public record RuntimeSelection(Type type, String selector) {
    private static final Pattern DOCKER_NAME = Pattern.compile("^[a-zA-Z0-9][a-zA-Z0-9_.-]+$");
    private static final Pattern SYSTEMD_UNIT = Pattern.compile("[a-zA-Z0-9_.:-]+(@[a-zA-Z0-9_.:-]+)?\\.service");

    public enum Type { DOCKER, SYSTEMD }

    public RuntimeSelection {
        selector = selector == null ? "" : selector.strip();
        if (type == null || selector.length() > 255
                || !(type == Type.DOCKER ? DOCKER_NAME : SYSTEMD_UNIT).matcher(selector).matches()) {
            throw new InvalidSelector();
        }
    }

    public static final class InvalidSelector extends RuntimeException {
    }
}
