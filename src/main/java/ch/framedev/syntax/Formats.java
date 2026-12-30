package ch.framedev.syntax;

import org.fife.ui.rsyntaxtextarea.*;

import java.util.*;

public final class Formats {
    private static final Map<String, String> styles = new TreeMap<>();

    static {
        var factory = TokenMakerFactory.getDefaultInstance();
        if (factory instanceof AbstractTokenMakerFactory registry)
            registry.putMapping(SyntaxConstants.SYNTAX_STYLE_YAML, YamlTokens.class.getName());
        for (String type : factory.keySet()) styles.put(type.substring(5), type);
        for (String line :
                """
                actionscript as
                asm s
                asm6502 a65
                bbcode bb
                clojure clj cljs cljc edn
                cpp cc cxx hpp hh hxx
                c h
                cs csx
                csv tsv
                delphi pas dpr
                fortran f f90 f95 f03 for
                golang go
                groovy gradle gvy
                handlebars hbs
                html htm xhtml
                ini cfg env conf editorconfig gitconfig
                javascript js mjs cjs jsx
                json jsonl ndjson ipynb jsonc geojson
                jsp jspx
                kotlin kt kts
                latex tex sty
                lisp lsp el scm
                makefile mk gnumakefile
                markdown md mkd mdown
                nsis nsi nsh
                perl pl pm
                php phtml
                python py pyw pyi pyx
                ruby rb gemfile rakefile
                rust rs
                scala sc
                typescript ts tsx mts cts
                unix sh bash zsh bashrc zshrc profile fish
                vb vbs
                vhdl vhd
                bat cmd
                xml svg pom xsd xsl xslt fxml rss plist csproj fsproj vbproj props targets
                yaml yml yam yaml-tml
                """
                        .lines()
                        .toList()) {
            var parts = line.split(" ");
            for (int i = 1; i < parts.length; i++) styles.put(parts[i], "text/" + parts[0]);
        }
    }

    public static String extension(String fileName) {
        String name = fileName.toLowerCase(Locale.ROOT);
        if (name.equals("dockerfile") || name.startsWith("dockerfile.")) return "dockerfile";
        if (name.equals("cmakelists.txt")) return "cmake";
        if (Set.of(".eslintrc", ".prettierrc", ".babelrc", ".swcrc").contains(name)) return "json";
        if (name.equals(".env") || name.startsWith(".env.")) return "ini";
        if (name.equals("makefile") || name.equals("gnumakefile")) return "makefile";
        return name.substring(name.lastIndexOf('.') + 1);
    }

    public static String style(String ext) {
        return styles.get(ext.toLowerCase(Locale.ROOT));
    }

    public static Set<String> options(Map<String, Language> custom) {
        var options = new TreeSet<String>();
        for (String type : styles.values()) options.add(type.substring(5));
        options.addAll(custom.keySet());
        return options;
    }
}
