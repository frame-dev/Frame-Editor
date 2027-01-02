package ch.framedev.extensions;

/** Public API for trusted local Frame extensions (API version 1). */
public interface FrameExtension extends AutoCloseable {
    /**
     * Return the stable unique provider identity. Use a namespaced ID that matches manifest identity.
     * @return stable unique provider ID
     */
    String id();
    /**
     * Return a human-readable provider display name.
     * @return human-readable provider name
     */
    String name();
    /**
     * Report the public Java extension API version, independent of host capabilities.
     * @return supported API version, currently 1
     */
    default int apiVersion() { return 1; }
    /**
     * Register contributions when this trusted provider is activated on the EDT. Keep it short and throw on failure.
     * @param context host-provided activation-owned extension context
     * @throws Exception if activation, preparation, or callback execution cannot complete successfully
     */
    void activate(ExtensionContext context) throws Exception;
    /**
     * Release resources on unload, including partial activation cleanup. Be idempotent and do not block the EDT.
     * @throws Exception if activation, preparation, or callback execution cannot complete successfully
     */
    @Override default void close() throws Exception {}
}
