package ch.framedev.config;

import java.util.*;

public final class Completions {
    public enum SnippetFormat { LEGACY, PLACEHOLDERS, LITERAL }
    public record SnippetOptions(SnippetFormat format, boolean relativeIndent) {
        public static final SnippetOptions LEGACY = new SnippetOptions(SnippetFormat.LEGACY,false);
    }
    public record Vocabulary(
            Set<String> words, Map<String, String> snippets, Map<String, List<String>> members,
            Map<String,SnippetOptions> snippetOptions) {
        public Vocabulary(Set<String> words,Map<String,String> snippets,Map<String,List<String>> members){
            this(words,snippets,members,new HashMap<>());
        }
        private Vocabulary() {
            this(new TreeSet<>(), new TreeMap<>(), new HashMap<>(),new HashMap<>());
        }
        public SnippetOptions options(String name){return snippetOptions.getOrDefault(name,SnippetOptions.LEGACY);}

        private void add(Yaml data) {
            if (data.data().containsKey("words"))
                words.addAll(List.of(data.str("words").split("\\s+")));
            if (data.data().containsKey("snippets")) {
                var group = data.group("snippets");
                for (String key : group.data().keySet()) {
                    Object raw=group.data().get(key);
                    if(raw instanceof String body){
                        snippets.put(key,group.str(key));
                        snippetOptions.put(key,SnippetOptions.LEGACY);
                    }else if(raw instanceof Map<?,?>){
                        var definition=group.group(key);
                        if(!Set.of("body","format","indent").containsAll(definition.data().keySet()))
                            throw new IllegalArgumentException("Unknown snippet option for "+key);
                        String body=definition.str("body");
                        var format=definition.data().containsKey("format")
                                ?SnippetFormat.valueOf(definition.str("format").toUpperCase(Locale.ROOT)):SnippetFormat.LEGACY;
                        String indent=definition.data().containsKey("indent")?definition.str("indent"):"preserve";
                        if(!Set.of("preserve","relative").contains(indent))throw new IllegalArgumentException("Invalid snippet indent for "+key);
                        snippets.put(key,body);snippetOptions.put(key,new SnippetOptions(format,indent.equals("relative")));
                    }else throw new IllegalArgumentException("Expected snippet text or definition for "+key);
                    if(snippets.get(key).length()>65_536)throw new IllegalArgumentException("Snippet too large: "+key);
                }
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
