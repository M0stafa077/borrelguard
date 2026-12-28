package io.borrelguard.exception;

/** The parent of every exception that borrelguard defines. */
public abstract class BorrelguardException extends RuntimeException {

    protected BorrelguardException(String message, Throwable cause) {
        super(message, cause);
    }
}
