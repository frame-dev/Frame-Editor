package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import java.awt.*;
import java.awt.event.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.List;
import javax.swing.*;
import javax.swing.text.SimpleAttributeSet;
import javax.swing.text.StyleConstants;

final class Git {
    private final Editor e;
    private final Path project;
    private Path root;
    private final JPanel panel = new JPanel(new BorderLayout(4, 4));
    private final JLabel state = new JLabel("Git");
    private final DefaultListModel<GitData.Change> changes = new DefaultListModel<>();
    private final DefaultListModel<GitData.Commit> commits = new DefaultListModel<>();
    private final JList<GitData.Change> changeList = new JList<>(changes);
    private final JList<GitData.Commit> historyList = new JList<>(commits);
    private final JTextPane diff = new JTextPane(){
        @Override public void updateUI(){super.updateUI();scheduleThemeRefresh();}
    };
    private final JTabbedPane sections = new JTabbedPane();
    private final JButton commit, stage, active, merge, open, unstage, applyHunk, cancel;
    private final JComboBox<String> filter=new JComboBox<>(new String[]{"All changes","Staged","Working tree","Untracked","Conflicts"});
    private final JTextField historyFilter=new JTextField(12),authorFilter=new JTextField(10),fromFilter=new JTextField(10),toFilter=new JTextField(10);
    private final JLabel historyStatus=new JLabel();
    private final JTree changeTree=new JTree();
    private final JToggleButton treeToggle=new JToggleButton("Tree");
    private final JPanel changeCards=new JPanel(new CardLayout());
    private record TreeFile(GitData.Change change,GitData.Side side,String label){@Override public String toString(){return label;}}
    private final JComboBox<GitData.Side> side=new JComboBox<>(GitData.Side.values());
    private final JComboBox<GitData.Hunk> hunks=new JComboBox<>();
    private final JCheckBox whitespace=new JCheckBox("Ignore whitespace"), splitView=new JCheckBox("Side by side");
    private final JTable paired=new JTable();
    private final JPanel diffCards=new JPanel(new CardLayout());
    private List<GitData.Change> allChanges=List.of();
    private List<GitData.Commit> allCommits=List.of();
    private GitData.Patch reviewed;
    private GitDiffSyntax.View rendered;
    private boolean themeQueued;
    private Thread refreshTask,diffTask;
    private final java.util.Set<Thread> readWorkers=java.util.concurrent.ConcurrentHashMap.newKeySet();
    private boolean updating,mutating;
    private long version, diffVersion;

    Git(Editor e) {
        this.e = e;
        project = e.projectDirectory();
        var north = new JPanel(new BorderLayout());
        state.setName("git-status");
        state.setBorder(BorderFactory.createEmptyBorder(px(4), px(8), px(2), px(8)));
        north.add(state, BorderLayout.NORTH);
        var refreshButton=ProjectTools.button("Refresh",this::refresh);
        refreshButton.setName("git-refresh-button");refreshButton.setIcon(new Glyph("refresh",14));refreshButton.setToolTipText("Refresh Git (Alt+R)");
        refreshButton.getAccessibleContext().setAccessibleName("Refresh Git");
        var branchesButton=ProjectTools.button("Branches / Remote",this::branchDialog);
        branchesButton.setName("git-branches-button");branchesButton.setIcon(new Glyph("git",14));branchesButton.setToolTipText("Branches / Remote");
        branchesButton.getAccessibleContext().setAccessibleName("Branches / Remote");
        cancel=ProjectTools.button("Cancel reads",this::cancelReads);
        active=ProjectTools.button("Stage active file",this::stageActive);
        stage=ProjectTools.button("Stage selected",this::stageSelected);
        open=ProjectTools.button("Open file",this::openSelected);
        unstage=ProjectTools.button("Unstage file",this::unstageSelected);
        merge=ProjectTools.button("Resolve conflict",this::resolve);
        commit=ProjectTools.button("Commit staged",this::commit);
        var bar=new GitToolbar("git-main-toolbar","Actions",640,
                List.of(refreshButton,branchesButton,cancel,active,stage,unstage,open,merge,commit),
                List.of(List.of(refreshButton,branchesButton)),
                List.of(cancel,active,stage,unstage,open,merge,commit),
                java.util.Map.of(refreshButton,"",branchesButton,"Branches"));
        north.add(bar);
        panel.add(north, BorderLayout.NORTH);

        changeList.setName("git-changes");
        historyList.setName("git-history");
        diff.setName("git-diff");
        changeList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        historyList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        filter.setName("git-status-filter");historyFilter.setName("git-history-filter");historyFilter.setToolTipText("Filter by author, date, commit hash or subject");
        var changesPanel=new JPanel(new BorderLayout());
        var changesBar=new JPanel(new DockStyle.WrapFlow(4,2));changesBar.add(filter);changesBar.add(treeToggle);
        changeTree.setName("git-change-tree");changeTree.setRootVisible(false);changeTree.setShowsRootHandles(true);
        changeTree.getSelectionModel().setSelectionMode(javax.swing.tree.TreeSelectionModel.SINGLE_TREE_SELECTION);
        changeCards.add(new JScrollPane(changeList),"list");changeCards.add(new JScrollPane(changeTree),"tree");
        changesPanel.add(changesBar,BorderLayout.NORTH);changesPanel.add(changeCards);
        treeToggle.addActionListener(a->{((CardLayout)changeCards.getLayout()).show(changeCards,treeToggle.isSelected()?"tree":"list");if(treeToggle.isSelected())fillTree();});
        changeTree.addTreeSelectionListener(a->{
            if(updating)return;
            Object value=changeTree.getLastSelectedPathComponent();
            if(value instanceof javax.swing.tree.DefaultMutableTreeNode node&&node.getUserObject() instanceof TreeFile entry){
                updating=true;changeList.setSelectedValue(entry.change(),true);side.setSelectedItem(entry.side());updating=false;showSelection();
            }
        });
        changeTree.addMouseListener(new MouseAdapter(){@Override public void mouseClicked(MouseEvent event){
            if(event.getClickCount()==2&&SwingUtilities.isLeftMouseButton(event)&&changeTree.getLastSelectedPathComponent() instanceof javax.swing.tree.DefaultMutableTreeNode node&&node.getUserObject() instanceof TreeFile)openSelected();
        }});
        var historyPanel=new JPanel(new BorderLayout());var historyBar=new JPanel(new DockStyle.WrapFlow(4,2));historyBar.add(new JLabel("Find commits"));historyBar.add(historyFilter);
        authorFilter.setName("git-history-author");authorFilter.setToolTipText("Filter commits by author name");
        fromFilter.setName("git-history-from");toFilter.setName("git-history-to");
        fromFilter.putClientProperty("JTextField.placeholderText","YYYY-MM-DD");toFilter.putClientProperty("JTextField.placeholderText","YYYY-MM-DD");
        fromFilter.setToolTipText("Earliest author date, inclusive (YYYY-MM-DD)");toFilter.setToolTipText("Latest author date, inclusive (YYYY-MM-DD)");
        historyBar.add(new JLabel("Author"));historyBar.add(authorFilter);historyBar.add(new JLabel("From"));historyBar.add(fromFilter);
        historyBar.add(new JLabel("To"));historyBar.add(toFilter);
        historyBar.add(ProjectTools.button("File history",this::fileHistory));historyBar.add(ProjectTools.button("All commits",()->{clearHistoryFilters();fillHistory(allCommits);}));
        var historyTop=new JPanel(new BorderLayout());historyTop.add(historyBar);historyStatus.setName("git-history-status");historyTop.add(historyStatus,BorderLayout.SOUTH);
        historyPanel.add(historyTop,BorderLayout.NORTH);historyPanel.add(new JScrollPane(historyList));
        sections.addTab("Changes",changesPanel);sections.addTab("Commit history",historyPanel);
        filter.addActionListener(a->fillChanges());
        for(var field:List.of(historyFilter,authorFilter,fromFilter,toFilter))field.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
            public void insertUpdate(javax.swing.event.DocumentEvent e){if(!updating)filterHistory();}
            public void removeUpdate(javax.swing.event.DocumentEvent e){if(!updating)filterHistory();}
            public void changedUpdate(javax.swing.event.DocumentEvent e){if(!updating)filterHistory();}
        });
        sections.setPreferredSize(new Dimension(px(320), px(180)));
        sections.setMinimumSize(new Dimension(px(90), px(60)));
        sections.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
        changeList.addListSelectionListener(a -> { if (!a.getValueIsAdjusting()&&!updating) {
            var current=changeList.getSelectedValue();updating=true;
            if(current!=null)side.setSelectedItem(current.working()||current.conflicted()?GitData.Side.WORKING:GitData.Side.STAGED);
            updating=false;showSelection();
        }});
        historyList.addListSelectionListener(a -> { if (!a.getValueIsAdjusting()&&!updating) showSelection(); });
        sections.addChangeListener(a -> showSelection());
        changeList.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(event)) openSelected();
            }
        });
        diff.setEditable(false);
        diff.setFont(new Font(Font.MONOSPACED, Font.PLAIN, px(13)));
        diffCards.add(new JScrollPane(diff),"unified");diffCards.add(new JScrollPane(paired),"paired");
        paired.setName("git-side-by-side");paired.setAutoResizeMode(JTable.AUTO_RESIZE_LAST_COLUMN);
        paired.setFont(diff.getFont());paired.setRowHeight(px(20));
        paired.setDefaultRenderer(Object.class,new javax.swing.table.DefaultTableCellRenderer(){
            private GitDiffRows.Cell cell=GitDiffRows.Cell.empty();
            private boolean selected;
            @Override public Component getTableCellRendererComponent(JTable table,Object value,boolean selected,boolean focus,int row,int col){
                super.getTableCellRendererComponent(table,value,selected,focus,row,col);
                this.selected=selected;setFont(diff.getFont());
                cell=table.getModel() instanceof GitDiffRows model&& (col==1||col==3)?model.cell(row,col):new GitDiffRows.Cell(String.valueOf(value),GitDiffSyntax.Kind.META,List.of());
                setText("");if(!selected)setBackground(diffBackground(table.getBackground(),cell.kind()));
                setOpaque(true);return this;
            }
            @Override protected void paintComponent(Graphics graphics){
                super.paintComponent(graphics);
                var g=(Graphics2D)graphics.create();try{
                    var in=getInsets();int x=in.left+2,y=(getHeight()-g.getFontMetrics(getFont()).getHeight())/2+g.getFontMetrics(getFont()).getAscent();
                    g.setFont(getFont());Color foreground=selected?getForeground():lineForeground(getForeground(),getBackground(),cell.kind(),cell.text());
                    int cursor=0;
                    for(var span:cell.spans()){
                        x=drawPart(g,cell.text().substring(cursor,span.start()),x,y,foreground);
                        x=drawPart(g,cell.text().substring(span.start(),span.end()),x,y,selected?foreground:DockStyle.readable(e.config.theme.color(span.color()),getBackground()));
                        cursor=span.end();if(x>getWidth())return;
                    }
                    drawPart(g,cell.text().substring(cursor),x,y,foreground);
                }finally{g.dispose();}
            }
            private int drawPart(Graphics2D g,String text,int x,int y,Color foreground){
                // Literal drawing deliberately avoids Swing HTML interpretation of source text.
                g.setColor(foreground);String visible=text.replace("\t","    ");g.drawString(visible,x,y);return x+g.getFontMetrics().stringWidth(visible);
            }
        });
        diff.addPropertyChangeListener(event->{
            if("background".equals(event.getPropertyName())||"foreground".equals(event.getPropertyName()))scheduleThemeRefresh();
        });
        var diffPanel=new JPanel(new BorderLayout());
        side.setName("git-diff-side");hunks.setName("git-hunks");
        hunks.setPrototypeDisplayValue(new GitData.Hunk("@@ -0000,00 +0000,00 @@",""));
        applyHunk=ProjectTools.button("Stage hunk",this::applySelectedHunk);applyHunk.setName("git-apply-hunk");
        var previousHunk=ProjectTools.button("Previous hunk",()->moveHunk(-1));
        var nextHunk=ProjectTools.button("Next hunk",()->moveHunk(1));
        var diffToolbar=new GitToolbar("git-diff-toolbar","Diff actions",540,
                List.of(side,whitespace,splitView,hunks,applyHunk,previousHunk,nextHunk),
                List.of(List.of(side),List.of(hunks)),
                List.of(whitespace,splitView,applyHunk,previousHunk,nextHunk),java.util.Map.of());
        diffPanel.add(diffToolbar,BorderLayout.NORTH);diffPanel.add(diffCards);
        side.addActionListener(a->{if(!updating)showSelection();});whitespace.addActionListener(a->showSelection());
        splitView.addActionListener(a->((CardLayout)diffCards.getLayout()).show(diffCards,splitView.isSelected()?"paired":"unified"));
        hunks.addActionListener(a->{if(!updating)jumpHunk();});
        bind("alt DOWN","git-next-hunk",()->moveHunk(1));bind("alt UP","git-prev-hunk",()->moveHunk(-1));
        bind("alt R","git-refresh",this::refresh);
        bind("alt D","git-toggle-view",splitView::doClick);
        bind("alt W","git-whitespace",whitespace::doClick);
        bind("alt H","git-history-focus",()->{sections.setSelectedIndex(1);historyFilter.requestFocusInWindow();});
        bind("alt S","git-review-hunk",()->{if(applyHunk.isEnabled())applyHunk.doClick();});
        applyHunk.setToolTipText("Review selected hunk (Alt+S); confirmation required");
        splitView.setToolTipText("Toggle unified / side-by-side (Alt+D)");
        whitespace.setToolTipText("Ignore whitespace for display only (Alt+W)");
        var split=new GitDockSplit(sections,diffPanel,diffToolbar);
        panel.add(split);
        panel.putClientProperty("git-read-owner",this);
        panel.addHierarchyListener(event->{
            if((event.getChangeFlags()&HierarchyEvent.DISPLAYABILITY_CHANGED)!=0&&!panel.isDisplayable())
                SwingUtilities.invokeLater(()->{if(!panel.isDisplayable())cancelReads();});
        });
        buttons();
    }

    private void scheduleThemeRefresh(){
        if(rendered==null||themeQueued)return;
        themeQueued=true;SwingUtilities.invokeLater(()->{
            themeQueued=false;
            if(rendered!=null&&e.isDisplayable()){
                int caret=diff.getCaretPosition();render(rendered);diff.setCaretPosition(Math.min(caret,diff.getDocument().getLength()));
            }
        });
    }

    private void bind(String shortcut,String id,Runnable action){
        panel.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(shortcut),id);
        panel.getActionMap().put(id,new AbstractAction(){@Override public void actionPerformed(ActionEvent event){action.run();}});
    }

    static String git(Path root, String... args) throws Exception {
        return GitData.git(root, args);
    }

    void show() {
        e.terminals.panel("Git", panel);
        refresh();
    }

    private void buttons() {
        var selected = sections.getSelectedIndex() == 0 ? changeList.getSelectedValue() : null;
        boolean ready=root!=null&&!mutating;
        active.setEnabled(ready);
        stage.setEnabled(ready&&selected!=null&&(selected.working()||selected.conflicted()));
        unstage.setEnabled(ready&&selected!=null&&selected.staged());
        open.setEnabled(root!=null&&selected!=null);
        merge.setEnabled(ready&&selected!=null&&selected.conflicted());
        commit.setEnabled(ready&&allChanges.stream().anyMatch(GitData.Change::staged)
                &&allChanges.stream().noneMatch(GitData.Change::conflicted));
        side.setEnabled(selected!=null);
        applyHunk.setText(side.getSelectedItem()==GitData.Side.STAGED?"Unstage hunk":"Stage hunk");
        applyHunk.setEnabled(ready&&reviewed!=null&&reviewed.text().length()<=300_000&&rendered!=null&&!rendered.truncated()&&!whitespace.isSelected()&&hunks.getSelectedIndex()>=0);
        cancel.setEnabled(refreshTask!=null||diffTask!=null);
    }

    private Thread startRead(Runnable task){
        Thread worker=Thread.ofVirtual().unstarted(()->{
            try{task.run();}finally{readWorkers.remove(Thread.currentThread());}
        });
        readWorkers.add(worker);worker.start();return worker;
    }
    private <T> void backgroundRead(java.util.concurrent.Callable<T> task,java.util.function.Consumer<T> completed){
        startRead(()->{
            try{
                T value=task.call();
                if(!Thread.currentThread().isInterrupted())SwingUtilities.invokeLater(()->{if(panel.isDisplayable()&&e.isDisplayable())completed.accept(value);});
            }catch(Exception ex){
                if(!Thread.currentThread().isInterrupted())SwingUtilities.invokeLater(()->{if(panel.isDisplayable()&&e.isDisplayable())e.error(ex);});
            }
        });
    }
    /** Called outside the EDT by fixture teardown; normal disposal cancels asynchronously. */
    boolean awaitReadShutdown(long millis)throws InterruptedException{
        long until=System.nanoTime()+java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(millis);
        for(Thread worker:List.copyOf(readWorkers)){
            worker.interrupt();
            long remaining=java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(until-System.nanoTime());
            if(remaining<=0)return readWorkers.isEmpty();
            worker.join(Math.max(1,remaining));
        }
        return readWorkers.isEmpty();
    }

    private void cancelReads(){
        ++version;++diffVersion;
        readWorkers.forEach(Thread::interrupt);
        refreshTask=diffTask=null;reviewed=null;
        state.setText("Git read cancelled; select Refresh.");
        buttons();
    }

    private void fillChanges(){
        var old=changeList.getSelectedValue();updating=true;
        var filtered=allChanges.stream().filter(c->switch(filter.getSelectedIndex()){
            case 1->c.staged();case 2->c.working();case 3->c.untracked();case 4->c.conflicted();default->true;
        }).sorted(java.util.Comparator.comparingInt((GitData.Change c)->c.conflicted()?0:c.staged()?1:c.untracked()?3:2).thenComparing(GitData.Change::path)).toList();
        changes.clear();changes.addAll(filtered);
        if(old!=null)filtered.stream().filter(c->c.path().equals(old.path())).findFirst().ifPresent(c->changeList.setSelectedValue(c,true));
        if(changeList.getSelectedIndex()<0&&!changes.isEmpty())changeList.setSelectedIndex(0);
        var selected=changeList.getSelectedValue();
        if(selected!=null)side.setSelectedItem(filter.getSelectedIndex()==1?GitData.Side.STAGED:
                selected.working()||selected.conflicted()?GitData.Side.WORKING:GitData.Side.STAGED);
        updating=false;if(treeToggle.isSelected())fillTree();showSelection();
    }
    /** Group by index/working state and repository-relative directories. Mixed files appear in both groups. */
    private void fillTree(){
        var top=new javax.swing.tree.DefaultMutableTreeNode("Changes");
        var groups=new java.util.LinkedHashMap<String,javax.swing.tree.DefaultMutableTreeNode>();
        var dirs=new java.util.HashMap<String,javax.swing.tree.DefaultMutableTreeNode>();
        int displayed=0;
        for(var c:java.util.Collections.list(changes.elements())){
            if(displayed++>=10000){top.add(new javax.swing.tree.DefaultMutableTreeNode("More than 10,000 entries; use a status filter"));break;}
            if(c.conflicted())treeEntry(top,groups,dirs,"Conflicts",c,GitData.Side.WORKING);
            else{
                if(c.staged()&&(filter.getSelectedIndex()==0||filter.getSelectedIndex()==1))treeEntry(top,groups,dirs,"Staged",c,GitData.Side.STAGED);
                if(c.working()&&filter.getSelectedIndex()!=1)treeEntry(top,groups,dirs,c.untracked()?"Untracked":"Working tree",c,GitData.Side.WORKING);
            }
        }
        updating=true;changeTree.setModel(new javax.swing.tree.DefaultTreeModel(top));
        for(var group:groups.values())changeTree.expandPath(new javax.swing.tree.TreePath(group.getPath()));updating=false;
    }
    private static void treeEntry(javax.swing.tree.DefaultMutableTreeNode top,java.util.Map<String,javax.swing.tree.DefaultMutableTreeNode> groups,
                                  java.util.Map<String,javax.swing.tree.DefaultMutableTreeNode> dirs,String group,GitData.Change change,GitData.Side side){
        var parent=groups.computeIfAbsent(group,key->{var node=new javax.swing.tree.DefaultMutableTreeNode(key);top.add(node);return node;});
        String key=group;String[] parts=change.path().split("/");
        for(int i=0;i<parts.length-1;i++){
            key+="/"+parts[i];var node=dirs.get(key);
            if(node==null){node=new javax.swing.tree.DefaultMutableTreeNode(parts[i]);parent.add(node);dirs.put(key,node);}parent=node;
        }
        parent.add(new javax.swing.tree.DefaultMutableTreeNode(new TreeFile(change,side,parts[parts.length-1]+"  ["+change.code().strip()+"]"),false));
    }
    private List<GitData.Commit> historyScope=List.of();
    private void fillHistory(List<GitData.Commit> values){historyScope=values;filterHistory();}
    private void clearHistoryFilters(){
        updating=true;for(var field:List.of(historyFilter,authorFilter,fromFilter,toFilter))field.setText("");updating=false;
    }
    private void filterHistory(){
        var old=historyList.getSelectedValue();List<GitData.Commit> filtered;
        try{
            filtered=GitData.filterHistory(historyScope,historyFilter.getText(),authorFilter.getText(),fromFilter.getText(),toFilter.getText());
            historyStatus.setText(filtered.size()+" / "+historyScope.size()+" commits");
        }catch(java.time.DateTimeException|IllegalArgumentException invalid){
            filtered=List.of();historyStatus.setText("Enter an ordered date range (YYYY-MM-DD).");
        }
        updating=true;commits.clear();commits.addAll(filtered);
        if(old!=null)filtered.stream().filter(c->c.hash().equals(old.hash())).findFirst().ifPresent(c->historyList.setSelectedValue(c,true));
        if(historyList.getSelectedIndex()<0&&!commits.isEmpty())historyList.setSelectedIndex(0);
        updating=false;if(sections.getSelectedIndex()==1)showSelection();
    }
    private void fileHistory(){
        var selected=changeList.getSelectedValue();if(root==null)return;
        var activeTab=e.current();String file=activeTab!=null&&activeTab.path!=null&&activeTab.path.startsWith(root)?root.relativize(activeTab.path).toString().replace(java.io.File.separatorChar,'/'):selected==null?null:selected.path();
        if(file==null)return;
        Path directory=root;long id=version;
        backgroundRead(()->GitData.fileHistory(directory,file),values->{if(id==version&&directory.equals(root)){clearHistoryFilters();fillHistory(values);state.setText("File history: "+file);}});
    }

    void refresh() {
        if(mutating)return;
        long id=++version;
        if(refreshTask!=null)refreshTask.interrupt();
        if(diffTask!=null)diffTask.interrupt();++diffVersion;diffTask=null;
        root=null;reviewed=null;
        state.setText("Reading Git.");
        refreshTask=startRead(() -> {
            try {
                var data = GitData.snapshot(project);
                SwingUtilities.invokeLater(() -> {
                    if (!e.isDisplayable() || !panel.isDisplayable() || id != version) return;
                    refreshTask=null;root=data.root();allChanges=data.changes();allCommits=data.history();
                    state.setText(data.branch()+"  |  "+allChanges.stream().filter(GitData.Change::staged).count()+" staged  |  "+
                            allChanges.stream().filter(GitData.Change::working).count()+" working  |  "+
                            allChanges.stream().filter(GitData.Change::conflicted).count()+" conflicts");
                    state.setToolTipText(root.toString());
                    fillHistory(allCommits);fillChanges();
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    if (!e.isDisplayable() || !panel.isDisplayable() || id != version) return;
                    refreshTask=null;state.setText("Git unavailable: " + ex.getMessage());
                    render("Open a Git repository and select Refresh.");buttons();
                });
            }
        });
        buttons();
    }

    private void showSelection() {
        if(updating)return;
        long id=++diffVersion;if(diffTask!=null)diffTask.interrupt();diffTask=null;
        reviewed=null;updating=true;hunks.removeAllItems();updating=false;buttons();
        Path directory=root;if(directory==null)return;
        var change=sections.getSelectedIndex()==0?changeList.getSelectedValue():null;
        var item=sections.getSelectedIndex()==1?historyList.getSelectedValue():null;
        if(change==null&&item==null){render("No matching entries.");return;}
        var selectedSide=(GitData.Side)side.getSelectedItem();boolean ignore=whitespace.isSelected();
        render("Loading diff.");
        diffTask=startRead(()->{
            String result;GitData.Patch patch=null;
            try {
                if(change==null)result=GitData.commitDiff(directory,item);
                else {
                    result=GitData.diff(directory,change,selectedSide,ignore);
                    if(!ignore)patch=GitData.patch(change,selectedSide,result);
                    if(patch!=null&&!patch.text().isEmpty())result=patch.text();
                    if(result.isBlank())result="No changes on this side.";
                }
            }catch(Exception ex){result=java.util.Objects.requireNonNullElse(ex.getMessage(),"Git request failed");}
            var prepared=GitDiffSyntax.parse(result,change==null?null:change.path());var snapshot=patch;
            SwingUtilities.invokeLater(()->{
                if(id!=diffVersion||!e.isDisplayable()||!panel.isDisplayable())return;
                diffTask=null;reviewed=snapshot;
                render(prepared);updating=true;
                if(snapshot!=null)for(var h:snapshot.hunks())hunks.addItem(h);
                updating=false;buttons();
            });
        });buttons();
    }

    private void moveHunk(int step){if(hunks.getItemCount()>0)hunks.setSelectedIndex(Math.max(0,Math.min(hunks.getItemCount()-1,hunks.getSelectedIndex()+step)));}
    private void jumpHunk(){
        var h=(GitData.Hunk)hunks.getSelectedItem();if(h==null)return;
        try{int offset=diff.getDocument().getText(0,diff.getDocument().getLength()).indexOf(h.header());if(offset>=0)diff.setCaretPosition(offset);}
        catch(javax.swing.text.BadLocationException impossible){throw new AssertionError(impossible);}
        for(int row=0;row<paired.getRowCount();row++)if(h.header().equals(paired.getValueAt(row,1))){paired.scrollRectToVisible(paired.getCellRect(row,1,true));break;}
        buttons();
    }
    private boolean dirty(String relative){
        Path file=root.resolve(relative).normalize();return e.documents.values().stream().anyMatch(d->file.equals(d.path)&&d.dirty);
    }
    private void applySelectedHunk(){
        var patch=reviewed;int index=hunks.getSelectedIndex();if(root==null||mutating||patch==null||patch.text().length()>300_000||rendered==null||rendered.truncated()||index<0)return;
        if(dirty(patch.path())){e.error(new IOException("Save the dirty editor tab explicitly and refresh before staging or unstaging a hunk."));return;}
        String action=patch.side()==GitData.Side.STAGED?"Unstage":"Stage";
        var reviewPanel=new JPanel(new BorderLayout(4,4));
        reviewPanel.add(new JLabel(action+" only this hunk in "+patch.path()+"?"),BorderLayout.NORTH);
        var preview=field(patch.hunks().get(index).patch(),false);var scroll=new JScrollPane(preview);
        scroll.setPreferredSize(new Dimension(px(640),px(230)));reviewPanel.add(scroll);
        reviewPanel.add(new JLabel("Only the index changes. Working files and other hunks remain untouched."),BorderLayout.SOUTH);
        if(JOptionPane.showConfirmDialog(e,reviewPanel,action+" hunk",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
        if(reviewed!=patch||dirty(patch.path()))return;
        Path directory=root;mutate(()->{GitData.applyHunk(directory,patch,index);return action+" completed";});
    }
    private void mutate(java.util.concurrent.Callable<String> task){
        if(root==null||mutating)return;mutating=true;buttons();state.setText("Updating Git...");
        Thread.startVirtualThread(()->{
            String value;boolean ok;
            try{value=task.call();ok=true;}catch(Exception ex){value=java.util.Objects.requireNonNullElse(ex.getMessage(),"Git operation failed");ok=false;}
            String result=value;boolean success=ok;
            SwingUtilities.invokeLater(()->{mutating=false;if(!e.isDisplayable())return;
                if(!success)e.error(new IOException(result));else {e.status.setText(result.lines().findFirst().orElse("Git operation completed"));e.explorer.refresh(null);}refresh();});
        });
    }
    private void branchDialog(){
        if(root==null||mutating)return;
        Path directory=root;long id=version;
        backgroundRead(()->GitData.branches(directory),info->{
            if(id!=version||!directory.equals(root)||mutating)return;
            var branchPicker=new JComboBox<>(info.local().toArray(String[]::new));branchPicker.setSelectedItem(info.current());
            var remotePicker=new JComboBox<>(info.remotes().toArray(String[]::new));remotePicker.setSelectedItem(info.upstreamRemote());
            var fields=new JPanel(new GridLayout(0,1,4,4));
            fields.add(new JLabel("Current branch: "+(info.current().isBlank()?"Detached HEAD / unborn":info.current())));
            fields.add(new JLabel("Upstream: "+(info.upstreamRemote().isBlank()?"None":info.upstreamRemote()+":"+info.upstreamRef())));
            fields.add(new JLabel("Local branch"));fields.add(branchPicker);fields.add(new JLabel("Remote for fetch"));fields.add(remotePicker);
            var choices=new Object[]{"Switch","Create & switch","Fetch","Pull (fast-forward only)","Push upstream","Cancel"};
            int selected=JOptionPane.showOptionDialog(e,fields,"Git branches and remote operations",JOptionPane.DEFAULT_OPTION,JOptionPane.PLAIN_MESSAGE,null,choices,choices[5]);
            if(selected<0||selected==5||id!=version||!directory.equals(root)||mutating)return;
            if(selected==0||selected==1||selected==3){
                // Require closing repository tabs for worktree-changing operations: prevents editing while
                // checkout/pull runs, and avoids leaving clean buffers pointing at deleted files.
                if(e.documents.values().stream().anyMatch(d->d.path!=null&&d.path.startsWith(directory))){
                    e.error(new IOException("Close repository file tabs (save your work first) before switching branches or pulling."));return;
                }
            }
            switch(selected){
                case 0->{String branch=(String)branchPicker.getSelectedItem();if(branch!=null&&JOptionPane.showConfirmDialog(e,"Switch to "+branch+"? Requires a clean repository.","Switch branch",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION)
                    mutate(()->GitData.switchBranch(directory,branch,false));}
                case 1->{String branch=JOptionPane.showInputDialog(e,"Create a new branch at the current commit and switch to it:");if(branch!=null&&!branch.isBlank())mutate(()->GitData.switchBranch(directory,branch.strip(),true));}
                case 2->{String remote=(String)remotePicker.getSelectedItem();if(remote!=null&&JOptionPane.showConfirmDialog(e,"Fetch remote "+remote+"? No local worktree files will change.","Fetch",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION)mutate(()->GitData.fetch(directory,remote));}
                case 3->{if(info.upstreamRemote().isBlank()){e.error(new IOException("Configure an upstream branch first."));return;}
                    if(JOptionPane.showConfirmDialog(e,"Pull from "+info.upstreamRemote()+":"+info.upstreamRef()+" (fast-forward only)? Local files may update; no merge or rebase.","Pull",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION)
                        mutate(()->GitData.pull(directory,info));}
                case 4->{if(info.upstreamRemote().isBlank()){e.error(new IOException("Configure an upstream branch first."));return;}
                    if(JOptionPane.showConfirmDialog(e,"Push committed changes from "+info.current()+" to "+info.upstreamRemote()+":"+info.upstreamRef()+"? No force-push or tags.","Push",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION)
                        mutate(()->GitData.push(directory,info));}
                default->{}
            }
        });
    }

    static Color mix(Color base,Color accent,int amount){
        if(accent==null)return base;
        return new Color((base.getRed()*(100-amount)+accent.getRed()*amount)/100,
                (base.getGreen()*(100-amount)+accent.getGreen()*amount)/100,(base.getBlue()*(100-amount)+accent.getBlue()*amount)/100);
    }
    private Color diffBackground(Color base,GitDiffSyntax.Kind kind){
        return switch(kind){
            case ADDED->mix(base,e.config.theme.color("string"),14);
            case REMOVED->mix(base,e.config.theme.color("error"),14);
            default->base;
        };
    }
    private Color lineForeground(Color base,Color background,GitDiffSyntax.Kind kind,String text){
        Color selected=kind==GitDiffSyntax.Kind.ADDED?e.config.theme.color("string"):kind==GitDiffSyntax.Kind.REMOVED?e.config.theme.color("error"):
                text.startsWith("@@")||text.startsWith("diff --git")?e.config.theme.color("accent"):base;
        return DockStyle.readable(selected,background);
    }
    private void render(String value){render(GitDiffSyntax.parse(value,null));}
    private void render(GitDiffSyntax.View view){
        rendered=view;
        diff.setText("");var document=diff.getStyledDocument();
        var all=new StringBuilder();
        for(var line:view.lines())all.append(line.text()).append('\n');
        try{document.insertString(0,all.toString(),null);}
        catch(javax.swing.text.BadLocationException impossible){throw new AssertionError(impossible);}
        int offset=0;
        for(var line:view.lines()){
            Color background=diffBackground(diff.getBackground(),line.kind());
            var base=new SimpleAttributeSet();StyleConstants.setForeground(base,lineForeground(diff.getForeground(),background,line.kind(),line.text()));
            StyleConstants.setBackground(base,background);document.setCharacterAttributes(offset,line.text().length()+1,base,false);
            for(var span:line.unified()){
                var token=new SimpleAttributeSet();StyleConstants.setForeground(token,DockStyle.readable(e.config.theme.color(span.color()),background));
                document.setCharacterAttributes(offset+span.start(),span.end()-span.start(),token,false);
            }
            offset+=line.text().length()+1;
        }
        diff.setCaretPosition(0);
        paired.setModel(GitDiffRows.model(view));
        paired.getColumnModel().getColumn(0).setMaxWidth(px(72));paired.getColumnModel().getColumn(2).setMaxWidth(px(72));
    }

    private void stageActive() {
        var d = e.current();
        if (root == null || d == null || d.path == null || !d.path.startsWith(root)) {
            e.error(new IOException("Open a file in this repository"));
            return;
        }
        if (d.dirty) {e.error(new IOException("Save this editor tab explicitly before staging."));return;}
        String path = root.relativize(d.path).toString().replace(java.io.File.separatorChar, '/');
        stagePaths(path);
    }

    private void stageSelected() {
        var change = changeList.getSelectedValue();
        if (change == null || root == null) return;
        Path file = root.resolve(change.path()).normalize();
        for (var d : e.documents.values()) {
            if (file.equals(d.path) && d.dirty) {e.error(new IOException("Save this editor tab explicitly before staging."));return;}
        }
        if (change.conflicted() && JOptionPane.showConfirmDialog(e,
                "Stage the current resolution for " + change.path() + "?\nCheck that all conflicts have been resolved first.",
                "Stage resolution", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
        if(change.original() == null) stagePaths(change.path());
        else stagePaths(change.original(), change.path());
    }

    private void stagePaths(String... paths) {
        Path directory = root;
        if (directory == null) return;
        mutate(() -> {
            var args = new java.util.ArrayList<>(List.of("add", "--"));
            args.addAll(List.of(paths));
            return git(directory, args.toArray(String[]::new));
        });
    }
    private void unstageSelected(){
        var selected=changeList.getSelectedValue();Path directory=root;
        if(directory==null||selected==null||!selected.staged())return;
        if(JOptionPane.showConfirmDialog(e,"Unstage this file only? Working files remain unchanged.","Unstage file",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
        mutate(()->{var args=new java.util.ArrayList<>(List.of("reset","--"));if(selected.original()!=null)args.add(selected.original());args.add(selected.path());return git(directory,args.toArray(String[]::new));});
    }

    private void openSelected() {
        var item = changeList.getSelectedValue();
        if (item == null || root == null) return;
        try { e.open(GitData.path(root, item.path())); }
        catch(IOException ex) { e.error(ex); }
    }

    private void resolve() {
        var item = changeList.getSelectedValue();
        if (item == null || !item.conflicted() || root == null) return;
        Path directory = root;
        backgroundRead(() -> GitData.merge(directory, item), data -> mergeDialog(directory, item, data));
    }

    private void mergeDialog(Path directory, GitData.Change item, GitData.Merge data) {
        var dialog = new JDialog(e, "Resolve conflict — " + item.path(), true);
        var result = field(data.current(), true);
        var versions = new JTabbedPane();
        versions.addTab("Ours", new JScrollPane(field(data.ours(), false)));
        versions.addTab("Theirs", new JScrollPane(field(data.theirs(), false)));
        if (data.base() != null) versions.addTab("Base", new JScrollPane(field(data.base(), false)));
        var right = new JPanel(new BorderLayout());
        var markerStatus=new JLabel("Merged result (editable)");
        right.add(markerStatus, BorderLayout.NORTH);
        right.add(new JScrollPane(result));
        var split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, versions, right);
        split.setResizeWeight(.5);
        var content = new JPanel(new BorderLayout(4, 4));
        content.add(new JLabel("Compare both versions and edit the result. Saving never stages or commits automatically."), BorderLayout.NORTH);
        content.add(split);
        var bar = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        bar.add(ProjectTools.button("Use entire ours", () -> {
            if (confirmReplace(dialog, "ours")) result.setText(data.ours());
        }));
        bar.add(ProjectTools.button("Use entire theirs", () -> {
            if (confirmReplace(dialog, "theirs")) result.setText(data.theirs());
        }));
        if(data.base()!=null)bar.add(ProjectTools.button("Use entire base",()->{if(confirmReplace(dialog,"base"))result.setText(data.base());}));
        bar.add(ProjectTools.button("Next conflict marker",()->{
            var m=java.util.regex.Pattern.compile("(?m)^(?:<{7,}|={7,}|>{7,}|\\|{7,})(?: .*|)$").matcher(result.getText());
            if(m.find(Math.min(result.getText().length(),result.getCaretPosition()+1))||m.find(0))result.setCaretPosition(m.start());
        }));
        bar.add(ProjectTools.button("Cancel", dialog::dispose));
        var saveResult=ProjectTools.button("Save merged result", () -> {
            try {
                if (GitData.conflictMarkers(result.getText()))
                    throw new IOException("Remove the remaining conflict markers before saving.");
                Path file = GitData.path(directory, item.path());
                if (!GitData.readText(file).equals(data.current()))
                    throw new IOException("The file changed during conflict resolution. Cancel and refresh.");
                var existing = e.documents.values().stream().filter(d -> file.equals(d.path)).findFirst().orElse(null);
                if (existing != null && (existing.dirty
                        || !existing.area.getText().equals(GitData.normalize(data.current()))))
                    throw new IOException("The editor tab differs from disk. Save or reopen it before resolving the conflict.");
                e.open(file);
                var tab = e.current();
                if (tab == null || !file.equals(tab.path)) throw new IOException("Could not open the conflict file");
                tab.area.setText(GitData.normalize(result.getText()));
                if (e.save(tab, false)) { dialog.dispose(); refresh(); }
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(dialog, ex.getMessage(), "Conflict resolution", JOptionPane.ERROR_MESSAGE);
            }
        });
        bar.add(saveResult);
        Runnable updateMarkers=()->{
            long markers=result.getText().lines().filter(GitData::conflictMarkers).count();
            markerStatus.setText(markers==0?"Merged result (no conflict markers)":"Merged result - "+markers+" marker lines remain");
            saveResult.setEnabled(markers==0);
        };
        result.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
            public void insertUpdate(javax.swing.event.DocumentEvent event){updateMarkers.run();}
            public void removeUpdate(javax.swing.event.DocumentEvent event){updateMarkers.run();}
            public void changedUpdate(javax.swing.event.DocumentEvent event){updateMarkers.run();}
        });updateMarkers.run();
        content.add(bar, BorderLayout.SOUTH);
        e.config.theme.paintToolPanel(content);
        dialog.setContentPane(content);
        dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
        dialog.setSize(980, 600);
        dialog.setLocationRelativeTo(e);
        dialog.setVisible(true);
    }

    private static boolean confirmReplace(Component parent, String side) {
        return JOptionPane.showConfirmDialog(parent, "Replace the entire merged buffer with " + side + "?",
                "Replace merged result", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION;
    }

    private static JTextArea field(String text, boolean editable) {
        var area = new JTextArea(text);
        area.setEditable(editable);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, px(13)));
        area.setCaretPosition(0);
        return area;
    }

    void commit() {
        if (root == null) return;
        Path directory = root;
        String message = JOptionPane.showInputDialog(e, "Commit all staged changes in " + directory + "\nMessage");
        if (message == null || message.isBlank()) return;
        mutate(()->git(directory,"commit","-m",message));
    }
}
