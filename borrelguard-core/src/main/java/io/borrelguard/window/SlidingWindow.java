package io.borrelguard.window;

import java.time.Duration;
import java.time.Instant;

record SlidingWindow(Duration length) implements Window {

    SlidingWindow {
        if (length.toMillis() < 1) {
            throw new IllegalArgumentException("A sliding window must last at least 1 millisecond");
        }
    }

    @Override
    public WindowSpan spanAt(String consumer, Instant now) {
        long size = length.toMillis();
        long elapsed = Math.floorMod(now.toEpochMilli(), size);
        Instant start = Instant.ofEpochMilli(now.toEpochMilli() - elapsed);
        double previousWeight = 1 - (double) elapsed / size;
        return WindowSpan.sliding(start, start.plusMillis(size), previousWeight);
    }
}
