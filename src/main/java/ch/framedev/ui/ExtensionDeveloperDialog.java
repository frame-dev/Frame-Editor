package ch.framedev.ui;

import javax.swing.*;
import java.awt.*;
import java.nio.file.Path;
import static ch.framedev.config.InterfaceScale.px;

/** Explicit local test workflow, never watches or executes a changing development build. */
final class ExtensionDeveloperDialog {
    private ExtensionDeveloperDialog(){}
    static void show(Window parent,ExtensionHost host){
        var mode=host.developerMode();
        var dialog=new JDialog(parent,"Extension developer mode",Dialog.ModalityType.APPLICATION_MODAL);
        var enabled=new JCheckBox("Enable developer mode for this editor session",mode.enabled());
        enabled.setName("developerModeEnabled");
        var source=new JTextField(40);source.setName("developerArtifact");source.setEditable(false);
        var chosen=new Path[]{mode.active()==null?null:mode.active().source()};
        if(chosen[0]!=null)source.setText(chosen[0].toString());
        var status=new JLabel();status.setName("developerBuildStatus");status.putClientProperty("html.disable",Boolean.TRUE);
        var logs=new JTextArea(9,52);logs.setName("developerLogs");logs.setEditable(false);
        logs.getAccessibleContext().setAccessibleName("Developer extension lifecycle log");
        var buildStatus=new JLabel("No build requested");buildStatus.setName("developerMavenStatus");buildStatus.putClientProperty("html.disable",Boolean.TRUE);
        var active=new JLabel();active.putClientProperty("html.disable",Boolean.TRUE);
        Runnable refresh=()->{
            enabled.setSelected(mode.enabled());
            status.setText(mode.status(chosen[0]));
            active.setText(mode.active()==null?"No test extension loaded":"Test extension: "+mode.active().metadata().id()+" "+mode.active().metadata().version());
            buildStatus.setText(mode.buildStatus());
            logs.setText(mode.logs());logs.setCaretPosition(logs.getDocument().getLength());
        };
        var choose=ProjectTools.button("Choose built JAR",()->{
            var picker=new JFileChooser();
            picker.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Local developer JAR","jar"));
            if(picker.showOpenDialog(dialog)==JFileChooser.APPROVE_OPTION){
                chosen[0]=picker.getSelectedFile().toPath();source.setText(chosen[0].toString());refresh.run();
            }
        });
        var test=ProjectTools.button("Review and load / reload",()->{
            if(chosen[0]==null)return;
            try{
                var review=mode.inspect(chosen[0]);
                var detail=new JTextArea("Extension: "+review.metadata().id()+" "+review.metadata().version()
                        +"\nAuthor: "+review.metadata().author()+"\nProfile: "+review.profile()
                        +"\nFile: "+review.source()+"\nSHA-256: "+review.digest()
                        +"\n\nRun this exact reviewed JAR? Java code runs with your account privileges."
                        +"\nNo persistent trust or automatic reload will be granted.",9,54);
                detail.setEditable(false);detail.setLineWrap(true);detail.setWrapStyleWord(true);
                if(JOptionPane.showConfirmDialog(dialog,new JScrollPane(detail),"Review developer extension",JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE)==JOptionPane.YES_OPTION)
                    host.activateDeveloper(review);
            }catch(Exception ex){JOptionPane.showMessageDialog(dialog,ex.getMessage(),"Developer extension not loaded",JOptionPane.ERROR_MESSAGE);}
            refresh.run();
        });
        var unload=ProjectTools.button("Unload test extension",()->{host.unloadDeveloper();refresh.run();});
        var build=ProjectTools.button("Build Maven project…",()->{
            if(!mode.enabled())return;
            var picker=new JFileChooser();
            picker.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Maven pom.xml","xml"));
            if(picker.showOpenDialog(dialog)!=JFileChooser.APPROVE_OPTION)return;
            try{
                var review=mode.inspectBuild(picker.getSelectedFile().toPath(),true);
                var detail=new JTextArea("Working folder: "+review.pom().getParent()+"\nCommand: "+String.join(" ",review.command())+
                        "\n\nMaven executes project build code and plugins with your account permissions. Offline dependency resolution is requested. Output is not copied into the lifecycle log. No artifact will be loaded automatically.",7,52);
                detail.setEditable(false);detail.setLineWrap(true);detail.setWrapStyleWord(true);
                if(JOptionPane.showConfirmDialog(dialog,new JScrollPane(detail),"Review Maven build",JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE)==JOptionPane.YES_OPTION)
                    mode.build(review);
            }catch(Exception ex){JOptionPane.showMessageDialog(dialog,ex.getMessage(),"Build unavailable",JOptionPane.ERROR_MESSAGE);}
            refresh.run();
        });
        var buildControls=new JPanel(new FlowLayout(FlowLayout.LEFT));buildControls.add(build);
        buildControls.add(ProjectTools.button("Cancel build",()->{mode.cancelBuild();refresh.run();}));
        var controls=new JPanel(new FlowLayout(FlowLayout.LEFT));controls.add(choose);
        controls.add(ProjectTools.button("Refresh build status",refresh));controls.add(test);controls.add(unload);
        enabled.addActionListener(e->{
            try{
                if(enabled.isSelected()){
                    if(JOptionPane.showConfirmDialog(dialog,"Allow explicit local JAR testing for this session? Code still requires review before each load/reload.","Enable developer mode",JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE)==JOptionPane.YES_OPTION)host.beginDeveloperMode();
                }else host.endDeveloperMode();
            }catch(Exception ex){JOptionPane.showMessageDialog(dialog,ex.getMessage(),"Developer mode",JOptionPane.ERROR_MESSAGE);}
            refresh.run();
        });
        var info=new JTextArea("Build locally or explicitly start Maven in offline mode. Frame inspects the built JAR and shows its real file status; it does not run builds or load artifacts automatically. Test settings are separate from normal extensions. Switching profiles or closing the editor unloads the test extension.",3,52);
        info.setEditable(false);info.setLineWrap(true);info.setWrapStyleWord(true);info.setOpaque(false);
        var header=new JPanel();header.setLayout(new BoxLayout(header,BoxLayout.Y_AXIS));header.add(enabled);header.add(info);header.add(source);header.add(status);header.add(active);header.add(controls);header.add(buildStatus);header.add(buildControls);
        var body=new JPanel(new BorderLayout(px(8),px(8)));body.setBorder(BorderFactory.createEmptyBorder(px(12),px(12),px(12),px(12)));
        body.add(header,BorderLayout.NORTH);body.add(new JScrollPane(logs),BorderLayout.CENTER);
        var bottom=new JPanel(new FlowLayout(FlowLayout.RIGHT));bottom.add(ProjectTools.button("Close",dialog::dispose));body.add(bottom,BorderLayout.SOUTH);
        var timer=new Timer(400,e->{buildStatus.setText(mode.buildStatus());String text=mode.logs();if(!logs.getText().equals(text)){logs.setText(text);logs.setCaretPosition(logs.getDocument().getLength());}});timer.start();
        dialog.setContentPane(body);refresh.run();dialog.pack();dialog.setSize(Math.min(850,Math.max(620,dialog.getWidth())),Math.min(620,Math.max(425,dialog.getHeight())));dialog.setLocationRelativeTo(parent);dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);try{dialog.setVisible(true);}finally{timer.stop();}
    }
}