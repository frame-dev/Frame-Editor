package ch.framedev.extensions;

/** Public API for trusted local Frame extensions (API version 1). */
public interface FrameExtension extends AutoCloseable {
    String id();
    String name();
    default int apiVersion() { return 1; }
    void activate(ExtensionContext context) throws Exception;
    @Override default void close() throws Exception {}
}
