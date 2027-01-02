package demo;
import java.util.List;
record Modern(List<String> names) { static Modern sample() { return new Modern(List.of("Java", "27")); } }
