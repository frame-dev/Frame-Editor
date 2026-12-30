package ch.framedev.editor;

import ch.framedev.config.Platform;
import ch.framedev.config.Runners;
import ch.framedev.config.Yaml;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public final class SourceFormatter {
    private SourceFormatter() {}

    private static final Map<String, String> parsers =
            Map.of(
                    "JAVASCRIPT",
                    "babel",
                    "TYPESCRIPT",
                    "typescript",
                    "JSON",
                    "json",
                    "HTML",
                    "html",
                    "CSS",
                    "css",
                    "MARKDOWN",
                    "markdown",
                    "YAML",
                    "yaml",
                    "XML",
                    "xml");

    public static String format(String language, String source, int width) throws Exception {
        language = language.toUpperCase(Locale.ROOT);
        if (language.equals("JSON")) return jsonFormat(source,width);
        if (language.equals("YAML")) return yamlFormat(source, width);
        if (language.equals("XML")) {
            try { return xmlFormat(source,width); }
            catch(StackOverflowError deep) { throw new IOException("XML nesting is too deep to format safely",deep); }
        }
        if (language.equals("JAVA")) {
            try (var resource =
                    SourceFormatter.class.getResourceAsStream("/tools/java-format.jar")) {
                if (resource == null) {
                    Path cached =
                            Path.of(
                                    System.getProperty("user.home"),
                                    ".m2",
                                    "repository",
                                    "com",
                                    "google",
                                    "googlejavaformat",
                                    "google-java-format",
                                    "1.28.0",
                                    "google-java-format-1.28.0-all-deps.jar");
                    if (!Files.isRegularFile(cached)) return null;
                    return javaFormat(cached, source);
                }
                Path jar = Files.createTempFile("frame-java-format-", ".jar");
                try {
                    Files.copy(resource, jar, StandardCopyOption.REPLACE_EXISTING);
                    return javaFormat(jar, source);
                } finally {
                    Files.deleteIfExists(jar);
                }
            }
        }
        if (language.equalsIgnoreCase("toml")) {
            Path tool = Yaml.HOME.resolveSibling("tools/taplo/bin/taplo");
            if (!Files.isExecutable(tool)) tool = Runners.executable("taplo");
            return run(List.of(tool.toString(), "format", "--no-auto-config", "-"), source);
        }
        if (language.equals("PYTHON")) return pythonFormat(source, false);
        var parser = parsers.get(language);
        if (parser == null) return null;
        var command =
                new ArrayList<>(
                        List.of(
                                Runners.executable("prettier").toString(),
                                "--no-config",
                                "--no-editorconfig",
                                "--parser",
                                parser,
                                "--tab-width",
                                Integer.toString(width)));
        if (parser.equals("xml")) {
            var plugin = Runners.NODE_BIN.resolveSibling("@prettier/plugin-xml/src/plugin.js");
            if (!Files.isRegularFile(plugin)) return null;
            command.addAll(List.of("--plugin", plugin.toString()));
        }
        return run(command, source);
    }


    /** Strict JSON token streaming: no lenient syntax or duplicate-key collapse. */
    static String jsonFormat(String source, int width) throws IOException {
        try (var reader = new com.google.gson.stream.JsonReader(new StringReader(source))) {
            reader.setStrictness(com.google.gson.Strictness.STRICT);
            var output = new StringWriter();
            try (var writer = new com.google.gson.stream.JsonWriter(output)) {
                writer.setStrictness(com.google.gson.Strictness.STRICT);
                writer.setIndent(" ".repeat(Math.clamp(width,1,16)));
                writer.setHtmlSafe(false);
                writer.setSerializeNulls(true);
                jsonValue(reader,writer,0);
                if(reader.peek()!=com.google.gson.stream.JsonToken.END_DOCUMENT)
                    throw new IOException("Unexpected content after JSON document at "+reader.getPath());
            }
            return output + "\n";
        } catch (IllegalStateException ex) {
            throw new IOException("Invalid JSON: "+ex.getMessage(),ex);
        }
    }

    private static void jsonValue(com.google.gson.stream.JsonReader in, com.google.gson.stream.JsonWriter out,
                                  int depth) throws IOException {
        if(depth>256)throw new IOException("JSON nesting exceeds 256 levels at "+in.getPath());
        switch (in.peek()) {
            case BEGIN_OBJECT -> {
                in.beginObject();out.beginObject();
                var names=new HashSet<String>();
                while(in.hasNext()) {
                    String name=in.nextName();
                    if(!names.add(name))throw new IOException("Duplicate JSON property '"+name+"' at "+in.getPath());
                    out.name(name);
                    jsonValue(in,out,depth+1);
                }
                in.endObject();out.endObject();
            }
            case BEGIN_ARRAY -> {
                in.beginArray();out.beginArray();
                while(in.hasNext())jsonValue(in,out,depth+1);
                in.endArray();out.endArray();
            }
            case STRING -> out.value(in.nextString());
            // Keep the original lexical representation, including exponent and large precision.
            case NUMBER -> out.jsonValue(in.nextString());
            case BOOLEAN -> out.value(in.nextBoolean());
            case NULL -> {in.nextNull();out.nullValue();}
            default -> throw new IOException("Expected JSON value at "+in.getPath());
        }
    }

    // Compare YAML's composed node graph instead of constructing Java objects;
    // custom tags, quoted scalars, mapping order and alias sharing stay intact.
    private static boolean sameYaml(org.snakeyaml.engine.v2.nodes.Node before,
                                   org.snakeyaml.engine.v2.nodes.Node after,
                                   Map<org.snakeyaml.engine.v2.nodes.Node,org.snakeyaml.engine.v2.nodes.Node> seen,
                                   Set<org.snakeyaml.engine.v2.nodes.Node> targets) {
        if (before instanceof org.snakeyaml.engine.v2.nodes.AnchorNode alias) before=alias.getRealNode();
        if (after instanceof org.snakeyaml.engine.v2.nodes.AnchorNode alias) after=alias.getRealNode();
        if(seen.containsKey(before))return seen.get(before)==after;
        if(!targets.add(after))return false;
        seen.put(before,after);
        if(!before.getTag().equals(after.getTag()) || before.getNodeType()!=after.getNodeType()
                || !before.getAnchor().equals(after.getAnchor())) return false;
        if(before instanceof org.snakeyaml.engine.v2.nodes.ScalarNode a && after instanceof org.snakeyaml.engine.v2.nodes.ScalarNode b)
            return a.getValue().equals(b.getValue()) && (a.isPlain() || a.getScalarStyle()==b.getScalarStyle());
        if(before instanceof org.snakeyaml.engine.v2.nodes.SequenceNode a && after instanceof org.snakeyaml.engine.v2.nodes.SequenceNode b) {
            if(a.getValue().size()!=b.getValue().size())return false;
            for(int i=0;i<a.getValue().size();i++)
                if(!sameYaml(a.getValue().get(i),b.getValue().get(i),seen,targets))return false;
            return true;
        }
        if(before instanceof org.snakeyaml.engine.v2.nodes.MappingNode a && after instanceof org.snakeyaml.engine.v2.nodes.MappingNode b) {
            if(a.getValue().size()!=b.getValue().size())return false;
            for(int i=0;i<a.getValue().size();i++) {
                var x=a.getValue().get(i);var y=b.getValue().get(i);
                if(!sameYaml(x.getKeyNode(),y.getKeyNode(),seen,targets)
                        || !sameYaml(x.getValueNode(),y.getValueNode(),seen,targets))return false;
            }
            return true;
        }
        return false;
    }


    static String yamlFormat(String source, int width) throws IOException {
        try {
            var load = org.snakeyaml.engine.v2.api.LoadSettings.builder().setParseComments(true).build();
            var defaults = new org.snakeyaml.engine.v2.serializer.NumberAnchorGenerator(0);
            var dump = org.snakeyaml.engine.v2.api.DumpSettings.builder().setDumpComments(true)
                    .setAnchorGenerator(node -> node.getAnchor().orElseGet(() -> defaults.nextAnchor(node)))
                    .setIndent(Math.clamp(width,2,9)).build();
            var nodes = new ArrayList<org.snakeyaml.engine.v2.nodes.Node>();
            new org.snakeyaml.engine.v2.api.lowlevel.Compose(load).composeAllFromString(source).forEach(nodes::add);
            if (nodes.isEmpty()) return source;
            var events = new org.snakeyaml.engine.v2.api.lowlevel.Serialize(dump).serializeAll(nodes);
            String result = new org.snakeyaml.engine.v2.api.lowlevel.Present(dump).emitToString(events.iterator());
            var after = new ArrayList<org.snakeyaml.engine.v2.nodes.Node>();
            new org.snakeyaml.engine.v2.api.lowlevel.Compose(load).composeAllFromString(result).forEach(after::add);
            if(width==1){
                // SnakeYAML accepts 1 but normalizes it to 2 in the emitter. Reindent
                // its normalized structural lines, retaining block-scalar payload
                // indentation, and let the same semantic comparison reject any drift.
                result=oneSpaceYaml(result,after);
                after.clear();
                new org.snakeyaml.engine.v2.api.lowlevel.Compose(load).composeAllFromString(result).forEach(after::add);
            }
            if(nodes.size()!=after.size())throw new IOException("YAML document count would change; original preserved");
            for(int i=0;i<nodes.size();i++)
                if(!sameYaml(nodes.get(i),after.get(i),new IdentityHashMap<>(),
                        Collections.newSetFromMap(new IdentityHashMap<>())))
                    throw new IOException("YAML formatter would change values, tags, aliases or quoted/block scalars; original preserved");
            return result;
        } catch (RuntimeException ex) {
            throw new IOException("Invalid or unsupported YAML: "+ex.getMessage(),ex);
        } catch (StackOverflowError deep) {
            throw new IOException("YAML nesting is too deep to format safely",deep);
        }
    }

    private static int leadingSpaces(String line) {
        int count=0; while(count<line.length()&&line.charAt(count)==' ')count++;
        return count;
    }

    private static String oneSpaceYaml(String result,List<org.snakeyaml.engine.v2.nodes.Node> nodes) {
        String[] lines=result.split("\n",-1);
        int[] remove=new int[lines.length];
        for(int i=0;i<lines.length;i++)remove[i]=leadingSpaces(lines[i])/2;
        var seen=Collections.newSetFromMap(new IdentityHashMap<org.snakeyaml.engine.v2.nodes.Node,Boolean>());
        for(var node:nodes)preserveBlockIndent(node,lines,remove,seen);
        for(int i=0;i<lines.length;i++)lines[i]=lines[i].substring(Math.min(remove[i],leadingSpaces(lines[i])));
        return String.join("\n",lines);
    }

    private static void preserveBlockIndent(org.snakeyaml.engine.v2.nodes.Node node,String[] lines,int[] remove,
                                             Set<org.snakeyaml.engine.v2.nodes.Node> seen) {
        if(node instanceof org.snakeyaml.engine.v2.nodes.AnchorNode alias)node=alias.getRealNode();
        if(!seen.add(node))return;
        if(node instanceof org.snakeyaml.engine.v2.nodes.MappingNode map){
            for(var entry:map.getValue()){preserveBlockIndent(entry.getKeyNode(),lines,remove,seen);preserveBlockIndent(entry.getValueNode(),lines,remove,seen);}
        }else if(node instanceof org.snakeyaml.engine.v2.nodes.SequenceNode list){
            for(var entry:list.getValue()){
                // A compact "- key:" item has a two-column indicator. Its
                // continuation keys must stay aligned, even with a one-space
                // structural indent. Account for the indicator before recursion.
                if((entry instanceof org.snakeyaml.engine.v2.nodes.MappingNode
                        ||entry instanceof org.snakeyaml.engine.v2.nodes.SequenceNode)
                        && entry.getStartMark().isPresent()&&entry.getEndMark().isPresent()){
                    var mark=entry.getStartMark().orElseThrow();
                    int first=mark.getLine(),last=entry.getEndMark().orElseThrow().getLine();
                    if(first>=0&&first<lines.length&&lines[first].stripLeading().startsWith("- ")
                            &&mark.getColumn()>=leadingSpaces(lines[first])+2){
                        int adjustment=(mark.getColumn()-leadingSpaces(lines[first]))/2;
                        for(int i=first+1;i<Math.min(last,lines.length);i++)
                            remove[i]=Math.max(0,remove[i]-adjustment);
                    }
                }
                preserveBlockIndent(entry,lines,remove,seen);
            }
        }else if(node instanceof org.snakeyaml.engine.v2.nodes.ScalarNode scalar
                && (scalar.getScalarStyle()==org.snakeyaml.engine.v2.common.ScalarStyle.LITERAL
                || scalar.getScalarStyle()==org.snakeyaml.engine.v2.common.ScalarStyle.FOLDED)
                && scalar.getStartMark().isPresent()&&scalar.getEndMark().isPresent()){
            int start=scalar.getStartMark().orElseThrow().getLine(), end=scalar.getEndMark().orElseThrow().getLine();
            if(start<0||start>=lines.length)return;
            int base=Integer.MAX_VALUE;
            for(int i=start+1;i<Math.min(end,lines.length);i++)if(!lines[i].isBlank())base=Math.min(base,leadingSpaces(lines[i]));
            if(base==Integer.MAX_VALUE)return;
            // Explicit block indentation indicators may deliberately retain extra
            // leading spaces. In that case retain the indicator-relative spacing.
            String header=lines[start].split("\\s+#",2)[0];
            boolean explicit=header.matches(".*[|>](?:[+-]?[1-9]|[1-9][+-]?)\\s*$");
            int shift=explicit?remove[start]:Math.min(base/2,Math.max(0,base-1));
            for(int i=start+1;i<Math.min(end,lines.length);i++)remove[i]=shift;
        }
    }

    static String xmlFormat(String source, int width) throws Exception {
        var factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        var builder = factory.newDocumentBuilder();
        builder.setErrorHandler(new org.xml.sax.helpers.DefaultHandler() {
            @Override public void error(org.xml.sax.SAXParseException failure) throws org.xml.sax.SAXException { throw failure; }
            @Override public void fatalError(org.xml.sax.SAXParseException failure) throws org.xml.sax.SAXException { throw failure; }
        });
        org.w3c.dom.Document document;
        try { document=builder.parse(new org.xml.sax.InputSource(new StringReader(source))); }
        catch(org.xml.sax.SAXParseException failure) {
            throw new IOException("Invalid or unsupported XML at line "+failure.getLineNumber()+", column "+failure.getColumnNumber()
                    +": "+failure.getMessage(),failure);
        }
        if (hasMixedContent(document.getDocumentElement())) return source;
        removeLayoutWhitespace(document.getDocumentElement());
        var transformerFactory = javax.xml.transform.TransformerFactory.newInstance();
        transformerFactory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD, "");
        transformerFactory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
        var transformer = transformerFactory.newTransformer();
        transformer.setOutputProperty(javax.xml.transform.OutputKeys.INDENT, "yes");
        transformer.setOutputProperty(javax.xml.transform.OutputKeys.OMIT_XML_DECLARATION,"yes");
        transformer.setOutputProperty(javax.xml.transform.OutputKeys.VERSION,document.getXmlVersion());
        transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", Integer.toString(Math.clamp(width,1,16)));
        var result = new StringWriter();
        transformer.transform(new javax.xml.transform.dom.DOMSource(document), new javax.xml.transform.stream.StreamResult(result));
        String original=source.stripLeading();
        String declaration=original.startsWith("<?xml") && original.length()>5 && Character.isWhitespace(original.charAt(5)) && original.contains("?>")
                ? original.substring(0,original.indexOf("?>")+2)+"\n" : "";
        return declaration+result.toString();
    }

    private static boolean hasMixedContent(org.w3c.dom.Element element) {
        if ("preserve".equals(element.getAttributeNS(javax.xml.XMLConstants.XML_NS_URI,"space"))) return true;
        boolean children=false, text=false;
        for (var node=element.getFirstChild(); node!=null; node=node.getNextSibling()) {
            if (node instanceof org.w3c.dom.Element child) {
                children=true;
                if (hasMixedContent(child)) return true;
            } else if(node instanceof org.w3c.dom.CDATASection) return true;
            else if (node instanceof org.w3c.dom.Text value) {
                String data=value.getData();
                // Only XML's layout whitespace with a line break is an indentation candidate.
                // An inline whitespace-only node can be the intentional space between siblings.
                if (!data.isEmpty() && (!xmlWhitespace(data) || !data.contains("\n"))) text=true;
            }
            else if(node instanceof org.w3c.dom.Comment || node instanceof org.w3c.dom.ProcessingInstruction) children=true;
        }
        return children && text;
    }

    private static boolean xmlWhitespace(String text) {
        return text.chars().allMatch(c -> c==' ' || c=='\t' || c=='\n' || c=='\r');
    }

    private static void removeLayoutWhitespace(org.w3c.dom.Element element) {
        boolean children=false;
        for (var n=element.getFirstChild();n!=null;n=n.getNextSibling()) if(n instanceof org.w3c.dom.Element)children=true;
        for (var n=element.getFirstChild();n!=null;) {
            var next=n.getNextSibling();
            if (n instanceof org.w3c.dom.Element child) removeLayoutWhitespace(child);
            else if (children && n instanceof org.w3c.dom.Text t && !(n instanceof org.w3c.dom.CDATASection) && xmlWhitespace(t.getData()) && t.getData().contains("\n")) element.removeChild(n);
            n=next;
        }
    }

    /** Formatter extension entry point; use an existing Ruff or prepare a Frame-local pinned wheel. */
    public static String pythonFormat(String source, boolean installIfMissing) throws Exception {
        Path tool=pythonFormatter(installIfMissing);
        return run(List.of(tool.toString(), "format", "--isolated", "--stdin-filename", "file.py", "-"), source);
    }
    public static Path preparePythonFormatter() throws Exception { return pythonFormatter(true); }
    private static Path pythonFormatter(boolean installIfMissing) throws Exception {
        Path tool;
        try { tool = Runners.executable("ruff"); }
        catch (IOException missing) {
            Path dir = Yaml.HOME.resolveSibling("tools").resolve("formatters").resolve("ruff-0.14.14");
            tool = ruffExecutable(dir);
            if (tool == null && installIfMissing) synchronized (SourceFormatter.class) {
                tool = ruffExecutable(dir);
                if (tool == null) {
                    Files.createDirectories(dir);
                    var command = List.of(Runners.executable("python3").toString(), "-m", "pip", "install",
                            "--disable-pip-version-check", "--only-binary=:all:", "--no-deps", "--target", dir.toString(), "ruff==0.14.14");
                    var process = Platform.process(command).redirectErrorStream(true).start();
                    try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                        var output = executor.submit(() -> process.getInputStream().readAllBytes());
                        if (!process.waitFor(120, TimeUnit.SECONDS)) { process.destroyForcibly(); throw new IOException("Ruff installation timed out"); }
                        if (process.exitValue()!=0) throw new IOException(new String(output.get(),StandardCharsets.UTF_8));
                    }
                    tool=ruffExecutable(dir);
                }
            }
            if (tool == null) throw new IOException("Ruff is missing; install or enable the Python Formatting extension.");
        }
        return tool;
    }

    private static Path ruffExecutable(Path dir) throws IOException {
        if (!Files.isDirectory(dir)) return null;
        try (var paths=Files.walk(dir,4)) {
            String name = java.io.File.separatorChar == 92 ? "ruff.exe" : "ruff";
            return paths.filter(Files::isRegularFile).filter(p->p.getFileName().toString().equals(name))
                    .filter(Files::isExecutable).findFirst().orElse(null);
        }
    }
    private static String javaFormat(Path jar, String source) throws Exception {
        return run(
                List.of(
                        ch.framedev.config.JdkHomes.javaExecutable(ch.framedev.config.JdkHomes.choose(21, 25, "FRAME_FORMAT_JAVA_HOME")).toString(),
                        "-jar",
                        jar.toString(),
                        "--aosp",
                        "--skip-removing-unused-imports",
                        "-"),
                source);
    }

    private static String run(List<String> args, String source) throws Exception {
        var builder = Platform.process(args);
        builder.environment().put("PATH", Runners.NODE_BIN + File.pathSeparator + Platform.path());
        var process = builder.start();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var out = executor.submit(() -> process.getInputStream().readAllBytes());
            var err = executor.submit(() -> process.getErrorStream().readAllBytes());
            var input =
                    executor.submit(
                            () -> {
                                try (var stream = process.getOutputStream()) {
                                    stream.write(source.getBytes(StandardCharsets.UTF_8));
                                }
                                return null;
                            });
            try {
                if (!process.waitFor(30, TimeUnit.SECONDS))
                    throw new IOException("Formatting timed out");
                if (process.exitValue() != 0) {
                    String message = new String(err.get(), StandardCharsets.UTF_8);
                    throw new IOException(message.substring(0, Math.min(message.length(), 600)));
                }
                input.get();
                String result = new String(out.get(), StandardCharsets.UTF_8).replace("\r\n", "\n");
                if (result.isBlank() && !source.isBlank())
                    throw new IOException("Formatter returned no code");
                return result;
            } finally {
                if (process.isAlive()) process.destroyForcibly();
            }
        }
    }
}
