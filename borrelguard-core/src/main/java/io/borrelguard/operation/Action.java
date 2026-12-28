package io.borrelguard.operation;

/**
 * Work that uses a resource.
 *
 * @param <T> the type of the request
 * @param <R> the type of the result
 * @param <X> the checked exception that the work may throw. Java finds this type by itself
 */
@FunctionalInterface
public interface Action<T, R, X extends Exception> {

    R run(T request) throws X;
}
