package ch.framedev.config;

import java.io.IOException;
import java.util.*;
import ch.framedev.editor.*;

public final class LanguagePacks {
    public record Pack(String id,String title,boolean core,List<String> command) {}
    public static final List<Pack> ALL=List.of(
        new Pack("java","Java",true,List.of("jdtls")),
        new Pack("yaml","YAML",true,List.of("yaml-language-server","--stdio")),
        new Pack("json","JSON",true,List.of("vscode-json-language-server","--stdio")),
        new Pack("python","Python",false,List.of("pyright-langserver","--stdio")),
        new Pack("javascript","JavaScript",false,List.of("typescript-language-server","--stdio")),
        new Pack("typescript","TypeScript",false,List.of("typescript-language-server","--stdio")),
        new Pack("html","HTML",false,List.of("vscode-html-language-server","--stdio")),
        new Pack("css","CSS",false,List.of("vscode-css-language-server","--stdio")),
        new Pack("php","PHP",false,List.of("intelephense","--stdio")),
        new Pack("toml","TOML",false,List.of("taplo","lsp","stdio")),
        new Pack("shellscript","Shell",false,List.of("bash-language-server","start")),
        new Pack("rust","Rust",false,List.of("rust-analyzer")),
        new Pack("go","Go",false,List.of("gopls")),
        new Pack("c","C",false,List.of("clangd")),
        new Pack("cpp","C++",false,List.of("clangd")));
    private LanguagePacks(){}
    public static String id(String lang){return switch(lang.toLowerCase(Locale.ROOT)){case "golang"->"go";case "unix"->"shellscript";case "cs"->"csharp";default->lang.toLowerCase(Locale.ROOT);};}
    public static Optional<Pack> forLanguage(String lang){return ALL.stream().filter(p->p.id().equals(id(lang))).findFirst();}
    public static boolean installed(List<String> cmd){
        if(cmd==null||cmd.isEmpty())return false;
        if(cmd.getFirst().equals("jdtls")&&(BundledJdt.available()||LanguageServers.findJdtHome().isPresent()))return true;
        try{Runners.executable(cmd.getFirst());return true;}catch(IOException|RuntimeException ex){return false;}
    }
}
