package ch.framedev.editor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class MavenAnnotationPolicyTest{
    @Test void recognizesGradleExplicitProcessorButNotComments(@TempDir Path root)throws Exception{
        Path build=root.resolve("build.gradle.kts");
        Files.writeString(build,"plugins { java }\n// annotationProcessor(\"unused\")\n");
        assertFalse(GradleAnnotationPolicy.enabled(root.toUri().toString()));
        Files.writeString(build,"plugins { java }\ndependencies { annotationProcessor(files(\"processor.jar\")) }");
        assertTrue(GradleAnnotationPolicy.enabled(root.toUri().toString()));
    }
    @Test void onlyExplicitProcessingInLocalMavenModulesEnablesAutomaticBuild(@TempDir Path root)throws Exception{
        Path pom=root.resolve("pom.xml");
        Files.writeString(pom,"<project><modelVersion>4.0.0</modelVersion></project>");
        assertFalse(MavenAnnotationPolicy.enabled(root.toUri().toString()));
        Files.writeString(pom,"<project><properties><maven.compiler.proc>none</maven.compiler.proc></properties><annotationProcessorPaths/></project>");
        assertFalse(MavenAnnotationPolicy.enabled(root.toUri().toString()));
        Path module=Files.createDirectory(root.resolve("child"));
        Files.writeString(module.resolve("pom.xml"),"<project><build><configuration><annotationProcessors><annotationProcessor>fixture.Local</annotationProcessor></annotationProcessors></configuration></build></project>");
        Files.writeString(pom,"<project><modules><module>child</module></modules></project>");
        assertTrue(MavenAnnotationPolicy.enabled(root.toUri().toString()));
        Files.writeString(pom,"<project><properties><m2e.apt.activation>disabled</m2e.apt.activation></properties><modules><module>child</module></modules></project>");
        assertFalse(MavenAnnotationPolicy.enabled(root.toUri().toString()));
        Files.writeString(pom,"<!DOCTYPE project SYSTEM 'https://example.invalid/forbidden'><project><annotationProcessorPaths/></project>");
        assertFalse(MavenAnnotationPolicy.enabled(root.toUri().toString()));
    }
}
