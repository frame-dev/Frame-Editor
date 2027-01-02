package ch.framedev.ui;

import javax.swing.*;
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
        for(Window window:e.getOwnedWindows())if(window instanceof JDialog d&&"workbenchDiagnostics".equals(d.getName())&&d.isDisplayable()){d.toFront();return;}
        var dialog=new JDialog(e,"Diagnostics and status",false);
        dialog.setName("workbenchDiagnostics");dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        var model=new DefaultListModel<Row>();var list=new JList<>(model);list.setName("diagnosticAreas");list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setCellRenderer((component,row,index,selected,focus)->new DefaultListCellRenderer().getListCellRendererComponent(component,row.area()+"  |  "+row.state(),index,selected,focus));
        var detail=new JTextArea();detail.setName("diagnosticDetails");detail.setEditable(false);detail.setLineWrap(true);detail.setWrapStyleWord(true);detail.setRows(4);
        var open=new JButton("Open");open.setName("diagnosticOpenAction");
        var copy=new JButton("Copy sanitized report");copy.setName("diagnosticCopy");
        var refresh=new JButton("Refresh");refresh.setName("diagnosticRefresh");
        Runnable describe=()->{var row=list.getSelectedValue();detail.setText(row==null?"Select a subsystem.":row.area()+"\n"+row.state()+"\n"+row.detail());detail.setCaretPosition(0);open.setText(row==null?"Open":row.action());open.setEnabled(row!=null&&row.open()!=null);};
        Runnable populate=()->{var rows=snapshot(e);int index=list.getSelectedIndex();
            boolean changed=model.size()!=rows.size();for(int i=0;!changed&&i<rows.size();i++)changed=!model.get(i).state().equals(rows.get(i).state())||!model.get(i).detail().equals(rows.get(i).detail())||(model.get(i).open()==null)!=(rows.get(i).open()==null);
            if(changed){model.clear();rows.forEach(model::addElement);list.setSelectedIndex(Math.max(0,Math.min(index,rows.size()-1)));}describe.run();};
        list.addListSelectionListener(event->describe.run());
        open.addActionListener(event->{var row=list.getSelectedValue();if(row!=null&&row.open()!=null){dialog.dispose();row.open().run();}});
        copy.addActionListener(event->{try{Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(report(snapshot(e))),null);}catch(IllegalStateException|SecurityException unavailable){Toolkit.getDefaultToolkit().beep();}});
        Runnable checkJava=()->{
            var doc=e.current();if(doc!=null&&"java".equalsIgnoreCase(doc.language)&&doc.server!=null&&doc.server.connectionGeneration()>=0)
                doc.server.javaProjectLevel(doc.area.getText()).whenCompleteAsync((result,error)->{if(dialog.isDisplayable())populate.run();},SwingUtilities::invokeLater);
        };
        refresh.addActionListener(event->{populate.run();checkJava.run();});
        var buttons=new JPanel(new FlowLayout(FlowLayout.RIGHT));buttons.add(refresh);buttons.add(copy);buttons.add(open);
        var body=new JPanel(new BorderLayout(8,8));body.setBorder(BorderFactory.createEmptyBorder(12,12,12,12));body.add(new JScrollPane(list),BorderLayout.CENTER);
        var bottom=new JPanel(new BorderLayout(0,8));bottom.add(new JScrollPane(detail),BorderLayout.CENTER);bottom.add(buttons,BorderLayout.SOUTH);body.add(bottom,BorderLayout.SOUTH);
        dialog.add(body);dialog.setSize(690,440);dialog.setLocationRelativeTo(e);populate.run();
        var timer=new Timer(750,event->populate.run());dialog.addWindowListener(new java.awt.event.WindowAdapter(){@Override public void windowClosed(java.awt.event.WindowEvent event){timer.stop();}});timer.start();dialog.setVisible(true);checkJava.run();
    }
}
