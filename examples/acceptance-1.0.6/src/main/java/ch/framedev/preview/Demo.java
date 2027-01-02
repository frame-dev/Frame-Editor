package ch.framedev.preview;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public class Demo {
    static class Project {
        List<String> strings = new ArrayList<>();
        int data = 125;
    }

    public static void main(String[] args) throws IOException {
        var test = new Project();
        test.strings.addAll(List.of("Coding", "Gaming"));
        int total = sum(test.strings);
        System.out.println("Frame Editor preview: " + total);
        System.out.println(readSample());
    }

    public static int sum(List<String> values) {
        return values.stream().mapToInt(String::length).sum();
    }

    public static String readSample() throws IOException {
        return Files.readString(Path.of("sample.txt"));
    }

    // Codex exercise: write a comment here asking for a small multi-line
    // method that filters nonblank strings, then invoke suggestions explicitly.
}