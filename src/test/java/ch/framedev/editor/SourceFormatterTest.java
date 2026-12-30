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
}
