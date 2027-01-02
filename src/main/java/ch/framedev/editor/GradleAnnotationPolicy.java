package ch.framedev.editor;

import java.net.URI;
import java.nio.file.*;
import java.util.regex.Pattern;

/** Recognizes ordinary explicit Gradle annotationProcessor dependencies, without evaluating build scripts. */
final class GradleAnnotationPolicy {
    private GradleAnnotationPolicy(){}
    private static final Pattern DECLARATION=Pattern.compile("(?m)(?:^|[;{])\\s*annotationProcessor(?=\\s|\\()");
    static boolean enabled(String root){
        try{
            Path project=Path.of(URI.create(root)).toRealPath();
            for(String name:new String[]{"build.gradle","build.gradle.kts"}){
                Path file=project.resolve(name);
                if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.size(file)>1024*1024||!file.toRealPath().startsWith(project))continue;
                String text=Files.readString(file).replaceAll("(?s)/\\*.*?\\*/","").replaceAll("(?m)^\\s*//.*$","");
                if(DECLARATION.matcher(text).find()&&!text.contains("-proc:none"))return true;
            }
        }catch(Exception unavailable){return false;}
        return false;
    }
}
