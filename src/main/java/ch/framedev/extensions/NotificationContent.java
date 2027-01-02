package ch.framedev.extensions;

import java.util.Objects;

/**
 * Explicit rich content; plain text remains the default for ordinary notifications.
 * @param format local notification rendering format
 * @param source local notification content source; null becomes empty text
 */
public record NotificationContent(Format format,String source) {
    /** Supported local rich-text notification formats; none grant executable content. */
    public enum Format {
        /** Literal plain text. */ PLAIN,
        /** Local Markdown content. */ MARKDOWN,
        /** Local restricted HTML content. */ HTML
    }
    /**
     * Creates a NotificationContent with the documented component values.
     * @param format local notification rendering format
     * @param source source text or source file according to the declared type
     */
    public NotificationContent {
        Objects.requireNonNull(format);source=Objects.requireNonNullElse(source,"");
    }
    /**
     * Create literal text notification content.
     * @param text literal or replacement text for this operation
     * @return literal plain text content
     */
    public static NotificationContent plain(String text){return new NotificationContent(Format.PLAIN,text);}
    /**
     * Create local Markdown notification content without loading external resources.
     * @param markdown local Markdown source
     * @return local Markdown content
     */
    public static NotificationContent markdown(String markdown){return new NotificationContent(Format.MARKDOWN,markdown);}
    /**
     * Local markup and supported text styles only. No executable or external resources.
     * @param html local HTML markup; no external resources or execution
     * @return local HTML content
     */
    public static NotificationContent html(String html){return new NotificationContent(Format.HTML,html);}
}