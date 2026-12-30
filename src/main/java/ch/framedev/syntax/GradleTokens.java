package ch.framedev.syntax;

import static org.fife.ui.rsyntaxtextarea.TokenTypes.*;

import java.util.Set;
import javax.swing.text.Segment;
import org.fife.ui.rsyntaxtextarea.Token;
import org.fife.ui.rsyntaxtextarea.modes.GroovyTokenMaker;
import org.fife.ui.rsyntaxtextarea.modes.KotlinTokenMaker;

/** Gradle DSL coloring layered over the real Groovy/Kotlin lexer (not line regexes). */
public final class GradleTokens {
    private GradleTokens() {}

    private static final Set<String> BLOCKS = Set.of(
            "plugins", "pluginManagement", "dependencyResolutionManagement", "repositories",
            "dependencies", "buildscript", "allprojects", "subprojects", "configurations",
            "sourceSets", "java", "kotlin", "android", "application", "publishing", "signing",
            "distribution", "distributions", "toolchain", "tasks", "testing", "testOptions",
            "compileOptions", "defaultConfig", "buildTypes", "productFlavors", "artifacts",
            "resolutionStrategy", "components", "versionCatalogs", "dependencyLocking");

    private static final Set<String> PROPERTIES = Set.of(
            "group", "version", "description", "mainClass", "mainClassName", "sourceCompatibility",
            "targetCompatibility", "languageVersion", "jvmTarget", "compileSdk", "minSdk",
            "targetSdk", "namespace", "applicationId", "archiveBaseName", "archiveVersion",
            "rootProject", "projectDir", "buildDir", "layout", "libs");

    private static final Set<String> CALLS = Set.of(
            "id", "alias", "apply", "implementation", "api", "compileOnly", "runtimeOnly",
            "annotationProcessor", "testImplementation", "testCompileOnly", "testRuntimeOnly",
            "testAnnotationProcessor", "kapt", "ksp", "classpath", "mavenCentral", "google",
            "gradlePluginPortal", "maven", "mavenLocal", "flatDir", "include", "includeBuild",
            "project", "files", "fileTree", "platform", "enforcedPlatform", "register", "named",
            "configureEach", "withType", "dependsOn", "finalizedBy", "mustRunAfter",
            "useJUnitPlatform", "from", "into", "exclude", "set", "get", "create");

    static Token refine(Token head) {
        for (Token token = head; token != null && token.isPaintable(); token = token.getNextToken()) {
            if (token.getType() != IDENTIFIER && token.getType() != FUNCTION) continue;
            String word = token.getLexeme();
            if (BLOCKS.contains(word)) token.setType(RESERVED_WORD_2);
            else if (PROPERTIES.contains(word)) token.setType(MARKUP_TAG_ATTRIBUTE);
            else if (CALLS.contains(word)) token.setType(FUNCTION);
            else if (word.equals(".")) token.setType(SEPARATOR);
            else {
                Token next = token.getNextToken();
                while (next != null && next.isWhitespace()) next = next.getNextToken();
                if (next != null && next.isSingleChar('(')) token.setType(FUNCTION);
            }
        }
        return head;
    }

    public static final class Groovy extends GroovyTokenMaker {
        @Override
        public Token getTokenList(Segment line, int state, int offset) {
            return refine(super.getTokenList(line, state, offset));
        }
    }

    public static final class Kotlin extends KotlinTokenMaker {
        @Override
        public Token getTokenList(Segment line, int state, int offset) {
            return refine(super.getTokenList(line, state, offset));
        }
    }
}
