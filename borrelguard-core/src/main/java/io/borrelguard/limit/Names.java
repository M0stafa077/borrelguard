package io.borrelguard.limit;

import java.util.regex.Pattern;

final class Names {

    private static final Pattern VALID = Pattern.compile("[A-Za-z0-9._-]{1,50}");

    private Names() {}

    static String check(String kind, String name) {
        if (name == null || !VALID.matcher(name).matches()) {
            throw new IllegalArgumentException("The name of a " + kind
                    + " must be 1 to 50 letters, digits, dots, dashes or underscores, but was: " + name);
        }
        return name;
    }
}
