package io.borrelguard.storage.memory;

import io.borrelguard.storage.Storage;
import io.borrelguard.storage.StorageContract;

class MemoryStorageTest extends StorageContract {

    private final Storage storage = Storage.inMemory();

    @Override
    protected Storage storage() {
        return storage;
    }
}
