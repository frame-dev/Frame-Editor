package ch.framedev.extensions.codex;

import ch.framedev.extensions.ExtensionContext;
import com.google.gson.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.io.*;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/** Simulates login status and live account model catalog; never sends a user prompt. */
class CodexInitialOptionsTest {
    @Test void accessIsSelectableOfflineAndModelListLoadsBeforeAnyPromptWithRetry(@TempDir Path temp)throws Exception{
        Path calls=temp.resolve("calls.jsonl");var extension=new CodexExtension();
        ExtensionContext context=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(p,m,args)->switch(m.getName()){
            case "runOnUiThread"->{SwingUtilities.invokeLater((Runnable)args[0]);yield null;}
            case "projectFolder"->temp;
            case "readSetting","activeProfileName"->Optional.empty();
            case "writeSetting"->null;
            default->throw new UnsupportedOperationException(m.getName());
        });
        String java=Path.of(System.getProperty("java.home"),"bin",CodexProcess.windows(System.getProperty("os.name"))?"java.exe":"java").toString();
        try(var server=new CodexProcess(List.of(java,"-cp",System.getProperty("java.class.path"),Fixture.class.getName(),calls.toString()),temp.resolve("server"),ignored->{})){
            CodexCancellationTest.edt(()->{
                CodexCancellationTest.set(extension,"context",context);CodexCancellationTest.invoke(extension,"build");
                var access=(JComboBox<?>)CodexCancellationTest.field(extension,"access");
                var mode=(JComboBox<?>)CodexCancellationTest.field(extension,"mode");
                assertTrue(access.isEnabled());assertEquals(CodexExtension.DIRECTORY_ACCESS,access.getSelectedItem());
                assertEquals(0,mode.getSelectedIndex());access.setSelectedIndex(1);
                assertEquals(1,mode.getSelectedIndex());assertEquals(CodexExtension.FULL_ACCESS,access.getSelectedItem());
                assertFalse((Boolean)CodexCancellationTest.field(extension,"fullAccessRunning"));
                assertTrue(((JButton)CodexCancellationTest.field(extension,"send")).isEnabled(),"Send can reconnect after a draft is entered");
                assertFalse(((JComboBox<?>)CodexCancellationTest.field(extension,"modelPicker")).isEnabled());
                CodexCancellationTest.set(extension,"client",server);
                return null;
            });
            assertFalse(Files.exists(calls),"selecting preferences did not issue protocol traffic");
            var refresh=CodexExtension.class.getDeclaredMethod("refreshAccount",CodexProcess.class,long.class);refresh.setAccessible(true);
            try{
                refresh.invoke(extension,server,0L);
                CodexCancellationTest.await(()->{
                    var status=(JLabel)CodexCancellationTest.field(extension,"modelCatalogHint");
                    return status.getText().contains("unavailable");
                });
                CodexCancellationTest.edt(()->{
                    assertEquals(CodexExtension.FULL_ACCESS,((JComboBox<?>)CodexCancellationTest.field(extension,"access")).getSelectedItem());
                    var retry=(JButton)CodexCancellationTest.field(extension,"retryModels");
                    assertTrue(retry.isVisible());assertTrue(retry.isEnabled());retry.doClick(0);return null;
                });
                CodexCancellationTest.await(()->{
                    var models=(JComboBox<?>)CodexCancellationTest.field(extension,"modelPicker");
                    return models.isEnabled()&&models.getItemCount()==3;
                });
                CodexCancellationTest.edt(()->{
                    var models=(JComboBox<?>)CodexCancellationTest.field(extension,"modelPicker");
                    assertEquals("Automatic (server default)",models.getItemAt(0).toString());
                    assertEquals("Fixture Chat",models.getItemAt(1).toString());
                    models.setSelectedIndex(1);assertEquals("fixture-chat",CodexCancellationTest.field(extension,"selectedModel"));
                    assertTrue(((JLabel)CodexCancellationTest.field(extension,"modelStatus")).getText().contains("fixture-chat"));
                    assertTrue(((JTextArea)CodexCancellationTest.field(extension,"prompt")).getText().isEmpty());
                    assertFalse((Boolean)CodexCancellationTest.field(extension,"fullAccessRunning"));
                    return null;
                });
                assertEquals(List.of("account/read","model/list","model/list"),Files.readAllLines(calls));
                CodexCancellationTest.edt(()->{
                    CodexCancellationTest.invoke(extension,"detachClient");CodexCancellationTest.invoke(extension,"updateButtons");
                    assertEquals(CodexExtension.DIRECTORY_ACCESS,((JComboBox<?>)CodexCancellationTest.field(extension,"access")).getSelectedItem());
                    assertTrue(((JComboBox<?>)CodexCancellationTest.field(extension,"access")).isEnabled());
                    return null;
                });
            }finally{CodexCancellationTest.edt(()->{extension.close();return null;});}
        }
    }

    @Test void sandboxReadinessIsWindowsRestrictedEditOnlyEvenWithDarwinOsName(){
        assertTrue(CodexProcess.requiresWindowsReadiness("Windows 11",true,false));
        assertFalse(CodexProcess.requiresWindowsReadiness("Windows 11",true,true));
        assertFalse(CodexProcess.requiresWindowsReadiness("Windows 11",false,false));
        for(String os:List.of("Linux","Mac OS X","Darwin","FreeBSD")){
            assertFalse(CodexProcess.windows(os),os);
            assertFalse(CodexProcess.requiresWindowsReadiness(os,true,false),os);
            assertFalse(CodexProcess.requiresWindowsReadiness(os,true,true),os);
        }
    }

    public static final class Fixture {
        public static void main(String[] args)throws Exception{
            var json=new Gson();int models=0;Path log=Path.of(args[0]);
            try(var in=new BufferedReader(new InputStreamReader(System.in));var out=new PrintWriter(System.out,true)){
                for(String line;(line=in.readLine())!=null;){
                    var request=JsonParser.parseString(line).getAsJsonObject();String method=request.get("method").getAsString();
                    Files.writeString(log,method+System.lineSeparator(),StandardOpenOption.CREATE,StandardOpenOption.APPEND);
                    Object result;
                    if(method.equals("account/read"))result=Map.of("account",Map.of("type","chatgpt","planType","fixture"));
                    else if(method.equals("model/list")){
                        if(++models==1){out.println(json.toJson(Map.of("id",request.get("id"),"error",Map.of("code",-32603,"message","fixture model list unavailable"))));continue;}
                        result=Map.of("data",List.of(Map.of("model","fixture-chat","displayName","Fixture Chat","supportedReasoningEfforts",List.of(Map.of("reasoningEffort","medium","description","fixture"))),
                                Map.of("model","fixture-code","displayName","Fixture Code")));
                    }else throw new IllegalStateException("Unexpected protocol request: "+method);
                    out.println(json.toJson(Map.of("id",request.get("id"),"result",result)));
                }
            }
        }
    }
}
