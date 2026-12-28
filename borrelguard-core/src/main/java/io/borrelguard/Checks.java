package io.borrelguard;

final class Checks {

    private static final int MAX_CONSUMER_LENGTH = 200;
    private static final int MAX_REQUEST_KEY_LENGTH = 100;

    private Checks() {}

    static String consumer(Object consumer) {
        return text("consumer", consumer, MAX_CONSUMER_LENGTH);
    }

    static String requestKey(Object requestKey) {
        return text("request key", requestKey, MAX_REQUEST_KEY_LENGTH);
    }

    private static String text(String kind, Object value, int maxLength) {
        String text = value == null ? "" : value.toString();
        if (text.isBlank()) {
            throw new IllegalArgumentException("The " + kind + " is missing");
        }
        if (text.length() > maxLength) {
            throw new IllegalArgumentException(
                    "The " + kind + " is longer than " + maxLength + " characters: " + text.length());
        }
        if (!text.equals(text.strip()) || text.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException(
                    "The " + kind + " must not start or end with a space or contain control characters");
        }
        return text;
    }
}
