package io.borrelguard.window;

import java.time.Instant;

enum ForeverWindow implements Window {
    INSTANCE;

    private static final WindowSpan SPAN = WindowSpan.fixed(Instant.EPOCH, WindowSpan.FOREVER);

    @Override
    public WindowSpan spanAt(String consumer, Instant now) {
        return SPAN;
    }
}
