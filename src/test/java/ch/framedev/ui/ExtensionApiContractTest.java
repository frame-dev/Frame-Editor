package ch.framedev.ui;
import ch.framedev.extensions.ExtensionContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import javax.tools.ToolProvider;
import java.nio.file.*;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class ExtensionApiContractTest {
 @Test void addedCapabilitiesUseDefaultMethodsAndThirdPartyExampleCompiles(@TempDir Path root)throws Exception{
  var names=Set.of("activeDocument","openDocuments","editDocument","runOnUiThread","notifyUser","dataDirectory","readSetting","writeSetting","showToolPanel","hideToolPanel","installManagedTool","availableManagedTool","requestProvisioning");
  assertEquals(names,java.util.Arrays.stream(ExtensionContext.class.getMethods()).filter(m->names.contains(m.getName())&&m.isDefault()).map(java.lang.reflect.Method::getName).collect(java.util.stream.Collectors.toSet()));
  var compiler=ToolProvider.getSystemJavaCompiler();org.junit.jupiter.api.Assumptions.assumeTrue(compiler!=null);
  Path source=Files.writeString(root.resolve("Example.java"),"""
        package sample;
        import ch.framedev.extensions.*;
        import javax.swing.*;
        import java.util.List;
        public class Example implements FrameExtension {
            public String id(){return "example.public-api";}
            public String name(){return "Example";}
            public void activate(ExtensionContext context){
                context.registerProvisioner("tool","Example tool",()->{
                    context.installManagedTool("binary",List.of(new ExtensionContext.ManagedArtifact(
                        "linux","x64","https://example.invalid/tool.zip","a".repeat(64),"bin/tool")));
                });
                context.registerCommand("install","Install example",()->context.requestProvisioning("tool"));
                context.registerCommand("panel","Project panel",()->{
                    var view=new JPanel();context.showToolPanel("project","Project",view);
                    context.activeDocument().ifPresent(d->context.editDocument(d.id(),d.revision(),0,0,"// comment"));
                    context.notifyUser("Example","Ready",false,"Close",()->context.hideToolPanel("project"));
                    try { context.writeSetting("mode","on");context.readSetting("mode"); }
                    catch(java.io.IOException ex){ throw new IllegalStateException(ex); }
                });
            }
        }
        """);
  assertEquals(0,compiler.run(null,null,null,"--release","25","-cp",System.getProperty("java.class.path"),"-d",root.toString(),source.toString()));
 }
}
