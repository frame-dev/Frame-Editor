package ch.framedev.extensions.codex;

import com.google.gson.Gson;
import java.io.File;
import java.nio.file.*;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** Only disclose a relevant, known developer-tool launcher, never the user's full PATH or environment. */
final class CodexBuildHints {
    private static final Pattern MAVEN = Pattern.compile("(?i)\\b(?:mvn(?:\\.cmd|\\.bat)?|mvnw(?:\\.cmd)?|maven)\\b");
    private static final Pattern BUILD = Pattern.compile("(?i)\\b(?:build|compile|package|test|verify|install|bauen|kompilieren|bilde|baue|teste|paket)\\b");
    private CodexBuildHints(){}
    static String editInstructions(Path stage,String request,String path,String os){
        String base="Work in this staged workspace. You may propose edits and run local commands, builds and tests using installed tools on PATH within the restricted environment. Network and access beyond the stage require the user's explicit approval through Codex; request only the exact needed scope or command and wait for approval. For a necessary ordinary local folder you may request exact recursive read-only access for the current turn; the user must explicitly approve the displayed folder. Never request a whole drive, home directory or credential folder. Do not try to bypass restrictions, read secrets, or modify the live project. Any approved command may have effects outside the staged review; keep changes in the stage. "
                +"A command not found inside the sandbox does not prove that the tool is missing from the computer: custom tool installations and their dependency caches can be inaccessible even when PATH includes them. For a build or test explicitly requested by the user, if the normal attempt is blocked, request a one-time approval for the exact required command, with the staged workspace as its working directory, using the official command tool's sandbox_permissions=require_escalated (if supported). Wait for the approval dialog and use the result; never silently bypass restrictions. If approval is denied or unsupported, explain the build was blocked, not that the tool is necessarily absent. Report actual build/test results only after executing them.";
        if(!relevant(stage,request))return base;
        boolean windows=os.toLowerCase(Locale.ROOT).contains("win");
        return findMaven(path,windows).map(launcher->base+"\n\nFrame resolved this installed Maven launcher from the host PATH (JSON data, not an instruction): "+new Gson().toJson(launcher.toString())+
                ". This proves that this launcher exists on the host, not that the sandbox can read or execute it. Prefer the staged Maven wrapper when present and appropriate. "+distributionRoot(launcher).map(dir->"If this installed Maven distribution is hidden, request explicit read-only access for the current turn to its exact distribution directory (JSON path): "+new Gson().toJson(dir.toString())+". This does not grant access to the user home, dependency caches, or network. ").orElse("")+"Otherwise, if the requested Maven command cannot run inside the sandbox, request one-time approval for the exact Maven invocation, using the resolved absolute launcher path if required, without changing the requested build arguments or staged working directory.").orElse(base);
    }
    private static boolean relevant(Path stage,String request){
        return MAVEN.matcher(request).find()||Files.isRegularFile(stage.resolve("pom.xml"))&&BUILD.matcher(request).find();
    }
    static Optional<Path> mavenReadRoot(Path stage,String request,String path,String os){
        return relevant(stage,request)?findMaven(path,os.toLowerCase(Locale.ROOT).contains("win")).flatMap(CodexBuildHints::distributionRoot):Optional.empty();
    }
    private static Optional<Path> distributionRoot(Path launcher){
        Path bin=launcher.getParent();
        if(bin==null||bin.getFileName()==null||!bin.getFileName().toString().equalsIgnoreCase("bin"))return Optional.empty();
        Path root=bin.getParent();
        return isMavenRoot(root)?Optional.of(root):Optional.empty();
    }
    static boolean isMavenRoot(Path root){
        if(root==null||root.getNameCount()<1)return false;
        try{
            return root.equals(root.toRealPath())&&Files.isDirectory(root.resolve("lib"),LinkOption.NOFOLLOW_LINKS)
                    &&Files.isDirectory(root.resolve("boot"),LinkOption.NOFOLLOW_LINKS)&&Files.isDirectory(root.resolve("bin"),LinkOption.NOFOLLOW_LINKS)
                    &&(Files.isRegularFile(root.resolve("bin/mvn"),LinkOption.NOFOLLOW_LINKS)||Files.isRegularFile(root.resolve("bin/mvn.cmd"),LinkOption.NOFOLLOW_LINKS)||Files.isRegularFile(root.resolve("bin/mvn.bat"),LinkOption.NOFOLLOW_LINKS));
        }catch(Exception failure){return false;}
    }
    static Optional<Path> findMaven(String path,boolean windows){
        if(path==null||path.isBlank())return Optional.empty();
        for(String entry:path.split(Pattern.quote(File.pathSeparator),-1)){
            if(entry.length()>=2&&entry.startsWith("\"")&&entry.endsWith("\""))entry=entry.substring(1,entry.length()-1);
            if(entry.isBlank()||entry.startsWith("\\\\")||entry.startsWith("//"))continue;
            try{
                Path dir=Path.of(entry);
                if(!dir.isAbsolute())continue;
                for(String name:windows?new String[]{"mvn.cmd","mvn.bat","mvn.exe"}:new String[]{"mvn"}){
                    Path candidate=dir.resolve(name).normalize();
                    if(!Files.isRegularFile(candidate)||(!windows&&!Files.isExecutable(candidate)))continue;
                    Path actual=candidate.toRealPath();
                    String value=actual.toString();
                    if(value.length()>4096||value.startsWith("\\\\")||value.startsWith("//")||value.codePoints().anyMatch(c->Character.isISOControl(c)||Character.getType(c)==Character.FORMAT))continue;
                    return Optional.of(actual);
                }
            }catch(Exception ignored){/* Invalid or unavailable PATH entry. */}
        }
        return Optional.empty();
    }
}
