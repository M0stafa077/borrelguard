package io.borrelguard.exception;

/** The storage could not do its work, for example because the database is down. */
public class StorageException extends BorrelguardException {

    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
