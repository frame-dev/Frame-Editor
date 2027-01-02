package ch.framedev.extensions;

import java.util.*;

/**
 * Immutable, declarative extension setting. IDs are local to an extension, values are not secrets.
 * @param <T> typed value or task result type
 */
public final class ExtensionSetting<T> {
    /** Supported non-secret typed setting kinds. */
    public enum Kind {
        /** Text value. */ STRING,
        /** Boolean true or false. */ BOOLEAN,
        /** Bounded integer value. */ INTEGER,
        /** Value selected from declared choices. */ CHOICE
    }
    /**
     * One permitted stored choice and human-readable label.
     * @param value stored or user-entered setting value
     * @param label human-readable display label
     */
    public record Choice(String value, String label) {
        /**
         * Creates a Choice with the documented component values.
         * @param value stored or user-entered setting value
         * @param label human-readable display label
         */
        public Choice {
            if (value == null || value.isEmpty() || value.length() > 256) throw new IllegalArgumentException("Invalid choice value");
            checkLabel(label);
        }
        /**
         * Render this choice using its display label.
         * @return the display label
         */
        @Override public String toString() { return label; }
    }
    private final String id, label;
    private final Kind kind;
    private final T defaultValue;
    private final int min, max;
    private final List<Choice> choices;

    private ExtensionSetting(String id, String label, Kind kind, T defaultValue, int min, int max, List<Choice> choices) {
        if (id == null || !id.matches("[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,79}") || id.contains(".."))
            throw new IllegalArgumentException("Invalid setting ID");
        checkLabel(label);
        this.id = id; this.label = label; this.kind = kind;
        this.defaultValue = Objects.requireNonNull(defaultValue); this.min = min; this.max = max;
        this.choices = List.copyOf(choices);
        if (min > max || this.choices.size() > 100 || this.choices.stream().map(Choice::value).distinct().count() != this.choices.size())
            throw new IllegalArgumentException("Invalid setting range or choices");
        parse(defaultValue.toString());
    }

    private static void checkLabel(String label) {
        if (label == null || label.isBlank() || label.length() > 160 || label.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid setting label");
    }
    /**
     * Declare a string preference with a validated default.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param label human-readable display label
     * @param defaultValue validated default setting value
     * @return validated string setting declaration
     */
    public static ExtensionSetting<String> string(String id, String label, String defaultValue) {
        return new ExtensionSetting<>(id,label,Kind.STRING,defaultValue,0,0,List.of());
    }
    /**
     * Declare a Boolean preference with a validated default.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param label human-readable display label
     * @param defaultValue validated default setting value
     * @return validated Boolean setting declaration
     */
    public static ExtensionSetting<Boolean> bool(String id, String label, boolean defaultValue) {
        return new ExtensionSetting<>(id,label,Kind.BOOLEAN,defaultValue,0,0,List.of());
    }
    /**
     * Declare an integer preference with an inclusive allowed range.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param label human-readable display label
     * @param defaultValue validated default setting value
     * @param min inclusive minimum integer value
     * @param max inclusive maximum integer value
     * @return validated integer setting declaration
     */
    public static ExtensionSetting<Integer> integer(String id, String label, int defaultValue, int min, int max) {
        return new ExtensionSetting<>(id,label,Kind.INTEGER,defaultValue,min,max,List.of());
    }
    /**
     * Declare a preference limited to the explicitly listed choices.
     * @param id stable owner-local identifier; must be valid for the contribution
     * @param label human-readable display label
     * @param defaultValue validated default setting value
     * @param choices allowed choice values and labels
     * @return validated choice setting declaration
     */
    public static ExtensionSetting<String> choice(String id, String label, String defaultValue, List<Choice> choices) {
        return new ExtensionSetting<>(id,label,Kind.CHOICE,defaultValue,0,0,choices);
    }
    /**
     * Read the stable extension-local setting identifier.
     * @return stable local setting ID
     */
    public String id() { return id; }
    /**
     * Read the user-facing setting label.
     * @return display label
     */
    public String label() { return label; }
    /**
     * Read the declared value kind.
     * @return declared value kind
     */
    public Kind kind() { return kind; }
    /**
     * Read the validated default value.
     * @return validated default value
     */
    public T defaultValue() { return defaultValue; }
    /**
     * Read the minimum integer value; meaningful only for INTEGER settings.
     * @return integer lower bound
     */
    public int min() { return min; }
    /**
     * Read the maximum integer value; meaningful only for INTEGER settings.
     * @return integer upper bound
     */
    public int max() { return max; }
    /**
     * Read the immutable allowed choices; empty for other setting kinds.
     * @return immutable allowed choices
     */
    public List<Choice> choices() { return choices; }

    /**
     * Validate a persistent or user-entered value without coercing invalid values.
     * @param value stored or user-entered text to validate
     * @return validated typed value
     */
    @SuppressWarnings("unchecked")
    public T parse(String value) {
        if (value == null || value.length() > 4096 || value.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException(label + ": invalid text");
        Object result = switch(kind) {
            case STRING -> value;
            case BOOLEAN -> {
                if (!value.equals("true") && !value.equals("false")) throw new IllegalArgumentException(label + ": expected true or false");
                yield Boolean.valueOf(value);
            }
            case INTEGER -> {
                int n;
                try { n = Integer.parseInt(value); } catch (NumberFormatException ex) { throw new IllegalArgumentException(label + ": expected an integer"); }
                if (n < min || n > max) throw new IllegalArgumentException(label + ": expected " + min + " to " + max);
                yield n;
            }
            case CHOICE -> {
                if (choices.stream().noneMatch(c -> c.value().equals(value))) throw new IllegalArgumentException(label + ": choose a listed option");
                yield value;
            }
        };
        return (T) result;
    }
}
