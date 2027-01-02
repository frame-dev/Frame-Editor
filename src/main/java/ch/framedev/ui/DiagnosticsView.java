package ch.framedev.ui;

import javax.swing.*;
import static ch.framedev.config.InterfaceScale.px;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.util.List;

/** A bounded, source-free snapshot of the actual workbench subsystems. */
final class DiagnosticsView {
    record Row(String area,String state,String detail,String action,Runnable open) {}
    private DiagnosticsView(){}
    static String lspState(boolean enabled,boolean document,boolean configured,boolean connected,String progress){
        if(!enabled)return "Disabled";
        if(!document)return "No active document";
        if(!configured)return "No configured server";
        String value=progress==null?"":progress;
        if(value.startsWith("Language server stopped:"))return "Stopped; retry required";
        if(value.startsWith("Language server restarting"))return "Reconnecting automatically";
        if(value.startsWith("Error:"))return "Server error";
        if(value.startsWith("Interpreter needs attention"))return "Interpreter needs attention";
        if(!connected)return "Starting or reconnecting";
        if(value.equals("Ready")||value.equals("Connected"))return "Connected";
        if(value.equals("Indexing project")||value.equals("Refreshing Java project"))return "Indexing or refreshing";
        return "Connected; work in progress";
    }
    static List<Row> snapshot(Editor e){
        var d=e.current();var server=d==null?null:d.server;
        boolean enabled=e.config!=null&&e.config.settings.flag("languageServers");
        String lsp=lspState(enabled,d!=null,server!=null,server!=null&&server.connectionGeneration()>=0,server==null?null:server.progress());
        if(server!=null&&"java".equalsIgnoreCase(d.language)&&!server.knownJavaProjectLevel().isBlank())
            lsp+="; last checked Java "+server.knownJavaProjectLevel();
        String progress=server==null?"":server.progress();
        String help=progress.startsWith("Error:")||progress.startsWith("Language server stopped:")||progress.startsWith("Interpreter needs attention:")
                ? RecoveryMessage.describe(progress)+" Open the language server manager to review or retry."
                : "Review configured language support and restart or retry from the manager.";
        return List.of(
            new Row("Language servers",lsp,help,"Language server manager",()->ServerManager.show(e)),
            new Row("Extensions",e.extensionDiagnosticState(),"Review activation errors and compatibility in the extension manager.","Extensions",e::openExtensions),
            new Row("Runner",e.projectRunners.diagnosticState(),"Review the selected runner, SDK and launch settings. No command is started by this view.","Run configurations",()->invoke(e,"runConfig")),
            new Row("Debugger",e.debugger.diagnosticState(),"Inspect the debugger session or review its launch configuration.","Debug panel",()->e.terminals.panel("Debug",e.debugger.debugPanel())),
            new Row("Tests",e.tests.diagnosticState(),"Inspect discovered tests, failed results and refresh options.","Test Explorer",()->invoke(e,"testExplorer")),
            new Row("Live preview",e.views.diagnosticState(),"Review local preview controls; JavaScript still requires separate consent.","Open preview",e.views.diagnosticPreviewAvailable()?e.views::openDiagnosticPreview:null));
    }
    static String report(List<Row> rows){
        return rows.stream().map(row->row.area()+": "+row.state()+"\n"+row.detail()).collect(java.util.stream.Collectors.joining("\n\n"));
    }
    private static void invoke(Editor e,String id){
        var a=e.actions.get(id);if(a!=null&&a.isEnabled())a.actionPerformed(null);
    }
    static void show(Editor e){
        show(e, text -> Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text),null));
    }
    // The normal action uses the system clipboard; tests can exercise the same copy action
    // with an isolated consumer rather than overwrite the user's live clipboard.
    static void show(Editor e, java.util.function.Consumer<String> copyReport){
        for(Window window:e.getOwnedWindows())if(window instanceof JDialog d&&"workbenchDiagnostics".equals(d.getName())&&d.isDisplayable()){d.toFront();return;}
        var dialog=new JDialog(e,"Diagnostics and status",false);
        dialog.setName("workbenchDiagnostics");dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        var model=new DefaultListModel<Row>();var list=new JList<>(model);list.setName("diagnosticAreas");list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.getAccessibleContext().setAccessibleName("Diagnostic subsystems");
        list.getAccessibleContext().setAccessibleDescription("Use arrow keys to select a subsystem and Enter to open its recovery action.");
        var renderer=new DefaultListCellRenderer();
        list.setCellRenderer((component,row,index,selected,focus)->{
            var label=(JLabel)renderer.getListCellRendererComponent(component,row.area()+"  |  "+row.state(),index,selected,focus);
            label.setForeground(ch.framedev.theme.ThemePalette.readable(label.getForeground(),label.getBackground()));
            Color marker=selected?ch.framedev.theme.ThemePalette.contrasting(UIManager.getColor("Component.focusColor"),label.getBackground(),3.0):label.getBackground();
            var stripe=BorderFactory.createMatteBorder(0,px(3),0,0,marker);
            var inner=BorderFactory.createCompoundBorder(stripe,BorderFactory.createEmptyBorder(px(5),px(4),px(5),px(7)));
            label.setBorder(BorderFactory.createCompoundBorder(label.getBorder(),inner));
            return label;
        });
        var detail=new JTextArea();detail.setName("diagnosticDetails");detail.setEditable(false);detail.setLineWrap(true);detail.setWrapStyleWord(true);detail.setRows(4);
        detail.getAccessibleContext().setAccessibleName("Selected diagnostic details");
        var open=new JButton("Open");open.setName("diagnosticOpenAction");
        open.getAccessibleContext().setAccessibleDescription("Open the selected subsystem's recovery action.");
        var copy=new JButton("Copy report");copy.setName("diagnosticCopy");
        copy.setToolTipText("Copy sanitized diagnostic report without source, paths or credentials.");
        copy.getAccessibleContext().setAccessibleName("Copy sanitized diagnostic report");
        var refresh=new JButton("Refresh");refresh.setName("diagnosticRefresh");
        refresh.getAccessibleContext().setAccessibleName("Refresh diagnostic status");
        Runnable describe=()->{
            var row=list.getSelectedValue();
            String content=row==null?"Select a subsystem.":row.area()+"\n"+row.state()+"\n"+row.detail();
            if(!content.equals(detail.getText())){detail.setText(content);detail.setCaretPosition(0);}
            open.setText(row==null?"Open":row.action());open.setEnabled(row!=null&&row.open()!=null);
        };
        Runnable populate=()->{
            var rows=snapshot(e);int index=list.getSelectedIndex();
            if(model.size()!=rows.size()){
                model.clear();rows.forEach(model::addElement);list.setSelectedIndex(Math.max(0,Math.min(index,rows.size()-1)));
            }else for(int i=0;i<rows.size();i++){
                var old=model.get(i);var row=rows.get(i);
                if(!old.state().equals(row.state())||!old.detail().equals(row.detail())||(old.open()==null)!=(row.open()==null))model.set(i,row);
            }
            describe.run();
        };
        list.addListSelectionListener(event->{if(!event.getValueIsAdjusting())describe.run();});
        open.addActionListener(event->{var row=list.getSelectedValue();if(row!=null&&row.open()!=null){dialog.dispose();row.open().run();}});
        copy.addActionListener(event->{try{copyReport.accept(report(snapshot(e)));}catch(IllegalStateException|SecurityException unavailable){Toolkit.getDefaultToolkit().beep();}});
        list.getInputMap(JComponent.WHEN_FOCUSED).put(KeyStroke.getKeyStroke("ENTER"),"openDiagnostic");
        list.getActionMap().put("openDiagnostic",new AbstractAction(){@Override public void actionPerformed(java.awt.event.ActionEvent event){if(open.isEnabled())open.doClick();}});
        var root=dialog.getRootPane();
        root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke("ESCAPE"),"closeDiagnostics");
        root.getActionMap().put("closeDiagnostics",new AbstractAction(){@Override public void actionPerformed(java.awt.event.ActionEvent event){dialog.dispose();}});
        Runnable checkJava=()->{
            var doc=e.current();if(doc!=null&&"java".equalsIgnoreCase(doc.language)&&doc.server!=null&&doc.server.connectionGeneration()>=0)
                doc.server.javaProjectLevel(doc.area.getText()).whenCompleteAsync((result,error)->{if(dialog.isDisplayable())populate.run();},SwingUtilities::invokeLater);
        };
        refresh.addActionListener(event->{populate.run();checkJava.run();});
        var compact=new JPanel(new GridLayout(1,2,px(6),0));compact.add(refresh);compact.add(copy);
        var buttons=new JPanel(new BorderLayout(0,px(6)));buttons.add(compact,BorderLayout.NORTH);buttons.add(open,BorderLayout.SOUTH);
        var body=new JPanel(new BorderLayout(px(8),px(8)));body.setBorder(BorderFactory.createEmptyBorder(px(12),px(12),px(12),px(12)));body.add(new JScrollPane(list),BorderLayout.CENTER);
        var bottom=new JPanel(new BorderLayout(0,px(8)));bottom.add(new JScrollPane(detail),BorderLayout.CENTER);bottom.add(buttons,BorderLayout.SOUTH);body.add(bottom,BorderLayout.SOUTH);
        dialog.add(body);
        var gc=e.getGraphicsConfiguration();
        Rectangle bounds=new Rectangle(gc.getBounds());
        Insets insets=Toolkit.getDefaultToolkit().getScreenInsets(gc);
        bounds.x+=insets.left;bounds.y+=insets.top;
        bounds.width-=insets.left+insets.right;bounds.height-=insets.top+insets.bottom;
        int width=Math.max(1,bounds.width-px(12)),height=Math.max(1,bounds.height-px(12));
        dialog.setMinimumSize(new Dimension(Math.min(px(350),width),Math.min(px(340),height)));
        dialog.setSize(Math.min(px(690),width),Math.min(px(440),height));dialog.setLocationRelativeTo(e);
        dialog.setLocation(Math.clamp(dialog.getX(),bounds.x,bounds.x+Math.max(0,bounds.width-dialog.getWidth())),
                Math.clamp(dialog.getY(),bounds.y,bounds.y+Math.max(0,bounds.height-dialog.getHeight())));
        populate.run();
        var timer=new Timer(750,event->populate.run());dialog.addWindowListener(new java.awt.event.WindowAdapter(){@Override public void windowClosed(java.awt.event.WindowEvent event){timer.stop();}});timer.start();dialog.setVisible(true);list.requestFocusInWindow();checkJava.run();
    }
}