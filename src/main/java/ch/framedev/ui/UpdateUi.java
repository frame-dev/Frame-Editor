package ch.framedev.ui;

import ch.framedev.update.AppUpdater;
import ch.framedev.config.Yaml;
import java.awt.*;
import java.nio.file.*;
import java.util.*;
import javax.swing.*;

/** Update UI uses the existing notification center; network and staging are background-only. */
public final class UpdateUi {
    private static final Path FILE=Yaml.HOME.resolve("updates.properties");
    private static volatile AppUpdater.Release latest;
    private static boolean busy;
    private UpdateUi(){}
    private static synchronized Properties read(){
        var p=new Properties();try(var in=Files.newInputStream(FILE)){p.load(in);}catch(Exception ignored){}return p;
    }
    private static synchronized void write(Properties p)throws java.io.IOException{
        Files.createDirectories(FILE.getParent());Path tmp=Files.createTempFile(FILE.getParent(),".updates-",".tmp");
        try{try(var out=Files.newOutputStream(tmp)){p.store(out,"Frame Editor updates");}try{Files.move(tmp,FILE,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}catch(AtomicMoveNotSupportedException ex){Files.move(tmp,FILE,StandardCopyOption.REPLACE_EXISTING);}}
        finally{Files.deleteIfExists(tmp);}
    }
    public static boolean automaticInstall(){return Boolean.parseBoolean(read().getProperty("autoInstall","false"));}
    public static void automaticInstall(boolean value)throws java.io.IOException{var p=read();p.setProperty("autoInstall",Boolean.toString(value));write(p);}
    public static void startup(Editor editor){
        AppUpdater.markHealthy();
        Thread.startVirtualThread(()->{try{Thread.sleep(3000);AppUpdater.cleanupCompleted();}catch(InterruptedException ex){Thread.currentThread().interrupt();}});
        if(AppUpdater.current()==null)return;
        var current=AppUpdater.current();
        if(current.build()>0){
            String tag="v"+current;
            try{
                var props=read(); String notes=AppUpdater.startupNotes().orElseGet(UpdateUi::bundledNotes);
                if(!Boolean.parseBoolean(props.getProperty("seen."+tag,"false"))&&!tag.equals(props.getProperty("seen"))){
                    props.setProperty("seen."+tag,"true");props.setProperty("seen",tag);props.setProperty("notes."+tag,notes);write(props);
                    SwingUtilities.invokeLater(()->{if(editor.isDisplayable())whatsNew(editor);});
                }
            }catch(Exception ignored){}
        }
        Thread.startVirtualThread(()->{
            try{
                var release=AppUpdater.latest().orElse(null);if(release==null)return;latest=release;
                SwingUtilities.invokeLater(()->{
                    if(!editor.isDisplayable())return;
                    if(release.version().compareTo(current)>0)editor.notifyUser("Frame Editor update","Version "+release.version()+" is available.",false,"Update",()->show(editor));

                });
            }catch(Exception ignored){/* Offline startup remains silent. */}
        });
    }
    public static void show(Editor editor){
        if(busy)return;
        busy=true;editor.notifyUser("Frame Editor update","Checking latest stable release…",false);
        Thread.startVirtualThread(()->{
            try{
                var release=AppUpdater.latest().orElse(null);
                SwingUtilities.invokeLater(()->{
                if(!editor.isDisplayable()){busy=false;return;}
            busy=false;
            if(release==null){editor.notifyUser("Frame Editor update","No compatible published package.",true);return;}
            latest=release;var current=AppUpdater.current();
            if(current!=null&&release.version().compareTo(current)<=0){editor.notifyUser("Frame Editor update","You are up to date.",false);return;}
            var opt=new JCheckBox("Install updates automatically when I click Update",automaticInstall());
            var installed=AppUpdater.installed();
            Object[] options=installed.isPresent()?new Object[]{"Update","Download manually","Cancel"}:new Object[]{"Download manually","Cancel"};
            int choice=JOptionPane.showOptionDialog(editor,new Object[]{"Stable "+release.tag(),opt,installed.isEmpty()?"This installation requires a manual download.":"The old version will remain available for rollback."},"Frame Editor update",JOptionPane.DEFAULT_OPTION,JOptionPane.INFORMATION_MESSAGE,null,options,options[0]);
            if(choice<0||choice==options.length-1)return;
            try{automaticInstall(opt.isSelected());}catch(Exception ex){editor.error(ex);return;}
            if(installed.isEmpty()||choice==1||!opt.isSelected()){
                try{Desktop.getDesktop().browse(release.asset());}catch(Exception ex){editor.error(ex);}return;
            }
            busy=true;
            editor.notifyUser("Frame Editor update","Downloading and verifying the full package…",false);
            Thread.startVirtualThread(()->{
                try{
                    var stage=AppUpdater.stage(release,installed.get());
                    SwingUtilities.invokeLater(()->{
                        busy=false;if(!editor.isDisplayable()){Thread.startVirtualThread(()->AppUpdater.discard(stage));return;}
                        if(JOptionPane.showConfirmDialog(editor,"The update passed its packaged self-test. Restart now?","Update ready",JOptionPane.YES_NO_OPTION)!=JOptionPane.YES_OPTION){Thread.startVirtualThread(()->AppUpdater.discard(stage));return;}
                        try{AppUpdater.restart(stage,editor::exit,()->!editor.isDisplayable());}catch(Exception ex){editor.error(ex);}
                    });
                }catch(Exception ex){SwingUtilities.invokeLater(()->{busy=false;if(editor.isDisplayable())editor.notifyUser("Update could not be installed",ex.getMessage(),true,"Download manually",()->{try{Desktop.getDesktop().browse(release.asset());}catch(Exception error){editor.error(error);}});});}
            });
                });
            }catch(Exception failure){SwingUtilities.invokeLater(()->{busy=false;if(editor.isDisplayable())editor.notifyUser("Update check failed",failure.getMessage(),true);});}
        });
    }
    private static String bundledNotes(){
        try(var in=UpdateUi.class.getResourceAsStream("/META-INF/frame-editor/CHANGELOG.md")){
            if(in==null)return "";
            byte[] raw=in.readNBytes(2_000_001);if(raw.length>2_000_000)return "";
            return notesForVersion(new String(raw,java.nio.charset.StandardCharsets.UTF_8),AppUpdater.current());
        }catch(Exception ex){return "";}
    }
    /** Prefer the exact published build; a matching development section is the package-time fallback. */
    static String notesForVersion(String changelog,AppUpdater.Version version){
        String text=changelog.replace("\r\n","\n");
        var headings=java.util.regex.Pattern.compile("(?m)^## ([^\\n]+)$").matcher(text);
        var starts=new java.util.ArrayList<Integer>();var ends=new java.util.ArrayList<Integer>();var labels=new java.util.ArrayList<String>();
        while(headings.find()){starts.add(headings.start());ends.add(headings.end());labels.add(headings.group(1).strip());}
        if(labels.isEmpty())return version==null?text.strip():"";
        String semantic=version==null?"":version.major()+"."+version.minor()+"."+version.patch();
        int selected=-1;
        if(version!=null&&version.build()>0)selected=labels.indexOf("Frame Editor "+semantic+" (Build "+version.build()+")");
        if(selected<0)selected=version==null?0:labels.indexOf("Current development build ("+semantic+")");
        if(selected<0)return "";
        return text.substring(ends.get(selected),selected+1<labels.size()?starts.get(selected+1):text.length()).strip();
    }
    public static void whatsNew(Editor editor){
        var current=AppUpdater.current();String notes=current==null?bundledNotes():read().getProperty("notes.v"+current,bundledNotes());
        var release=latest;if(release!=null&&current!=null&&release.version().compareTo(current)==0)notes=release.notes();
        String version=current==null?ExtensionMetadata.frameVersion():current.toString();
        JOptionPane.showMessageDialog(editor,releaseNotesPanel(editor,version,notes),"What's New",JOptionPane.PLAIN_MESSAGE);
    }

    static JPanel releaseNotesPanel(Editor editor,String version,String notes){
        var body=RichContentView.renderDocument(ch.framedev.extensions.NotificationContent.markdown(
                notes.isBlank()?"Release notes are available on GitHub.":notes));
        body.setName("releaseNotesMarkdown");
        body.getAccessibleContext().setAccessibleName("Release notes");
        int padding=ch.framedev.config.InterfaceScale.px(12);
        body.setBorder(BorderFactory.createEmptyBorder(padding,padding,padding,padding));
        body.setCaretPosition(0);
        var scroll=new JScrollPane(body,ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setName("releaseNotesScroll");
        scroll.getVerticalScrollBar().setUnitIncrement(ch.framedev.config.InterfaceScale.px(18));
        var available=editor.getSize();
        int width=Math.max(280,Math.min(ch.framedev.config.InterfaceScale.px(760),available.width-100));
        int height=Math.max(180,Math.min(ch.framedev.config.InterfaceScale.px(470),available.height-160));
        scroll.setPreferredSize(new Dimension(width,height));
        var heading=new JLabel();
        heading.putClientProperty("html.disable",true);heading.setText("Frame Editor "+version);
        heading.setName("releaseNotesVersion");heading.setFont(heading.getFont().deriveFont(Font.BOLD,heading.getFont().getSize2D()+3));
        var panel=new JPanel(new BorderLayout(0,ch.framedev.config.InterfaceScale.px(10)));
        panel.add(heading,BorderLayout.NORTH);panel.add(scroll,BorderLayout.CENTER);
        return panel;
    }
}