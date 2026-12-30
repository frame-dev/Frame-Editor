package ch.framedev.config;

import java.util.*;

public final class Completions {
    public record Vocabulary(
            Set<String> words, Map<String, String> snippets, Map<String, List<String>> members) {
        private Vocabulary() {
            this(new TreeSet<>(), new TreeMap<>(), new HashMap<>());
        }

        private void add(Yaml data) {
            if (data.data().containsKey("words"))
                words.addAll(List.of(data.str("words").split("\\s+")));
            if (data.data().containsKey("snippets")) {
                var group = data.group("snippets");
                for (String key : group.data().keySet()) snippets.put(key, group.str(key));
            }
            if (data.data().containsKey("members")) {
                var group = data.group("members");
                for (String key : group.data().keySet())
                    members.put(key, List.of(group.str(key).split("\\s+")));
            }
        }
    }

    private final Map<String, Vocabulary> languages = new HashMap<>();
    private static final Vocabulary EMPTY = new Vocabulary();

    public Completions(Yaml yaml) {
        var parents = Map.of("typescript", "javascript", "cpp", "c");
        for (var key : yaml.data().keySet()) {
            var vocabulary = new Vocabulary();
            var parent = parents.get(key);
            if (parent != null && yaml.data().containsKey(parent))
                vocabulary.add(yaml.group(parent));
            vocabulary.add(yaml.group(key));
            languages.put(key, vocabulary);
        }
    }

    public Vocabulary get(String language) {
        return languages.getOrDefault(language.toLowerCase(Locale.ROOT), EMPTY);
    }
}
