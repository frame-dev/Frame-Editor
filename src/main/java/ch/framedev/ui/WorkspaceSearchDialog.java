package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;
import javax.swing.*;
import javax.swing.event.*;
import javax.swing.table.*;
import java.awt.*;
import java.awt.event.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;

/** Dockable project search with explicit, owned before/after review. All reads and matching are background work. */
final class WorkspaceSearchDialog {
    private final Editor editor;private final Path selectedProject;
    static final String TITLE="Find in project";
    private final JPanel content=new JPanel(new BorderLayout(0,px(8)));
    private final JTextField query=new JTextField(12),includes=new JTextField(9),excludes=new JTextField(9);
    private final JTextArea replacement=new JTextArea(2,12);
    private final JCheckBox matchCase=new JCheckBox("Match case",true),wholeWord=new JCheckBox("Whole word"),regex=new JCheckBox("Regex");
    private final JSpinner maxMatches=new JSpinner(new SpinnerNumberModel(1000,1,WorkspaceSearch.MAX_MATCHES,100));
    private final JSpinner maxFileKiB=new JSpinner(new SpinnerNumberModel(4096,1,4096,256));
    private final JSpinner maxFiles=new JSpinner(new SpinnerNumberModel(100_000,1,WorkspaceSearch.MAX_FILES,1000));
    private final JLabel information=new JLabel("Search UTF-8 project files, including unsaved named tabs.");
    private final JLabel choices=new JLabel("0 matches selected");
    private final Results model=new Results();private final JTable table=new JTable(model);
    private final JButton find=new JButton("Search"),cancel=new JButton("Cancel search"),review=new JButton("Review selected replacements");
    private final javax.swing.Timer timer=new javax.swing.Timer(80,event->tick());
    private Run active;private WorkspaceSearch.Options options;private Path scope;
    private JDialog reviewDialog;private Thread reviewWorker;private long reviewVersion;private boolean closed;
    private static final class Run {
        final WorkspaceSearch.Options options;final AtomicBoolean cancelled=new AtomicBoolean();
        final ConcurrentLinkedQueue<WorkspaceSearch.FileResult> queue=new ConcurrentLinkedQueue<>();
        volatile WorkspaceSearch.Summary summary;volatile Throwable error;volatile Path root;volatile boolean done;Thread worker;
        Run(WorkspaceSearch.Options options){this.options=options;}
        boolean cancelled(){return cancelled.get()||Thread.currentThread().isInterrupted();}
        void stop(){cancelled.set(true);if(worker!=null)worker.interrupt();}
    }
    private record Row(WorkspaceSearch.FileResult file,WorkspaceSearch.Match match,boolean chosen){}

    WorkspaceSearchDialog(Editor editor,Path project){
        this.editor=editor;this.selectedProject=project;
        content.setName("workspaceSearch");
        content.getAccessibleContext().setAccessibleName("Find and replace in project");
        query.setName("workspaceSearchQuery");replacement.setName("workspaceSearchReplacement");
        query.getAccessibleContext().setAccessibleName("Find in project");
        replacement.getAccessibleContext().setAccessibleName("Replace in project");
        includes.setName("workspaceSearchIncludes");excludes.setName("workspaceSearchExcludes");
        matchCase.setName("workspaceSearchCase");wholeWord.setName("workspaceSearchWord");regex.setName("workspaceSearchRegex");
        maxMatches.setName("workspaceSearchMatchLimit");maxFileKiB.setName("workspaceSearchFileLimit");maxFiles.setName("workspaceSearchScanLimit");
        table.setName("workspaceSearchResults");review.setName("workspaceSearchReview");information.setName("workspaceSearchStatus");
        table.getAccessibleContext().setAccessibleName("Project search results");
        review.getAccessibleContext().setAccessibleName("Review selected replacements");
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);table.setRowHeight(px(26));
        table.getColumnModel().getColumn(0).setMaxWidth(px(55));table.getColumnModel().getColumn(1).setPreferredWidth(px(220));
        table.getColumnModel().getColumn(2).setPreferredWidth(px(72));table.getColumnModel().getColumn(2).setMaxWidth(px(105));
        table.getColumnModel().getColumn(3).setPreferredWidth(px(380));
        table.setDefaultRenderer(String.class,new DefaultTableCellRenderer(){
            @Override public Component getTableCellRendererComponent(JTable owner,Object value,boolean selected,boolean focus,int row,int col){
                putClientProperty("html.disable",Boolean.TRUE);
                super.getTableCellRendererComponent(owner,value,selected,focus,row,col);
                Row result=model.rows.get(row);setToolTipText(result.file().replacementProblem()==null?null:result.file().replacementProblem());
                return this;
            }
        });
        information.putClientProperty("html.disable",Boolean.TRUE);
        choices.putClientProperty("html.disable",Boolean.TRUE);
        if(editor.current()!=null&&editor.current().area.getSelectedText()!=null)query.setText(editor.current().area.getSelectedText());
        includes.putClientProperty("JTextField.placeholderText","e.g. *.java;*.kt");
        excludes.putClientProperty("JTextField.placeholderText","e.g. generated;*.log");
        replacement.setLineWrap(true);replacement.setWrapStyleWord(false);
        var fields=new JPanel(new BorderLayout(0,px(5)));
        var basic=new JPanel(new GridBagLayout());
        row(basic,0,"Find",query);
        row(basic,1,"Replace with",new JScrollPane(replacement));
        var flags=new JPanel(new GridLayout(0,1));flags.add(matchCase);flags.add(wholeWord);flags.add(regex);
        var advanced=new JPanel(new GridBagLayout());
        row(advanced,0,"Include globs (;)",includes);row(advanced,1,"Exclude globs (;)",excludes);
        row(advanced,2,"Max matches",maxMatches);row(advanced,3,"Max file KiB",maxFileKiB);row(advanced,4,"Max files",maxFiles);
        var optionsPanel=new JPanel(new BorderLayout(0,px(4)));
        optionsPanel.add(flags,BorderLayout.NORTH);optionsPanel.add(advanced,BorderLayout.CENTER);
        var optionsToggle=new JToggleButton("Search options");
        optionsPanel.setVisible(false);
        optionsToggle.addActionListener(event->{optionsPanel.setVisible(optionsToggle.isSelected());content.revalidate();content.repaint();});
        var optionsBlock=new JPanel(new BorderLayout(0,px(4)));
        optionsBlock.add(optionsToggle,BorderLayout.NORTH);optionsBlock.add(optionsPanel,BorderLayout.CENTER);
        fields.add(basic,BorderLayout.NORTH);fields.add(optionsBlock,BorderLayout.CENTER);
        var controls=new JPanel(new GridLayout(1,2,px(4),0));controls.add(find);controls.add(cancel);
        // Search and cancel stay visible while advanced options scroll.
        optionsToggle.setToolTipText("Match options, file filters and limits. Common dependency/build directories are always excluded.");
        var rootLabel=new JLabel("Project: "+(project.getFileName()==null?project:project.getFileName()));rootLabel.putClientProperty("html.disable",Boolean.TRUE);
        rootLabel.setToolTipText(project.toString());
        var top=new FormPanel();top.add(rootLabel,BorderLayout.NORTH);top.add(fields,BorderLayout.CENTER);
        // Scroll the form separately so expanded filters never consume the whole
        // dock; results keep their own scrollbars and model at every dock width.
        var formScroll=new JScrollPane(top,JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,JScrollPane.HORIZONTAL_SCROLLBAR_NEVER);
        formScroll.setBorder(BorderFactory.createEmptyBorder());
        formScroll.setPreferredSize(new Dimension(px(240),px(170)));
        formScroll.setMinimumSize(new Dimension(px(80),px(65)));
        formScroll.getVerticalScrollBar().setUnitIncrement(px(16));
        var bottom=new JPanel(new BorderLayout(0,px(5)));
        var buttons=new JPanel(new GridLayout(0,2,px(4),px(4)));
        buttons.add(ProjectTools.button("Select all",()->model.chooseAll(true)));
        buttons.add(ProjectTools.button("Clear all",()->model.chooseAll(false)));
        buttons.add(ProjectTools.button("Select file",()->chooseFile(true)));
        buttons.add(ProjectTools.button("Clear file",()->chooseFile(false)));
        var reviewControls=new JPanel(new BorderLayout(0,px(4)));reviewControls.add(review,BorderLayout.NORTH);reviewControls.add(choices,BorderLayout.SOUTH);
        bottom.add(buttons,BorderLayout.NORTH);bottom.add(reviewControls,BorderLayout.CENTER);bottom.add(information,BorderLayout.SOUTH);
        information.addPropertyChangeListener("text",event->information.setToolTipText(information.getText()));
        information.setToolTipText(information.getText());
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.getColumnModel().getColumn(0).setPreferredWidth(px(42));
        table.getColumnModel().getColumn(1).setPreferredWidth(px(145));
        table.getColumnModel().getColumn(2).setPreferredWidth(px(70));
        var resultScroll=new JScrollPane(table);
        resultScroll.setMinimumSize(new Dimension(px(85),px(48)));
        var form=new JPanel(new BorderLayout(0,px(4)));form.add(formScroll,BorderLayout.CENTER);form.add(controls,BorderLayout.SOUTH);
        var split=new JSplitPane(JSplitPane.VERTICAL_SPLIT,form,resultScroll);
        split.setResizeWeight(0);split.setContinuousLayout(true);split.setDividerLocation(px(218));
        split.setBorder(BorderFactory.createEmptyBorder());
        content.setBorder(BorderFactory.createEmptyBorder(px(8),px(8),px(8),px(8)));
        content.add(split,BorderLayout.CENTER);content.add(bottom,BorderLayout.SOUTH);
        content.setMinimumSize(new Dimension(px(90),px(110)));
        find.addActionListener(event->search());query.addActionListener(event->search());cancel.addActionListener(event->cancelSearch());
        review.addActionListener(event->prepareReview());
        table.addMouseListener(new MouseAdapter(){@Override public void mouseClicked(MouseEvent event){if(event.getClickCount()==2&&table.columnAtPoint(event.getPoint())!=0)navigate();}});
        table.getInputMap().put(KeyStroke.getKeyStroke("ENTER"),"openMatch");
        table.getActionMap().put("openMatch",new AbstractAction(){@Override public void actionPerformed(ActionEvent event){navigate();}});
        for(JTextField field:List.of(query,includes,excludes))listen(field.getDocument(),this::invalidate);
        listen(replacement.getDocument(),this::invalidateReview);
        for(JCheckBox box:List.of(matchCase,wholeWord,regex))box.addActionListener(event->invalidate());
        for(JSpinner spinner:List.of(maxMatches,maxFileKiB,maxFiles))spinner.addChangeListener(event->invalidate());
        content.registerKeyboardAction(event->close(),KeyStroke.getKeyStroke("ESCAPE"),JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        updateControls();
    }
    // Runtime-only Swing component; Frame persists data, not the live component graph.
    @SuppressWarnings("serial")
    private static final class FormPanel extends JPanel implements Scrollable {
        FormPanel(){super(new BorderLayout(0,px(6)));}
        public Dimension getPreferredScrollableViewportSize(){return getPreferredSize();}
        public boolean getScrollableTracksViewportWidth(){return true;}
        public boolean getScrollableTracksViewportHeight(){return false;}
        public int getScrollableUnitIncrement(Rectangle visible,int orientation,int direction){return px(16);}
        public int getScrollableBlockIncrement(Rectangle visible,int orientation,int direction){return Math.max(px(16),visible.height-px(16));}
    }
    private static void row(JPanel panel,int row,String label,JComponent field){
        var left=new GridBagConstraints();left.gridx=0;left.gridy=row*2;left.anchor=GridBagConstraints.LINE_START;
                left.insets=new Insets(px(1),0,px(2),0);
        var title=new JLabel(label);
        var target=field instanceof JScrollPane scroll&&scroll.getViewport().getView() instanceof JComponent view?view:field;
        title.setLabelFor(target);
        if(target.getAccessibleContext()!=null&&target.getAccessibleContext().getAccessibleName()==null)target.getAccessibleContext().setAccessibleName(label);
        panel.add(title,left);
        var right=new GridBagConstraints();right.gridx=0;right.gridy=row*2+1;right.weightx=1;right.fill=GridBagConstraints.HORIZONTAL;
        right.insets=new Insets(0,0,px(3),0);panel.add(field,right);
    }
    private static void listen(javax.swing.text.Document doc,Runnable action){
        doc.addDocumentListener(new DocumentListener(){
            public void insertUpdate(DocumentEvent e){action.run();}public void removeUpdate(DocumentEvent e){action.run();}public void changedUpdate(DocumentEvent e){}
        });
    }
    JPanel component(){return content;}
    boolean visibleFor(Path project){return !closed&&editor.terminals.docks.contains(content)&&Objects.equals(project,selectedProject);}
    void show(){var docks=editor.terminals.docks;docks.onHide(content,this::close);docks.show(TITLE,content,DockManager.Position.LEFT);timer.start();query.requestFocusInWindow();}
    private boolean valid(){return !closed&&editor.terminals.docks.contains(content)&&editor.isDisplayable()&&Objects.equals(selectedProject,editor.selectedProjectDirectory());}
    void close(){
        if(closed)return;closed=true;timer.stop();
        if(active!=null){active.stop();active=null;}invalidateReview();model.clear();if(editor.terminals.docks.contains(content))editor.terminals.docks.removeTitle(TITLE);
    }
    private void updateControls(){
        boolean searching=active!=null;
        cancel.setEnabled(searching);find.setEnabled(!searching);
        int selected=model.selectedCount();
        choices.setText(selected+" of "+model.rows.size()+" matches selected");
        review.setEnabled(!searching&&options!=null&&scope!=null&&selected>0&&reviewWorker==null&&reviewDialog==null);
    }
    private void invalidateReview(){
        reviewVersion++;
        if(reviewWorker!=null){reviewWorker.interrupt();reviewWorker=null;}
        if(reviewDialog!=null){var old=reviewDialog;reviewDialog=null;old.dispose();}
        updateControls();
    }
    private void invalidate(){
        if(active!=null){active.stop();active=null;}options=null;scope=null;invalidateReview();model.clear();
        information.setText("Search settings changed. Search again.");updateControls();
    }
    private void search(){
        invalidate();
        if(!valid())return;
        WorkspaceSearch.Options next;
        try{
            maxMatches.commitEdit();maxFileKiB.commitEdit();maxFiles.commitEdit();
            next=new WorkspaceSearch.Options(query.getText(),matchCase.isSelected(),wholeWord.isSelected(),regex.isSelected(),includes.getText(),excludes.getText(),
                    (Integer)maxMatches.getValue(),(Integer)maxFileKiB.getValue()*1024,(Integer)maxFiles.getValue());
            WorkspaceSearch.validate(next);
        }catch(Exception error){information.setText("Invalid search: "+error.getMessage());return;}
        catch(StackOverflowError error){information.setText("Expression is too deeply nested.");return;}
        var snapshots=WorkspaceReplace.snapshot(editor,next.maxFileBytes());
        Run run=new Run(next);active=run;information.setText("Searching…");updateControls();
        run.worker=Thread.startVirtualThread(()->{
            try{run.root=selectedProject.toRealPath();run.summary=WorkspaceSearch.scan(run.root,next,snapshots,run::cancelled,run.queue::add);}
            catch(Exception error){run.error=error;}
            finally{run.done=true;}
        });
    }
    private void drain(Run run){
        if(run.root!=null)scope=run.root;
        var files=new ArrayList<WorkspaceSearch.FileResult>();
        for(WorkspaceSearch.FileResult result;(result=run.queue.poll())!=null;)files.add(result);
        if(!files.isEmpty()){
            model.append(files);
            information.setText("Searching… "+model.rows.size()+" matches in "+model.fileCount+" files");
        }
    }
    private void tick(){
        if(!valid()){close();return;}
        Run run=active;if(run==null)return;drain(run);
        if(run.done){
            drain(run);active=null;options=run.options;
            if(run.error!=null)information.setText("Search stopped: "+run.error.getMessage()+" ("+model.rows.size()+" partial matches)");
            else if(run.summary!=null){
                var s=run.summary;
                information.setText((s.cancelled()?"Cancelled. ":s.limited()?"Limit reached; results are partial. ":"")
                        +s.matches()+" matches in "+s.files()+" files · "+s.searched()+" searched · "+s.skipped()+" unreadable/binary/oversize");
            }
            updateControls();
        }
    }
    private void cancelSearch(){
        Run run=active;if(run==null)return;run.stop();drain(run);active=null;options=run.options;run.queue.clear();
        information.setText("Cancelled. "+model.rows.size()+" partial matches in "+model.fileCount+" files.");
        updateControls();
    }
    private void navigate(){
        int row=table.getSelectedRow();if(row<0||!valid())return;Row hit=model.rows.get(row);
        editor.project.go(hit.file().path(),hit.match().line(),hit.match().column());
    }
    private void chooseFile(boolean selected){
        int row=table.getSelectedRow();if(row>=0)model.chooseFile(model.rows.get(row).file().path(),selected);
    }
    private List<WorkspaceSearch.Selection> selection(){
        var byFile=new LinkedHashMap<Path,WorkspaceSearch.FileResult>();var indices=new LinkedHashMap<Path,Set<Integer>>();
        for(Row row:model.rows)if(row.chosen()){
            byFile.putIfAbsent(row.file().path(),row.file());indices.computeIfAbsent(row.file().path(),ignored->new LinkedHashSet<>()).add(row.match().index());
        }
        return byFile.entrySet().stream().map(entry->new WorkspaceSearch.Selection(entry.getValue(),indices.get(entry.getKey()))).toList();
    }
    private void prepareReview(){
        if(!valid()||active!=null||options==null||scope==null)return;
        var selected=selection();if(selected.isEmpty())return;
        var search=options;var root=scope;String value=replacement.getText();
        long generation=++reviewVersion;
        information.setText("Preparing exact before/after review…");
        reviewWorker=Thread.startVirtualThread(()->{
            try{
                var plan=WorkspaceSearch.plan(root,search,value,selected,()->Thread.currentThread().isInterrupted());
                WorkspaceSearch.verifyDisk(plan,()->Thread.currentThread().isInterrupted());
                SwingUtilities.invokeLater(()->{
                    if(!valid()||generation!=reviewVersion)return;
                    reviewWorker=null;
                    try{WorkspaceReplace.verifyBuffers(editor,selectedProject,plan);showReview(plan,generation);}
                    catch(Exception error){information.setText("Review blocked: "+error.getMessage());updateControls();}
                });
            }catch(Exception error){
                SwingUtilities.invokeLater(()->{if(valid()&&generation==reviewVersion){reviewWorker=null;information.setText("Review blocked: "+error.getMessage());updateControls();}});
            }
        });
        updateControls();
    }
    private void showReview(WorkspaceSearch.Plan plan,long generation){
        var window=new JDialog(editor,"Review selected replacements",false);reviewDialog=window;
        window.setName("workspaceReplacePreview");window.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        var files=new JList<>(plan.targets().stream().map(target->plan.root().relativize(target.file().path())+" ("+target.edits().size()+")").toArray(String[]::new));
        files.setName("workspaceReplaceFiles");files.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        files.setCellRenderer(new DefaultListCellRenderer(){public Component getListCellRendererComponent(JList<?> l,Object v,int i,boolean selected,boolean focus){putClientProperty("html.disable",true);return super.getListCellRendererComponent(l,v,i,selected,focus);}});
        var before=area("workspaceReplaceBefore");var after=area("workspaceReplaceAfter");
        var compare=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,column("Before",before),column("After",after));compare.setResizeWeight(0.5);
        var split=new JSplitPane(JSplitPane.HORIZONTAL_SPLIT,new JScrollPane(files),compare);split.setResizeWeight(0.22);
        files.addListSelectionListener(event->{
            int i=files.getSelectedIndex();if(i<0)return;
            var target=plan.targets().get(i);before.setText(target.file().before());after.setText(target.after());
            int first=target.edits().getFirst().start();before.setCaretPosition(Math.min(first,before.getDocument().getLength()));after.setCaretPosition(Math.min(first,after.getDocument().getLength()));
            highlightChanges(before,after,target);
        });
        var notice=new JLabel(plan.count()+" replacements in "+plan.targets().size()+" files. Applies to unsaved tabs only; no disk files are written.");
        notice.setName("workspaceReplaceStatus");notice.putClientProperty("html.disable",true);
        var apply=new JButton("Apply to editor tabs");apply.setName("workspaceReplaceApply");
        var close=new JButton("Cancel");close.addActionListener(event->invalidateReview());
        apply.addActionListener(event->{
            if(!valid()||reviewDialog!=window||generation!=reviewVersion)return;
            apply.setEnabled(false);notice.setText("Rechecking exact disk and buffer versions…");
            reviewWorker=Thread.startVirtualThread(()->{
                try{
                    if(!selectedProject.toRealPath().equals(plan.root()))throw new java.io.IOException("Project directory changed");
                    WorkspaceSearch.verifyDisk(plan,()->Thread.currentThread().isInterrupted());
                    SwingUtilities.invokeLater(()->{
                        if(!valid()||reviewDialog!=window||generation!=reviewVersion)return;
                        reviewWorker=null;
                        try{int count=WorkspaceReplace.apply(editor,selectedProject,plan);invalidate();information.setText(count+" replacements applied to unsaved tabs. Save explicitly when ready.");}
                        catch(Exception error){notice.setText("Apply blocked: "+error.getMessage());}
                    });
                }catch(Exception error){
                    SwingUtilities.invokeLater(()->{if(valid()&&reviewDialog==window&&generation==reviewVersion){reviewWorker=null;notice.setText("Apply blocked: "+error.getMessage());}});
                }
            });
        });
        var buttons=new JPanel(new FlowLayout(FlowLayout.RIGHT));buttons.add(close);buttons.add(apply);
        var panel=new JPanel(new BorderLayout(px(8),px(8)));panel.setBorder(BorderFactory.createEmptyBorder(px(12),px(12),px(12),px(12)));
        panel.add(notice,BorderLayout.NORTH);panel.add(split,BorderLayout.CENTER);panel.add(buttons,BorderLayout.SOUTH);
        window.setContentPane(panel);editor.config.theme.paintToolPanel(panel);
        // Install the first document and its change highlights only after the
        // detached component delegates receive the current look and feel.
        files.setSelectedIndex(0);
        // A later palette switch can replace the text component highlighters.
        // Recompute from the current immutable review target, not stale offsets
        // or the old delegate's painter; wait until both areas have new colors.
        java.beans.PropertyChangeListener refreshHighlights=event->SwingUtilities.invokeLater(()->{
            if(reviewDialog!=window||!window.isDisplayable())return;
            int selected=files.getSelectedIndex();
            if(selected>=0)highlightChanges(before,after,plan.targets().get(selected));
        });
        before.addPropertyChangeListener("UI",refreshHighlights);
        after.addPropertyChangeListener("UI",refreshHighlights);
        window.setSize(px(940),px(540));window.setLocationRelativeTo(editor);
        window.addWindowListener(new WindowAdapter(){@Override public void windowClosed(WindowEvent event){if(reviewDialog==window)invalidateReview();}});
        window.getRootPane().registerKeyboardAction(event->invalidateReview(),KeyStroke.getKeyStroke("ESCAPE"),JComponent.WHEN_IN_FOCUSED_WINDOW);
        window.setVisible(true);information.setText("Review the selected changes before applying.");updateControls();
    }
    private static void highlightChanges(JTextArea before,JTextArea after,WorkspaceSearch.Target target){
        before.getHighlighter().removeAllHighlights();after.getHighlighter().removeAllHighlights();
        var removed=new javax.swing.text.DefaultHighlighter.DefaultHighlightPainter(tint(before.getBackground(),new Color(210,80,80)));
        var inserted=new javax.swing.text.DefaultHighlighter.DefaultHighlightPainter(tint(after.getBackground(),new Color(70,170,100)));
        int delta=0;
        for(var edit:target.edits()){
            try{
                if(edit.end()>edit.start())before.getHighlighter().addHighlight(edit.start(),edit.end(),removed);
                if(!edit.replacement().isEmpty())after.getHighlighter().addHighlight(edit.start()+delta,edit.start()+delta+edit.replacement().length(),inserted);
            }catch(javax.swing.text.BadLocationException impossible){throw new IllegalStateException("Invalid reviewed highlight",impossible);}
            delta+=edit.replacement().length()-(edit.end()-edit.start());
        }
    }
    private static Color tint(Color base,Color change){
        return new Color((base.getRed()*68+change.getRed()*32)/100,(base.getGreen()*68+change.getGreen()*32)/100,(base.getBlue()*68+change.getBlue()*32)/100);
    }
    private static JTextArea area(String name){
        var area=new JTextArea();area.setName(name);area.setEditable(false);area.setFont(new Font(Font.MONOSPACED,Font.PLAIN,px(13)));return area;
    }
    private static JPanel column(String label,JTextArea area){var panel=new JPanel(new BorderLayout());panel.add(new JLabel(label),BorderLayout.NORTH);panel.add(new JScrollPane(area),BorderLayout.CENTER);return panel;}

    // Runtime-only Swing component; Frame persists data, not the live component graph.
    @SuppressWarnings("serial")
    private final class Results extends AbstractTableModel{
        final ArrayList<Row> rows=new ArrayList<>();int fileCount;
        public int getRowCount(){return rows.size();}public int getColumnCount(){return 4;}
        public String getColumnName(int column){return switch(column){case 0->"Use";case 1->"File";case 2->"Line:Col";default->"Match excerpt";};}
        public Class<?> getColumnClass(int column){return column==0?Boolean.class:String.class;}
        public Object getValueAt(int row,int col){
            Row item=rows.get(row);return switch(col){
                case 0->item.chosen();
                case 1->(scope==null?item.file().path():scope.relativize(item.file().path())).toString()+(item.file().replaceable()?"":" [search only]");
                case 2->(item.match().line()+1)+":"+(item.match().column()+1);
                default->item.match().excerpt();
            };
        }
        public boolean isCellEditable(int row,int column){return column==0&&rows.get(row).file().replaceable();}
        public void setValueAt(Object value,int row,int col){
            if(!isCellEditable(row,col))return;Row old=rows.get(row);rows.set(row,new Row(old.file(),old.match(),Boolean.TRUE.equals(value)));
            fireTableRowsUpdated(row,row);invalidateReview();
        }
        void clear(){rows.clear();fileCount=0;fireTableDataChanged();updateControls();}
        void append(List<WorkspaceSearch.FileResult> added){
            int start=rows.size();for(var file:added){fileCount++;for(var match:file.matches())rows.add(new Row(file,match,file.replaceable()));}
            if(rows.size()>start)fireTableRowsInserted(start,rows.size()-1);updateControls();
        }
        int selectedCount(){return (int)rows.stream().filter(Row::chosen).count();}
        void chooseAll(boolean chosen){
            for(int i=0;i<rows.size();i++){Row old=rows.get(i);rows.set(i,new Row(old.file(),old.match(),chosen&&old.file().replaceable()));}
            fireTableDataChanged();invalidateReview();
        }
        void chooseFile(Path file,boolean chosen){
            for(int i=0;i<rows.size();i++){Row old=rows.get(i);if(old.file().path().equals(file))rows.set(i,new Row(old.file(),old.match(),chosen&&old.file().replaceable()));}
            fireTableDataChanged();invalidateReview();
        }
    }
}
