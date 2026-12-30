package ch.framedev.editor;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SourceFormatterTest {
 @Test void coreFormatsPreserveStructure() throws Exception {
   String json = "{\"a\":1,\"b\":[2,3],\"null\":null}";
   String formatted = SourceFormatter.format("json",json,2);
   assertTrue(formatted.contains("\n"));
   assertEquals(com.google.gson.JsonParser.parseString(json),com.google.gson.JsonParser.parseString(formatted));
   String xml = "<project><!--keep--><name>Frame</name><version>1</version></project>";
   String xmlResult=SourceFormatter.format("xml",xml,2);
   assertTrue(xmlResult.contains("\n  <name>Frame</name>"));
   assertTrue(xmlResult.contains("<!--keep-->"));
   String mixed="<p>Hello <b>world</b>!</p>";
   assertEquals(mixed,SourceFormatter.format("XML",mixed,2));
   String yaml="# keep comment\nsettings:\n      nested: true\n      list: [1, 2]\n";
   String yamlResult=SourceFormatter.format("yaml",yaml,2);
   assertTrue(yamlResult.contains("# keep comment"), yamlResult);
   assertEquals(ch.framedev.config.Yaml.parse(yaml).data(),ch.framedev.config.Yaml.parse(yamlResult).data());
 }
 @Test void documentationUsesActualLspMarkup() {
   var item=new org.eclipse.lsp4j.CompletionItem("showMessageDialog");
   item.setDocumentation(new org.eclipse.lsp4j.MarkupContent("markdown","Displays a message."));
   assertEquals("Displays a message.",CodeCompletion.documentationText(item));
 }

 @Test void jsonStrictIndentationAndDuplicateKeys() throws Exception {
   String formatted=SourceFormatter.format("JSON","{\"a\":{\"b\":[1,2]},\"n\":1e+09,\"empty\":null}",4);
   assertTrue(formatted.contains("\n    \"a\""),formatted);
   assertTrue(formatted.contains("\n        \"b\""),formatted);
   assertTrue(formatted.contains("1e+09"),formatted);
   for(String invalid : new String[]{"{x:1}","{\"x\":1,\"x\":2}","[1,]","{\"x\":NaN}","{\"x\":1} garbage","/* comment */ {}",""})
     assertThrows(Exception.class,()->SourceFormatter.format("JSON",invalid,2),invalid);
 }
 @Test void yamlNamedAnchorsAndBlockScalars() throws Exception {
   String input="# header\ndefault: &original\n    name: 'true' # inline\n    text: |-\n      hello\n      world\ncopy: *original\n";
   String result=SourceFormatter.format("YAML",input,2);
   assertTrue(result.contains("&original"),result);
   assertTrue(result.contains("*original"),result);
   assertTrue(result.contains("# inline"),result);
   assertTrue(result.contains("'true'"),result);
   assertEquals(ch.framedev.config.Yaml.parse(input).data(),ch.framedev.config.Yaml.parse(result).data());
   assertEquals(result,SourceFormatter.format("YAML",result,2));
 }
 @Test void xmlWhitespaceCdataAndExternalEntitiesSafe() throws Exception {
   String cdata="<root><![CDATA[ ]]><child /></root>";
   assertEquals(cdata,SourceFormatter.format("XML",cdata,4));
   String inline="<p><b>hello</b> <b>world</b></p>";
   assertEquals(inline,SourceFormatter.format("XML",inline,2));
   String unicodeSpace="<p><b>hello</b>\u2003<b>world</b></p>";
   assertEquals(unicodeSpace,SourceFormatter.format("XML",unicodeSpace,2));
   String mixed="<root>right<!--comment-->left</root>";
   assertEquals(mixed,SourceFormatter.format("XML",mixed,2));
   String space="<root xml:space=\"preserve\"><child>    </child></root>";
   assertEquals(space,SourceFormatter.format("XML",space,4));
   String declaration="<?xml version=\"1.0\" encoding=\"UTF-8\"?>";
   String xml=declaration+"<m:project xmlns:m=\"urn:m\"><m:name>Example</m:name><!--keep--></m:project>";
   String formatted=SourceFormatter.format("XML",xml,4);
   assertTrue(formatted.startsWith(declaration),formatted);
   assertTrue(formatted.contains("\n    <m:name>Example</m:name>"),formatted);
   assertTrue(formatted.contains("xmlns:m=\"urn:m\""),formatted);
   assertThrows(Exception.class,()->SourceFormatter.format("XML","<!DOCTYPE project [<!ENTITY x SYSTEM 'file:///secret'>]><project>&x;</project>",2));
   assertThrows(Exception.class,()->SourceFormatter.format("XML","<a><b></a>",2));
 }

    @org.junit.jupiter.api.Test void oneSpaceYamlKeepsBlockScalarPayloadAndAnchors() throws Exception {
        String source="root:\n    common: &name\n        script: |-\n            first\n              indented\n        count: 2\n    alias: *name\n";
        String formatted=SourceFormatter.yamlFormat(source,1);
        assertTrue(formatted.contains("\n common: &name"),formatted);
        assertTrue(formatted.contains("\n  script: |-"),formatted);
        assertTrue(formatted.contains("\n   first\n     indented"),formatted);
        assertTrue(formatted.contains("*name"),formatted);
    }    @org.junit.jupiter.api.Test void oneSpaceYamlKeepsCompactSequenceMappingAlignment() throws Exception {
        String source="root:\n    items:\n        - name: alpha\n          enabled: true\n          details:\n              count: 2\n        - name: beta\n          enabled: false\n";
        String formatted=SourceFormatter.yamlFormat(source,1);
        assertTrue(formatted.contains("\n items:"),formatted);
        assertTrue(formatted.contains("- name: alpha\n   enabled: true\n   details:\n    count: 2"),formatted);
    }}
