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
 @Test void upcoming105MethodsAreAdditiveAndOptionalDefaultsFailClosed() throws Exception {
  var methods=java.util.Map.<String,Class<?>[]>ofEntries(
     java.util.Map.entry("registerSyntax",new Class<?>[]{String.class}),
     java.util.Map.entry("activeSelection",new Class<?>[]{}),
     java.util.Map.entry("activeProfileName",new Class<?>[]{}),
     java.util.Map.entry("showInlineSuggestion",new Class<?>[]{ExtensionContext.InlineSuggestionRequest.class,String.class}),
     java.util.Map.entry("cancelInlineSuggestion",new Class<?>[]{ExtensionContext.InlineSuggestionRequest.class}),
     java.util.Map.entry("onInlineSuggestionTrigger",new Class<?>[]{Runnable.class}),
     java.util.Map.entry("onInlineSuggestionTriggerRetry",new Class<?>[]{java.util.function.BooleanSupplier.class}),
     java.util.Map.entry("registerConfiguration",new Class<?>[]{String.class,String.class,ExtensionContext.ConfigurationFactory.class}),
     java.util.Map.entry("showConfiguration",new Class<?>[]{String.class}));
  for(var entry:methods.entrySet())assertTrue(ExtensionContext.class.getMethod(entry.getKey(),entry.getValue()).isDefault(),entry.getKey());
  assertTrue(ExtensionContext.class.getMethod("beginInlineSuggestion",Runnable.class).isDefault());
  assertTrue(ExtensionContext.class.getMethod("beginInlineSuggestion",java.util.function.Consumer.class).isDefault());
  var calls=new java.util.concurrent.atomic.AtomicInteger();
  var context=(ExtensionContext)java.lang.reflect.Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),
      new Class<?>[]{ExtensionContext.class},(p,m,args)->{
       if(m.getName().equals("onInlineSuggestionTrigger")){((Runnable)args[0]).run();return null;}
       if(m.isDefault())return java.lang.reflect.InvocationHandler.invokeDefault(p,m,args);
       throw new UnsupportedOperationException(m.getName());
      });
  assertTrue(context.activeSelection().isEmpty());assertTrue(context.activeProfileName().isEmpty());
  assertThrows(UnsupportedOperationException.class,()->context.registerSyntax("not applied"));
  assertThrows(UnsupportedOperationException.class,()->context.beginInlineSuggestion(reason->{}));
  assertThrows(UnsupportedOperationException.class,()->context.registerConfiguration("test","Test",()->new ExtensionContext.ConfigurationPage(new javax.swing.JPanel())));
  // An older implementation that only supports the Runnable trigger can still call the retry default once.
  context.onInlineSuggestionTriggerRetry(()->{calls.incrementAndGet();return false;});
  assertEquals(1,calls.get());
  var doc=new ExtensionContext.DocumentSnapshot("doc",java.util.Optional.empty(),"Java","a😀b",1,false);
  assertEquals("😀",new ExtensionContext.DocumentSelection(doc,1,3).selectedText());
  assertThrows(IllegalArgumentException.class,()->new ExtensionContext.DocumentSelection(doc,3,3));
 }
}