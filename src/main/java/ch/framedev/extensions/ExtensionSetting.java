package ch.framedev.extensions;

import java.util.*;

/** Immutable, declarative extension setting. IDs are local to an extension, values are not secrets. */
public final class ExtensionSetting<T> {
    public enum Kind { STRING, BOOLEAN, INTEGER, CHOICE }
    public record Choice(String value, String label) {
        public Choice {
            if (value == null || value.isEmpty() || value.length() > 256) throw new IllegalArgumentException("Invalid choice value");
            checkLabel(label);
        }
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
    public static ExtensionSetting<String> string(String id, String label, String defaultValue) {
        return new ExtensionSetting<>(id,label,Kind.STRING,defaultValue,0,0,List.of());
    }
    public static ExtensionSetting<Boolean> bool(String id, String label, boolean defaultValue) {
        return new ExtensionSetting<>(id,label,Kind.BOOLEAN,defaultValue,0,0,List.of());
    }
    public static ExtensionSetting<Integer> integer(String id, String label, int defaultValue, int min, int max) {
        return new ExtensionSetting<>(id,label,Kind.INTEGER,defaultValue,min,max,List.of());
    }
    public static ExtensionSetting<String> choice(String id, String label, String defaultValue, List<Choice> choices) {
        return new ExtensionSetting<>(id,label,Kind.CHOICE,defaultValue,0,0,choices);
    }
    public String id() { return id; }
    public String label() { return label; }
    public Kind kind() { return kind; }
    public T defaultValue() { return defaultValue; }
    public int min() { return min; }
    public int max() { return max; }
    public List<Choice> choices() { return choices; }

    /** Validate a persistent or user-entered value without coercing invalid values. */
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
