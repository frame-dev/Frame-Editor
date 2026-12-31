package ch.framedev.extensions;

import java.util.Objects;

/** Explicit rich content; plain text remains the default for ordinary notifications. */
public record NotificationContent(Format format,String source) {
    public enum Format { PLAIN, MARKDOWN, HTML }
    public NotificationContent {
        Objects.requireNonNull(format);source=Objects.requireNonNullElse(source,"");
    }
    public static NotificationContent plain(String text){return new NotificationContent(Format.PLAIN,text);}
    public static NotificationContent markdown(String markdown){return new NotificationContent(Format.MARKDOWN,markdown);}
    /** Local markup and supported text styles only. No executable or external resources. */
    public static NotificationContent html(String html){return new NotificationContent(Format.HTML,html);}
}