package io.github.testlens.selenium.network;

/**
 * Which body of an HTTP exchange is meant.
 *
 * @since 0.8.0
 */
public enum NetworkBodyDirection {
    /** The body the browser sent. */
    REQUEST,
    /** The body the server returned. */
    RESPONSE
}
