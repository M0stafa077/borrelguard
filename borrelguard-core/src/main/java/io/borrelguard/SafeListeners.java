package io.borrelguard;

import io.borrelguard.exception.LimitExceededException;
import io.borrelguard.exception.StorageException;
import io.borrelguard.usage.Usage;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.List;
import java.util.function.Consumer;

final class SafeListeners implements LimitListener {

    private static final Logger LOG = System.getLogger(LimitListener.class.getName());

    private final List<LimitListener> listeners;

    SafeListeners(List<LimitListener> listeners) {
        this.listeners = List.copyOf(listeners);
    }

    @Override
    public void onAdmitted(String resource, String consumer, Usage estimate) {
        tellAll(listener -> listener.onAdmitted(resource, consumer, estimate));
    }

    @Override
    public void onMeasured(String resource, String consumer, Usage actual) {
        tellAll(listener -> listener.onMeasured(resource, consumer, actual));
    }

    @Override
    public void onRefused(LimitExceededException refusal) {
        tellAll(listener -> listener.onRefused(refusal));
    }

    @Override
    public void onStorageFailure(String resource, StorageException failure) {
        tellAll(listener -> listener.onStorageFailure(resource, failure));
    }

    private void tellAll(Consumer<LimitListener> message) {
        for (var listener : listeners) {
            try {
                message.accept(listener);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "A borrelguard listener failed", e);
            }
        }
    }
}
