package mpo.dayon.common.utils;

import java.io.IOException;

public final class ValidationUtilities {
    public static final int MIN_VALUE = 1;
    // aligned with compression settings
    public static final int MAX_VALUE = 129_600;
    // aligned with capture settings (16k)
    public static final int MAX_WIDTH = 15360;
    public static final int MAX_HEIGHT = 8640;

    private ValidationUtilities() {
    }

    public static int requireRange(String name, int value) throws IOException {
        return requireRange(name, value, MIN_VALUE, MAX_VALUE);
    }

    public static int requireRange(String name, int value, int min, int max) throws IOException {
        if (value < min || value > max) {
            throw new IOException("Invalid " + name + " [" + value + "] - must be between " + min + " and " + max);
        }
        return value;
    }
}
