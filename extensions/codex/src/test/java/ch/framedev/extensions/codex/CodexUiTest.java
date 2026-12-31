package ch.framedev.extensions.codex;

import ch.framedev.config.Yaml;
import ch.framedev.theme.Theme;
import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class CodexUiTest {
    @Test void themeMatchedNarrowDockAndAllModalDecisions()throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var task=new FutureTask<Void>(()->{
            for(String name:java.util.List.of("ShadesOfPurple","Light")){
                Theme theme;
                try(var resource=Yaml.openResource("themes/"+name+".yml")){
                    theme=new Theme(Yaml.parse(new String(resource.readAllBytes(),StandardCharsets.UTF_8)));
                }
                theme.install();
                var extension=new CodexExtension();
                var build=CodexExtension.class.getDeclaredMethod("build");build.setAccessible(true);build.invoke(extension);
                var field=CodexExtension.class.getDeclaredField("panel");field.setAccessible(true);
                var panel=(JPanel)field.get(extension);
                var frame=new JFrame("Codex themed fixture");frame.setContentPane(panel);frame.setSize(380,850);frame.setVisible(true);
                try{
                    theme.paintToolPanel(panel);frame.validate();
                    var heading=find(panel,JLabel.class,l->"codexHeading".equals(l.getName()));
                    var badge=find(panel,JLabel.class,l->"codexConnectionBadge".equals(l.getName()));
                    var input=find(panel,JTextArea.class,a->"codexMessageInput".equals(a.getName()));
                    assertNotNull(heading);assertNotNull(badge);assertNotNull(input);
                    assertEquals("OFFLINE",badge.getText());assertTrue(input.isShowing());
                    assertTrue(CodexUi.contrast(heading.getForeground(),theme.color("sidebar"))>=4.5);
                    var connect=find(panel,JButton.class,b->"Connect".equals(b.getText()));
                    assertTrue(connect.isShowing());assertTrue(CodexUi.contrast(connect.getForeground(),connect.getBackground())>=4.5);
                    var transcript=find(panel,ch.framedev.assistant.AssistantTranscript.class,c->true);
                    transcript.begin("Explain the local fixture.");transcript.appendAnswer("**Fixture summary**\n\nThe project is local.\n\n```java\nint count = 42;\n```");transcript.flush();
                    var picker=find(panel,JComboBox.class,c->"codexModelPicker".equals(c.getName()));
                    assertNotNull(picker);assertFalse(picker.isEnabled());
                    var models=CodexExtension.class.getDeclaredMethod("installModels",java.util.List.class);models.setAccessible(true);
                    models.invoke(extension,java.util.List.of(new CodexModels.Choice("fixture-fast","Fixture Fast")));
                    assertEquals(2,picker.getItemCount());picker.setSelectedIndex(1);
                    var choice=CodexExtension.class.getDeclaredField("selectedModel");choice.setAccessible(true);assertEquals("fixture-fast",choice.get(extension));
                    String beforeZoom=transcript.getText();float beforeSize=transcript.getFont().getSize2D(),inputSize=input.getFont().getSize2D();
                    var wheel=new java.awt.event.MouseWheelEvent(transcript,java.awt.event.MouseEvent.MOUSE_WHEEL,System.currentTimeMillis(),java.awt.event.InputEvent.CTRL_DOWN_MASK,10,10,0,false,java.awt.event.MouseWheelEvent.WHEEL_UNIT_SCROLL,1,-1);
                    transcript.dispatchEvent(wheel);assertTrue(wheel.isConsumed());assertTrue(transcript.getFont().getSize2D()>beforeSize);assertTrue(input.getFont().getSize2D()>inputSize);assertEquals(beforeZoom,transcript.getText());
                    panel.getActionMap().get("codexZoomReset").actionPerformed(null);assertEquals(beforeSize,transcript.getFont().getSize2D(),0.1);assertEquals(beforeZoom,transcript.getText());
                    input.setText("Review the example...");
                    snapshot(panel,name+"-chat");
                    String exact="HIGH RISK: Allow this exact command once?\n\nCodex may execute it outside the sandbox with your normal user privileges.\n\nWorking directory (Outside the staged project):\nC:\\fixture with spaces\\example\n\nCommand:\nmvn clean package -Dfixture=<literal>\n\nRequested additional permissions (as reported by Codex):\nhttps://example.invalid";
                    assertFalse(drive(CodexUi.approval(panel,exact),exact,"Deny",name+"-approval"));
                    assertFalse(drive(CodexUi.approval(panel,exact),exact,"Close",null));
                    assertTrue(drive(CodexUi.approval(panel,exact),exact,"Allow once",null));
                    var list=new JList<Path>(new Path[]{Path.of("README.md"),Path.of("src/Main.java")});
                    list.setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION);list.setSelectedIndex(0);
                    var scope=CodexUi.scope(list,true);
                    var modal=new CodexUi.PromptDialog(panel,"Edit scope (isolated copy)","PROJECT EDIT / EXPLICIT REVIEW",scope,"Cancel","Share selected files",true,690,540);
                    var count=find(scope,JLabel.class,l->"codexScopeCount".equals(l.getName()));assertEquals("1 of 2 selected",count.getText());
                    find(scope,JButton.class,b->"Select all".equals(b.getText())).doClick(0);assertEquals("2 of 2 selected",count.getText());
                    find(scope,JButton.class,b->"Clear".equals(b.getText())).doClick(0);assertEquals("0 of 2 selected",count.getText());
                    list.setSelectedIndex(1);
                    assertFalse(drive(modal,null,"Cancel",name+"-scope"));
                    String plain="Send your prompt and recent conversation only? No project files will be shared.";
                    var confirmation=new CodexUi.PromptDialog(panel,"Tool-free Chat","READ-ONLY CHAT",CodexUi.details(plain,6),"Cancel","Send prompt",false,550,320);
                    assertFalse(drive(confirmation,plain,"Close",name+"-confirm"));
                }finally{frame.dispose();extension.close();}
            }
            return null;
        });
        SwingUtilities.invokeLater(task);task.get(40,TimeUnit.SECONDS);
    }
    private static boolean drive(CodexUi.PromptDialog dialog,String exact,String action,String screenshot)throws Exception{
        var failure=new AtomicReference<Throwable>();
        var timer=new Timer(35,null);
        timer.addActionListener(e->{
            if(!dialog.isShowing())return;timer.stop();
            try{
                var negative=find(dialog,JButton.class,b->"codexDialogDeny".equals(b.getName()));
                assertSame(negative,dialog.getRootPane().getDefaultButton(),"safe default must be negative");
                var positive=find(dialog,JButton.class,b->"codexDialogAllow".equals(b.getName()));assertNotNull(positive);
                assertFalse(dialog.confirmed(),"dialog must never begin approved");
                if(exact!=null){var details=find(dialog,JTextArea.class,a->"codexDialogDetails".equals(a.getName()));
                    assertNotNull(details);assertEquals(exact,details.getText());assertFalse(details.isEditable());}
                if(screenshot!=null)snapshot((JComponent)dialog.getContentPane(),screenshot);
                if(action.equals("Close"))dialog.dispatchEvent(new WindowEvent(dialog,WindowEvent.WINDOW_CLOSING));
                else{var selected=find(dialog,JButton.class,b->action.equals(b.getText()));assertNotNull(selected);selected.doClick(0);}
            }catch(Throwable ex){failure.set(ex);dialog.dispose();}
        });
        var watchdog=new Timer(5000,e->{failure.set(new AssertionError("Modal fixture timed out"));dialog.dispose();});watchdog.setRepeats(false);
        timer.start();watchdog.start();
        try{dialog.setVisible(true);}finally{timer.stop();watchdog.stop();dialog.dispose();}
        if(failure.get()!=null)throw new AssertionError(failure.get());
        return dialog.confirmed();
    }
    private static void snapshot(JComponent panel,String name)throws Exception{
        String output=System.getProperty("frame.codex.ui.snapshots","");
        if(output.isBlank())return;
        Path target=Path.of(output).toAbsolutePath().normalize();Files.createDirectories(target);
        var image=new BufferedImage(panel.getWidth(),panel.getHeight(),BufferedImage.TYPE_INT_RGB);
        var graphics=image.createGraphics();try{panel.printAll(graphics);}finally{graphics.dispose();}
        ImageIO.write(image,"png",target.resolve(name+".png").toFile());
    }
    private static <T extends Component>T find(Container p,Class<T> type,Predicate<T> predicate){
        for(Component c:p.getComponents()){
            if(type.isInstance(c)&&predicate.test(type.cast(c)))return type.cast(c);
            if(c instanceof Container child){var result=find(child,type,predicate);if(result!=null)return result;}
        }
        return null;
    }
}
