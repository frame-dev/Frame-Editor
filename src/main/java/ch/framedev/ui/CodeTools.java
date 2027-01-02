package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.config.Platform;
import ch.framedev.editor.DocumentTab;
import ch.framedev.editor.SourceFormatter;


import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.services.TextDocumentService;
import org.fife.ui.rsyntaxtextarea.RSyntaxDocument;
import org.fife.ui.rsyntaxtextarea.parser.*;

import java.awt.event.*;
import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.*;

import javax.swing.*;
import javax.swing.Timer;

final class CodeTools {
    private final Editor e;
    private final Map<DocumentTab, Feedback> feedback = new LinkedHashMap<>();
    private record Problem(DocumentTab document, Path file, Diagnostic issue, Feedback owner) {
        Problem(DocumentTab document,Diagnostic issue,Feedback owner){this(document,document.path,issue,owner);}
        boolean header(){return issue==null;}
        boolean closedFile(){return document==null;}
        String title(){return closedFile()?file.toString():document.title();}
        public String toString(){
            if(header()) return title();
            var p=issue.getRange().getStart();
            return "    "+Objects.toString(issue.getSeverity(),"Problem")+"  L"+(p.getLine()+1)+":"+(p.getCharacter()+1)
                    +"  "+issue.getMessage().replace('\n', ' ')+(issue.getSource()==null?"":"  ["+issue.getSource()+"]");
        }
    }
    private final JList<Problem> problems = new JList<>(){
        @Override public boolean getScrollableTracksViewportWidth(){return true;}
        @Override protected void paintComponent(java.awt.Graphics graphics){
            super.paintComponent(graphics);
            if(getModel().getSize()==0){
                String message="No matching reported problems";
                graphics.setColor(DockStyle.muted(getBackground()));
                var metrics=graphics.getFontMetrics();
                graphics.drawString(message,Math.max(px(8),(getWidth()-metrics.stringWidth(message))/2),px(28));
            }
        }
    };
    private final JComboBox<String> severity = new JComboBox<>(new String[]{"All severities","Error","Warning","Information","Hint","Other"});
    private final JTextField problemFilter = new JTextField(12);
    private final JCheckBox currentFile = new JCheckBox("Current file");
    private final JLabel problemCount = new JLabel();
    private final JButton goProblem = new JButton("Go to"), fixProblem = new JButton("Quick Fix...");
    private final JPanel problemControls = new JPanel(new java.awt.BorderLayout(4,4));
    private final javax.swing.Timer refreshProblems = new javax.swing.Timer(200,a -> {refreshCurrentProblems();});
    private DocumentTab lastProblemsDocument;
    private Map<Path,List<Diagnostic>> workspaceSnapshot=Map.of();
    private boolean workspaceTruncated;
    private boolean inspectingJava;
    private Path workspaceScopeInput,workspaceScopeReal;
    private final JScrollPane panel = new JScrollPane(problems);

    CodeTools(Editor e) {
        this.e = e;
        problems.setName("problemsList"); severity.setName("problemsSeverity"); problemFilter.setName("problemsFilter");
        currentFile.setName("problemsCurrentFile"); fixProblem.setName("problemsQuickFix"); goProblem.setName("problemsGoTo");
        problemFilter.putClientProperty("JTextField.placeholderText","Filter path, message, source...");
        problemFilter.getAccessibleContext().setAccessibleName("Filter reported problems");
        severity.getAccessibleContext().setAccessibleName("Problem severity");
        problems.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        problems.setFixedCellHeight(px(27));
        problems.getAccessibleContext().setAccessibleName("Reported problems");
        ToolTipManager.sharedInstance().registerComponent(problems);
        problemControls.setName("problemsControls");problemCount.setName("problemsCount");
        problems.setCellRenderer(new DefaultListCellRenderer(){
            @Override public java.awt.Component getListCellRendererComponent(JList<?> list,Object value,int index,boolean selected,boolean focus){
                putClientProperty("html.disable",true);
                super.getListCellRendererComponent(list,value,index,selected,focus);
                if(value instanceof Problem row){
                    setToolTipText(row.toString());setIconTextGap(px(6));
                    if(row.header()){
                        setIcon(Glyph.file(row.title(),14));
                        setFont(getFont().deriveFont(java.awt.Font.BOLD));
                    }else{
                        setIcon(new SeverityMark(row.issue().getSeverity(),getBackground()));
                    }
                }
                setForeground(DockStyle.readable(getForeground(),getBackground()));
                setBorder(BorderFactory.createEmptyBorder(px(3),px(5),px(3),px(6)));
                return this;
            }
        });
        // Fixed, compact header independent of the diagnostic text width. A
        // long diagnostic stays available as a tooltip rather than shifting
        // the filters/actions off the side of the dock.
        var heading=DockStyle.label("PROBLEMS","problems");
        problemCount.setFont(problemCount.getFont().deriveFont((float)px(11)));
        problemCount.addPropertyChangeListener("text",event->problemCount.setToolTipText(problemCount.getText()));
        var summary=new JPanel(new java.awt.BorderLayout(0,px(3)));summary.setOpaque(false);
        summary.add(heading,java.awt.BorderLayout.NORTH);summary.add(problemCount,java.awt.BorderLayout.CENTER);
        problemFilter.setColumns(1);
        currentFile.setOpaque(false);currentFile.setToolTipText("Show problems only in the active editor file");currentFile.getAccessibleContext().setAccessibleName("Current file");
        var filters=new JPanel(null){
            private int widthForLayout(){return Math.max(1,getWidth()>0?getWidth():px(280));}
            private int heightFor(int width){
                int h=Math.max(problemFilter.getPreferredSize().height,Math.max(severity.getPreferredSize().height,currentFile.getPreferredSize().height));
                return width>=px(400)?h:h*2+px(4);
            }
            @Override public java.awt.Dimension getPreferredSize(){int w=widthForLayout();return new java.awt.Dimension(w,heightFor(w));}
            @Override public void doLayout(){
                int w=widthForLayout(),gap=px(4);
                int h=Math.max(problemFilter.getPreferredSize().height,Math.max(severity.getPreferredSize().height,currentFile.getPreferredSize().height));
                int filterWidth=Math.max(px(85),w-px(140)-px(105)-gap*2);
                if(w>=px(400)){
                    currentFile.setText("Current file");problemFilter.setBounds(0,0,filterWidth,h);
                    severity.setBounds(filterWidth+gap,0,px(140),h);
                    currentFile.setBounds(filterWidth+gap+px(140)+gap,0,Math.max(1,w-filterWidth-px(140)-gap*2),h);
                }else{
                    currentFile.setText(w<px(225)?"Current":"Current file");problemFilter.setBounds(0,0,w,h);
                    int left=Math.max(1,(w-gap)/2);severity.setBounds(0,h+gap,left,h);
                    currentFile.setBounds(left+gap,h+gap,Math.max(1,w-left-gap),h);
                }
            }
        };
        filters.setOpaque(false);filters.add(problemFilter);filters.add(severity);filters.add(currentFile);
        goProblem.setIcon(new Glyph("goTo",14));fixProblem.setIcon(new Glyph("quickFix",14));
        goProblem.setToolTipText("Go to selected problem (Enter)");
        fixProblem.setToolTipText("Quick fixes for selected problem (Alt+Enter)");
        var tools=new JPanel(new java.awt.GridLayout(1,2,px(4),0)){
            @Override public void doLayout(){
                boolean compact=getWidth()<px(220);
                for(java.awt.Component c:getComponents())if(c instanceof JButton button){
                    String label=button==goProblem?"Go to":"Quick Fix...";
                    button.setText(compact?"":label);
                }
                super.doLayout();
            }
        };tools.setOpaque(false);
        for(var button:List.of(goProblem,fixProblem)){
            button.getAccessibleContext().setAccessibleName(button.getText());
            button.putClientProperty("JButton.buttonType","roundRect");
            button.setMargin(new java.awt.Insets(px(4),px(6),px(4),px(6)));
            button.setIconTextGap(px(4));tools.add(button);
        }
        problemControls.setBorder(BorderFactory.createCompoundBorder(DockStyle.divider(0,0,1,0),
                BorderFactory.createEmptyBorder(px(8),px(8),px(8),px(8))));
        problemControls.setLayout(new java.awt.LayoutManager(){
            public void addLayoutComponent(String name,java.awt.Component component){}
            public void removeLayoutComponent(java.awt.Component component){}
            private int available(java.awt.Container parent){
                int width=panel.getViewport().getWidth();
                if(width<=0)width=parent.getWidth();
                if(width<=0)width=px(320);
                var in=parent.getInsets();return Math.max(1,width-in.left-in.right);
            }
            private int filterHeight(int w){
                int h=Math.max(problemFilter.getPreferredSize().height,Math.max(severity.getPreferredSize().height,currentFile.getPreferredSize().height));
                return w>=px(400)?h:h*2+px(4);
            }
            public java.awt.Dimension preferredLayoutSize(java.awt.Container parent){
                int w=available(parent),a=summary.getPreferredSize().height,b=tools.getPreferredSize().height;
                boolean inline=w>=px(850);
                int h=inline?Math.max(Math.max(a,b),filterHeight(w-px(460))):a+filterHeight(w)+b+px(12);
                var in=parent.getInsets();return new java.awt.Dimension(w+in.left+in.right,h+in.top+in.bottom);
            }
            public java.awt.Dimension minimumLayoutSize(java.awt.Container parent){return new java.awt.Dimension(px(160),preferredLayoutSize(parent).height);}
            public void layoutContainer(java.awt.Container parent){
                var in=parent.getInsets();int w=Math.max(1,parent.getWidth()-in.left-in.right),x=in.left,y=in.top;
                int a=summary.getPreferredSize().height,b=tools.getPreferredSize().height;
                if(w>=px(850)){
                    int first=px(208),last=px(240),middle=Math.max(1,w-first-last-px(12)),h=filterHeight(middle);
                    int height=Math.max(Math.max(a,b),h);
                    summary.setBounds(x,y+(height-a)/2,first,a);
                    filters.setBounds(x+first+px(6),y+(height-h)/2,middle,h);
                    tools.setBounds(x+w-last,y+(height-b)/2,last,b);
                }else{
                    int h=filterHeight(w);summary.setBounds(x,y,w,a);y+=a+px(6);
                    filters.setBounds(x,y,w,h);tools.setBounds(x,y+h+px(6),w,b);
                }
            }
        });
        problemControls.add(summary);problemControls.add(filters);problemControls.add(tools);
        panel.setColumnHeaderView(problemControls);
        panel.addComponentListener(new java.awt.event.ComponentAdapter(){
            private int width=-1;
            @Override public void componentResized(java.awt.event.ComponentEvent event){
                if(width!=panel.getWidth()){width=panel.getWidth();problemControls.revalidate();}
            }
        });
        panel.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        severity.addActionListener(a->update()); currentFile.addActionListener(a->update());
        problemFilter.getDocument().addDocumentListener(new javax.swing.event.DocumentListener(){
            public void insertUpdate(javax.swing.event.DocumentEvent e){update();}
            public void removeUpdate(javax.swing.event.DocumentEvent e){update();}
            public void changedUpdate(javax.swing.event.DocumentEvent e){update();}
        });
        problems.addListSelectionListener(a->problemButtons());
        goProblem.addActionListener(a->activateProblem(false)); fixProblem.addActionListener(a->activateProblem(true));
        problems.addMouseListener(new MouseAdapter(){public void mouseClicked(MouseEvent a){if(a.getClickCount()==2)activateProblem(false);}});
        problems.getInputMap().put(KeyStroke.getKeyStroke("ENTER"),"problemGo");
        problems.getActionMap().put("problemGo",new AbstractAction(){public void actionPerformed(ActionEvent a){activateProblem(false);}});
        problems.getInputMap().put(KeyStroke.getKeyStroke("alt ENTER"),"problemFix");
        problems.getActionMap().put("problemFix",new AbstractAction(){public void actionPerformed(ActionEvent a){activateProblem(true);}});
        panel.addHierarchyListener(a->{if((a.getChangeFlags()&HierarchyEvent.SHOWING_CHANGED)!=0){if(panel.isShowing()){update();refreshProblems.start();}else refreshProblems.stop();}});
        problemButtons();
    }

    private record SeverityMark(DiagnosticSeverity severity,java.awt.Color background) implements Icon{
        public int getIconWidth(){return px(13);}
        public int getIconHeight(){return px(13);}
        public void paintIcon(java.awt.Component c,java.awt.Graphics g,int x,int y){
            java.awt.Graphics2D copy=(java.awt.Graphics2D)g.create();
            try{
                copy.setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING,java.awt.RenderingHints.VALUE_ANTIALIAS_ON);
                java.awt.Color color=switch(severity==null?DiagnosticSeverity.Hint:severity){
                    case Error->DockStyle.color("Actions.Red",new java.awt.Color(220,72,80));
                    case Warning->DockStyle.color("Actions.Yellow",new java.awt.Color(194,133,37));
                    case Information->DockStyle.color("Component.accentColor",new java.awt.Color(90,125,210));
                    default->DockStyle.muted(background);
                };
                copy.setColor(ch.framedev.theme.ThemePalette.contrasting(color,background,3.0));
                int w=getIconWidth(),h=getIconHeight();copy.setStroke(new java.awt.BasicStroke(Math.max(1,px(1.5f))));
                copy.drawOval(x+1,y+1,w-3,h-3);
                int mid=x+w/2;
                if(severity==DiagnosticSeverity.Warning||severity==DiagnosticSeverity.Error)copy.drawLine(mid,y+px(3),mid,y+h-px(5));
                copy.fillOval(mid-1,y+h-px(4),px(2),px(2));
            }finally{copy.dispose();}
        }
    }
    void applyTheme(ch.framedev.theme.Theme theme){
        theme.paintToolPanel(panel);theme.paintToolPanel(problemControls);
        problemCount.setForeground(DockStyle.muted(ch.framedev.theme.ThemePalette.surface()));
    }
    JScrollPane problemsPanel(){return panel;}
    void register() {
        var a = e.actions;
        a.register("definition", "Go to definition", this::definition);
        a.register("references", "Find All References", this::references);
        a.register("declaration", "Go to Declaration", this::declaration);
        a.register("typeDefinition", "Go to Type Definition", this::typeDefinition);
        a.register("implementation", "Go to Implementation", this::implementation);
        a.register("renameSymbol", "Rename symbol across project", this::rename);
        a.register("format", "Format document", this::format);
        a.register("formatWith", "Format document with...", () -> format(true));
        a.register("formatLanguageServer","Format with language server",this::formatLanguageServer);
        a.register("quickFix", "Quick fixes and imports…", this::fix);
        a.register("parameterInfo", "Java: Parameter information", this::parameterInfo);
        a.register("javaSymbolDocumentation", "Java: Symbol documentation", this::javaSymbolDocumentation);
        a.register("inspectJavaProject", "Java: Inspect project", this::inspectJavaProject);
        a.register("organizeJavaImports", "Java: Organize imports", this::organizeJavaImports);
        a.register(
                "problems",
                "Problems",
                () -> {
                    update();
                    e.terminals.panel("Problems", panel);
                });
    }

    private static Position position(DocumentTab d) {
        return new Position(
                d.area.getCaretLineNumber(),
                d.area.getCaretPosition() - d.area.getLineStartOffsetOfCurrentLine());
    }

    static int offset(DocumentTab d, Position p) {
        var root = d.area.getDocument().getDefaultRootElement();
        var line = root.getElement(p.getLine());
        int length = d.area.getDocument().getLength();
        if (line == null && p.getLine() == root.getElementCount() && p.getCharacter() == 0)
            return length;
        if (line == null
                || p.getCharacter() < 0
                || p.getCharacter() > line.getEndOffset() - line.getStartOffset())
            throw new IllegalArgumentException("Stale edit position");
        return Math.min(length, line.getStartOffset() + p.getCharacter());
    }

    private final class Feedback extends AbstractParser {
        final DocumentTab d;
        final Timer timer;
        final Timer hoverTimer = new Timer(350, event -> showHover());
        final Timer hideTimer = new Timer(260, event -> hideHover());
        List<Diagnostic> issues = List.of();
        int publishedRevision=-1; long publishedEpoch=-1; Path publishedProject;
        boolean valid(){return d.server!=null && publishedRevision==d.revision && publishedEpoch>=0 && publishedEpoch==d.server.connectionGeneration() && Objects.equals(publishedProject,e.selectedProjectDirectory());}
        Diagnostic hovered;
        JPanel hoverPanel;
        java.awt.Point hoverPoint;
        final MouseAdapter hoverMouse = new MouseAdapter() {
            @Override public void mouseMoved(MouseEvent event) {
                hoverPoint = event.getPoint();
                hoverTimer.restart();
                hideTimer.stop();
                if (hoverPanel != null && diagnosticAt(hoverPoint) != hovered) hideHover();
            }
            @Override public void mouseExited(MouseEvent event) { hoverTimer.stop(); hideTimer.restart(); }
            @Override public void mousePressed(MouseEvent event) { hideHover(); }
        };
        final KeyAdapter hoverKey = new KeyAdapter() {
            @Override public void keyPressed(KeyEvent event) { hideHover(); }
        };

        Diagnostic diagnosticAt(java.awt.Point point) {
            if (point == null || !valid()) return null;
            int pos = d.area.viewToModel2D(point);
            for (Diagnostic diagnostic : issues) {
                try {
                    int start = offset(d, diagnostic.getRange().getStart());
                    int end = Math.max(start + 1, offset(d, diagnostic.getRange().getEnd()));
                    if (pos >= start && pos < end) {
                        var location = d.area.modelToView2D(pos);
                        if (location != null && Math.abs(location.getY() - point.y) < location.getHeight())
                            return diagnostic;
                    }
                } catch (IllegalArgumentException | javax.swing.text.BadLocationException ignored) {}
            }
            return null;
        }

        void installHover() {
            hoverTimer.setRepeats(false);
            hideTimer.setRepeats(false);
            d.area.addMouseMotionListener(hoverMouse);
            d.area.addMouseListener(hoverMouse);
            d.area.addKeyListener(hoverKey);
            ToolTipManager.sharedInstance().unregisterComponent(d.area);
        }

        void hideHover() {
            hoverTimer.stop();
            hideTimer.stop();
            if (hoverPanel != null) {
                var parent = hoverPanel.getParent();
                if (parent != null) { parent.remove(hoverPanel); parent.repaint(); }
                hoverPanel = null;
            }
            hovered = null;
        }

        void showHover() {
            if (feedback.get(d) != this || !d.area.isShowing() || d.completion.isPopupVisible()) return;
            Diagnostic diagnostic = diagnosticAt(hoverPoint);
            if (diagnostic == null) { hideHover(); return; }
            if (hoverPanel != null && diagnostic == hovered) return;
            hideHover();
            hovered = diagnostic;
            var layer = d.area.getRootPane().getLayeredPane();
            var card = new JPanel(new java.awt.BorderLayout(6, 5));
            card.setName("diagnosticHover");
            card.setFocusable(false);
            card.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(e.config.theme.color("accent")),
                    BorderFactory.createEmptyBorder(px(8), px(10), px(6), px(10))));
            String severity = diagnostic.getSeverity() == null ? "Problem" : diagnostic.getSeverity().toString();
            var message = new JTextArea(severity + ": " + diagnostic.getMessage()
                    + (diagnostic.getSource() == null ? "" : " (" + diagnostic.getSource() + ")"));
            message.setName("diagnosticMessage");
            message.setEditable(false);
            message.setFocusable(false);
            message.setLineWrap(true);
            message.setWrapStyleWord(true);
            message.setFont(d.area.getFont());
            card.add(message, java.awt.BorderLayout.CENTER);
            var buttons = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 0));
            var view = new JButton("View Problem");
            view.setFocusable(false);
            view.addActionListener(event -> {
                hideHover();
                if(!valid() || !issues.contains(diagnostic))return;
                e.select(d);
                d.area.setCaretPosition(offset(d, diagnostic.getRange().getStart()));
                update();
                e.terminals.panel("Problems", panel);
            });
            var fix = new JButton("Quick Fix...");
            fix.setName("diagnosticQuickFix");
            fix.setFocusable(false);
            fix.addActionListener(event -> {
                hideHover();
                if (feedback.get(d) != this || !valid() || !issues.contains(diagnostic)) return;
                e.select(d);
                d.area.setCaretPosition(offset(d, diagnostic.getRange().getStart()));
                fix(d, List.of(diagnostic), diagnostic.getRange());
            });
            var copy = new JButton("Copy");
            copy.setFocusable(false);
            copy.addActionListener(event -> java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new java.awt.datatransfer.StringSelection(diagnostic.getMessage()), null));
            buttons.add(view); buttons.add(fix); buttons.add(copy);
            card.add(buttons, java.awt.BorderLayout.SOUTH);
            var stay = new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent event) { hideTimer.stop(); }
                @Override public void mouseExited(MouseEvent event) { hideTimer.restart(); }
            };
            card.addMouseListener(stay); message.addMouseListener(stay); buttons.addMouseListener(stay);
            view.addMouseListener(stay); fix.addMouseListener(stay); copy.addMouseListener(stay);
            e.config.theme.paintToolPanel(card);
            int width = Math.min(520, Math.max(180, layer.getWidth() - 16));
            message.setSize(width - 24, Short.MAX_VALUE);
            int height = Math.min(layer.getHeight(), Math.max(75, message.getPreferredSize().height + 49));
            var pos = SwingUtilities.convertPoint(d.area, hoverPoint, layer);
            int x = Math.clamp(pos.x, 0, Math.max(0, layer.getWidth() - width));
            int y = pos.y >= height + 12 ? pos.y - height - 9 : Math.min(pos.y + 20, Math.max(0, layer.getHeight() - height));
            hoverPanel = card;
            layer.add(card, JLayeredPane.POPUP_LAYER);
            card.setBounds(x, y, width, height);
            card.revalidate();
            layer.repaint();
        }

        void uninstallHover() {
            hideHover();
            d.area.removeMouseListener(hoverMouse);
            d.area.removeMouseMotionListener(hoverMouse);
            d.area.removeKeyListener(hoverKey);
            ToolTipManager.sharedInstance().registerComponent(d.area);
        }

        Feedback(DocumentTab d) {
            this.d = d;
            timer =
                    new Timer(
                            450,
                            a -> {
                                if (d.server != null
                                        && d.area.getDocument().getLength() <= 1_000_000)
                                    d.server.sync(d.area.getText());
                            });
            timer.setRepeats(false);
        }

        void publish(List<Diagnostic> values) {
            if (feedback.get(d) != this || d.server==null || d.area.getDocument().getLength()>1_000_000
                    || !d.server.diagnosticsMatch(d.area.getText())) return;
            issues = values.stream().filter(issue->issue!=null&&issue.getRange()!=null&&issue.getRange().getStart()!=null&&issue.getRange().getEnd()!=null&&issue.getMessage()!=null).limit(5000).toList();
            publishedRevision=d.revision;publishedEpoch=d.server==null?-1:d.server.connectionGeneration();publishedProject=e.selectedProjectDirectory();
            d.area.forceReparsing(this);
            update();
        }

        @Override
        public ParseResult parse(RSyntaxDocument doc, String style) {
            var result = new DefaultParseResult(this);
            result.setParsedLines(0, d.area.getLineCount() - 1);
            for (var issue : valid()?issues:List.<Diagnostic>of()) {
                try {
                    int start = offset(d, issue.getRange().getStart()),
                            end = offset(d, issue.getRange().getEnd());
                    if (start >= doc.getLength()) continue;
                    var notice =
                            new DefaultParserNotice(
                                    this,
                                    issue.getMessage(),
                                    issue.getRange().getStart().getLine(),
                                    start,
                                    Math.max(1, end - start));
                    notice.setLevel(
                            issue.getSeverity() == DiagnosticSeverity.Error
                                    ? ParserNotice.Level.ERROR
                                    : issue.getSeverity() == DiagnosticSeverity.Warning
                                            ? ParserNotice.Level.WARNING
                                            : ParserNotice.Level.INFO);
                    result.addNotice(notice);
                } catch (IllegalArgumentException ignored) {
                }
            }
            return result;
        }
    }

    void attach(DocumentTab d) {
        boolean first = !Boolean.TRUE.equals(d.area.getClientProperty("navigation"));
        if (first) {
            d.area.putClientProperty("navigation", true);
            installNavigationMenu(d);
            d.area.addMouseListener(
                    new MouseAdapter() {
                        public void mouseClicked(MouseEvent event) {
                            if ((Platform.MAC ? event.isMetaDown() : event.isControlDown())
                                    && SwingUtilities.isLeftMouseButton(event)) {
                                e.select(d);
                                d.area.setCaretPosition(
                                        Math.max(0, d.area.viewToModel2D(event.getPoint())));
                                definition();
                            }
                        }
                    });
        }
        detach(d);
        var f = new Feedback(d);
        feedback.put(d, f);
        if (d.server != null) {
            d.area.addParser(f);
            d.server.listen(f::publish);
            f.installHover();
            f.timer.restart();
            d.completion.accepted = item -> imports(d, item);
        }
    }

    void detach(DocumentTab d) {
        var f = feedback.remove(d);
        if (f != null) {
            f.timer.stop();
            f.uninstallHover();
            d.area.removeParser(f);
            update();
        }
        d.completion.accepted = null;
    }

    void changed(DocumentTab d) {
        var f = feedback.get(d);
        if (f != null && d.server != null) {
            f.hideHover();
            if (!f.issues.isEmpty()) {
                f.issues = List.of();f.publishedRevision=-1;
                d.area.forceReparsing(f);
                update();
            }
            f.timer.restart();
        }
    }

    private record WorkspaceProblems(Map<Path,List<Diagnostic>> issues,boolean truncated){}
    private WorkspaceProblems collectWorkspaceProblems(){
        var selected=e.selectedProjectDirectory();
        if(!Objects.equals(selected,workspaceScopeInput)){
            workspaceScopeInput=selected;workspaceScopeReal=null;
            if(selected!=null)try{workspaceScopeReal=selected.toRealPath();}catch(IOException|SecurityException ignored){}
        }
        var root=workspaceScopeReal;
        if(root==null)return new WorkspaceProblems(Map.of(),false);
        var openPaths=new HashSet<Path>();
        for(var d:feedback.keySet())if(d.path!=null)openPaths.add(d.path.toAbsolutePath().normalize());
        var seen=new HashSet<Path>();
        var combined=new TreeMap<Path,List<Diagnostic>>();
        boolean truncated=false;
        for(var d:feedback.keySet()){
            if(d.server==null || !"java".equalsIgnoreCase(d.language) || d.path==null ||
                    !d.path.startsWith(root) || !seen.add(d.server.workspaceRoot()))continue;
            truncated|=d.server.workspaceProblemsTruncated();
            for(var entry:d.server.workspaceProblems().entrySet()){
                Path file=entry.getKey();
                if(file.startsWith(root) && !openPaths.contains(file))combined.putIfAbsent(file,entry.getValue());
            }
        }
        return new WorkspaceProblems(Collections.unmodifiableMap(combined),truncated);
    }
    private void refreshCurrentProblems(){
        var workspace=collectWorkspaceProblems();
        if(!workspaceSnapshot.equals(workspace.issues()) || workspaceTruncated!=workspace.truncated()){update();return;}
        if(currentFile.isSelected()&&lastProblemsDocument!=e.current()){update();return;}
        for(int i=0;i<problems.getModel().getSize();i++){
            var row=problems.getModel().getElementAt(i);
            if(row.header()&&!currentProblemOrHeader(row)){update();return;}
        }
    }
    private boolean currentProblemOrHeader(Problem row){return row.closedFile()?workspaceSnapshot.containsKey(row.file()):feedback.get(row.document())==row.owner()&&row.owner().valid();}
    private boolean currentProblem(Problem row) {
        return row!=null && !row.header() && (row.closedFile()?workspaceSnapshot.getOrDefault(row.file(),List.of()).contains(row.issue()):feedback.get(row.document())==row.owner()
                && row.owner().issues.contains(row.issue()) && row.owner().valid());
    }
    private void problemButtons(){
        boolean available=currentProblem(problems.getSelectedValue());
        goProblem.setEnabled(available); fixProblem.setEnabled(available && !problems.getSelectedValue().closedFile() && !problems.getSelectedValue().document().readOnly());
    }
    private void activateProblem(boolean quickFix){
        var row=problems.getSelectedValue();
        if(!currentProblem(row)){update();e.status.setText("Problem changed; wait for refreshed diagnostics");return;}
        if(row.closedFile()){
            var latest=collectWorkspaceProblems();
            if(!latest.issues().getOrDefault(row.file(),List.of()).contains(row.issue()) || !Files.isRegularFile(row.file())){
                update();e.status.setText("Project problem changed; inspect again");return;
            }
            if(quickFix){e.status.setText("Open the file first to request a fresh Quick Fix");return;}
            try{
                Path real=row.file().toRealPath();
                if(!real.equals(row.file())){update();return;}
                e.navigation.mark();e.open(real);
                var opened=e.current();
                if(opened!=null && real.equals(opened.path)){
                    opened.area.setCaretPosition(offset(opened,row.issue().getRange().getStart()));
                    opened.area.requestFocusInWindow();
                }
            }catch(IOException|IllegalArgumentException stale){e.status.setText("Project problem location changed");}
            return;
        }
        var d=row.document();
        try{
            int at=offset(d,row.issue().getRange().getStart());
            e.navigation.mark(); e.select(d);d.area.setCaretPosition(at);d.area.requestFocusInWindow();
            if(quickFix&&!d.readOnly())fix(d,List.of(row.issue()),row.issue().getRange());
        }catch(IllegalArgumentException stale){update();e.status.setText("Problem location changed");}
    }
    void update() {
        var hits = new ArrayList<Problem>();
        var workspace=collectWorkspaceProblems();
        workspaceSnapshot=workspace.issues();workspaceTruncated=workspace.truncated();
        var previous=problems.getSelectedValue();
        int total=0,shown=0;
        lastProblemsDocument=e.current();
        String query=problemFilter.getText().strip().toLowerCase(Locale.ROOT);
        String filter=(String)severity.getSelectedItem();
        for(var entry:feedback.entrySet()){
            var d=entry.getKey();var f=entry.getValue();
            if(!f.valid() || (currentFile.isSelected()&&d!=lastProblemsDocument))continue;
            total+=f.issues.size();
            var rows=new ArrayList<Problem>();
            for(var issue:f.issues){
                String level=Objects.toString(issue.getSeverity(),"Other");
                if(!"All severities".equals(filter)&&!level.equals(filter))continue;
                String text=(Objects.toString(d.path,d.title())+" "+issue.getMessage()+" "+Objects.toString(issue.getSource(),"")).toLowerCase(Locale.ROOT);
                if(!text.contains(query))continue;
                rows.add(new Problem(d,issue,f));
            }
            if(rows.isEmpty())continue;
            rows.sort(Comparator.comparingInt((Problem p)->p.issue().getSeverity()==null?5:p.issue().getSeverity().getValue())
                    .thenComparingInt(p->p.issue().getRange().getStart().getLine()).thenComparingInt(p->p.issue().getRange().getStart().getCharacter()));
            hits.add(new Problem(d,null,f));hits.addAll(rows);shown+=rows.size();
        }
        if(!currentFile.isSelected())for(var entry:workspaceSnapshot.entrySet()){
            total+=entry.getValue().size();var rows=new ArrayList<Problem>();
            for(var issue:entry.getValue()){
                String level=Objects.toString(issue.getSeverity(),"Other");
                if(!"All severities".equals(filter)&&!level.equals(filter))continue;
                if(!(entry.getKey()+" "+issue.getMessage()+" "+Objects.toString(issue.getSource(),"")).toLowerCase(Locale.ROOT).contains(query))continue;
                rows.add(new Problem(null,entry.getKey(),issue,null));
            }
            if(rows.isEmpty())continue;
            rows.sort(Comparator.comparingInt((Problem p)->p.issue().getSeverity()==null?5:p.issue().getSeverity().getValue())
                    .thenComparingInt(p->p.issue().getRange().getStart().getLine()).thenComparingInt(p->p.issue().getRange().getStart().getCharacter()));
            hits.add(new Problem(null,entry.getKey(),null,null));hits.addAll(rows);shown+=rows.size();
        }
        problems.setListData(hits.toArray(Problem[]::new));
        if(previous!=null&&hits.contains(previous))problems.setSelectedValue(previous,true);
        problemCount.setText(shown+" of "+total+" reported problems"+(workspaceTruncated?" (limit reached)":""));
        problemButtons();
    }
    private <T> void request(
            DocumentTab d,
            BiFunction<TextDocumentService, TextDocumentIdentifier, CompletableFuture<T>> op,
            Consumer<T> display) {
        if (d.server == null) {
            e.status.setText("No server configured for " + d.language);
            return;
        }
        var server = d.server;
        var selectedProject=e.selectedProjectDirectory();
        int rev = d.revision;
        e.status.setText("Waiting for " + d.language + " server…");
        var epoch = new java.util.concurrent.atomic.AtomicLong(-1);
        server.query(d.area.getText(), (service,id) -> {
                    epoch.set(server.connectionGeneration());
                    return op.apply(service,id);
                }, 45)
                .whenCompleteAsync(
                        (value, error) -> {
                            if (d.server != server || !feedback.containsKey(d) || !Objects.equals(selectedProject,e.selectedProjectDirectory())) return;
                            if (rev != d.revision) {
                                e.status.setText("Document changed · retry command");
                                return;
                            }
                            if (error != null) {
                                e.status.setText("Server unavailable or command unsupported");
                                e.status.setToolTipText(error.toString());
                                return;
                            }
                            if (epoch.get() < 0 || epoch.get() != server.connectionGeneration()) {
                                e.status.setText("Language server reconnected; retry command");
                                return;
                            }
                            e.status();
                            if (value == null) {
                                e.status.setText("No result");
                                return;
                            }
                            try {
                                display.accept(value);
                            } catch (Exception ex) {
                                e.error(ex);
                            }
                        },
                        SwingUtilities::invokeLater);
    }

    private void installNavigationMenu(DocumentTab d) {
        JPopupMenu popup = d.area.getPopupMenu();
        if (popup == null) return;
        var navigate = new JMenu("Navigate");
        for (String[] option : new String[][] {
            {"Go to Definition", "definition"}, {"Go to Declaration", "declaration"},
            {"Go to Type Definition", "typeDefinition"}, {"Go to Implementation", "implementation"},
            {"Find All References", "references"}, {"Rename Symbol...", "renameSymbol"}, {"Quick Fix...", "quickFix"},
            {"Java: Parameter Information", "parameterInfo"}, {"Java: Symbol Documentation", "javaSymbolDocumentation"}, {"Java: Organize Imports", "organizeJavaImports"}, {"Java: Inspect Project", "inspectJavaProject"}
        }) {
            var item = new JMenuItem(option[0]);
            item.addActionListener(event -> { e.select(d); e.actions.get(option[1]).actionPerformed(event); });
            navigate.add(item);
        }
        popup.addSeparator();
        popup.add(navigate);
        var reload=e.project.reloadItem(() -> d.readOnly() ? null : d.path);popup.add(reload);
        var contributed=new JMenu("Extension Actions");contributed.setVisible(false);popup.add(contributed);
        popup.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent event) {
                navigate.setEnabled(d.server != null);contributed.removeAll();
                e.project.updateReloadItem(reload, d.readOnly() ? null : d.path);
                Workspace.addExtensionActions(contributed,e.actions.values().stream()
                        .filter(action->Boolean.TRUE.equals(action.getValue(Workspace.EXTENSION_CONTEXT))).toList(),action->{
                    var item=new JMenuItem(String.valueOf(action.getValue(Action.NAME)),(Icon)action.getValue(Action.SMALL_ICON));item.setEnabled(action.isEnabled());
                    item.addActionListener(click->{e.select(d);action.actionPerformed(click);});return item;
                });
                contributed.setVisible(contributed.getItemCount()>0);
            }
            public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent event) {}
            public void popupMenuCanceled(javax.swing.event.PopupMenuEvent event) {}
        });
        d.area.addMouseListener(new MouseAdapter() {
            private void selectAt(MouseEvent event) {
                if (event.isPopupTrigger() && d.area.getSelectionStart() == d.area.getSelectionEnd()) {
                    d.area.setCaretPosition(Math.max(0, d.area.viewToModel2D(event.getPoint())));
                }
            }
            @Override public void mousePressed(MouseEvent event) { selectAt(event); }
            @Override public void mouseReleased(MouseEvent event) { selectAt(event); }
        });
    }

    void definition() {
        var d = e.current();
        if (d == null) return;
        var p = position(d);
        request(d, (s, id) -> s.definition(new DefinitionParams(id, p)), value -> locationResult(d, "Definitions", value));
    }

    void declaration() {
        var d = e.current(); if (d == null) return;
        request(d, (s,id) -> s.declaration(new DeclarationParams(id,position(d))), value -> locationResult(d,"Declarations",value));
    }

    void typeDefinition() {
        var d = e.current(); if (d == null) return;
        request(d, (s,id) -> s.typeDefinition(new TypeDefinitionParams(id,position(d))), value -> locationResult(d,"Type definitions",value));
    }

    void implementation() {
        var d = e.current(); if (d == null) return;
        request(d, (s,id) -> s.implementation(new ImplementationParams(id,position(d))), value -> locationResult(d,"Implementations",value));
    }

    void references() {
        var d = e.current(); if (d == null) return;
        var p = position(d);
        WorkspaceRefactor.snapshots(e, d);
        request(d, (s,id) -> s.references(new ReferenceParams(id,p,new ReferenceContext(true))),
                values -> ReferenceResults.show(e, d, values, location -> openClassReference(d, location)));
    }

    private void locationResult(DocumentTab d, String title,
            org.eclipse.lsp4j.jsonrpc.messages.Either<List<? extends Location>, List<? extends LocationLink>> value) {
        if (value.isLeft()) locations(d,title,value.getLeft(),true);
        else locations(d,title,value.getRight().stream()
                .map(link -> new Location(link.getTargetUri(),link.getTargetSelectionRange())).toList(),true);
    }

    private void locations(DocumentTab source, String title, List<? extends Location> values, boolean jump) {
        var hits = new ArrayList<ProjectTools.Item>();
        for (var loc : values) {
            var uri = URI.create(loc.getUri());
            var pos = loc.getRange().getStart();
            if ("jdt".equals(uri.getScheme())) {
                hits.add(new ProjectTools.Item(uri.getPath() + ":" + (pos.getLine()+1), () -> openClassReference(source,loc)));
                continue;
            }
            if (!"file".equals(uri.getScheme())) continue;
            var hit = e.project.hit(e.projectDirectory(),Path.of(uri),pos.getLine(),pos.getCharacter(),"");
            hits.add(new ProjectTools.Item(hit.label(), () -> {
                hit.action().run();
                var target = e.current();
                if (target != null && jump) try {
                    target.area.select(offset(target,loc.getRange().getStart()),offset(target,loc.getRange().getEnd()));
                } catch (IllegalArgumentException ignored) {}
            }));
        }
        if (hits.isEmpty()) { e.status.setText("No " + title.toLowerCase(Locale.ROOT) + " available"); return; }
        if (jump && hits.size() == 1) hits.getFirst().action().run();
        else ProjectTools.results(e,title,hits);
    }

    private void openClassReference(DocumentTab source, Location location) {
        if (source.server == null) return;
        e.status.setText("Opening library source...");
        String editedText = source.area.getText();
        int point = source.area.getCaretPosition(), left = point, right = point;
        while (left > 0 && Character.isJavaIdentifierPart(editedText.charAt(left-1))) left--;
        while (right < editedText.length() && Character.isJavaIdentifierPart(editedText.charAt(right))) right++;
        final String symbol = editedText.substring(left,right);
        source.server.classFileContents(location.getUri()).whenCompleteAsync((text, error) -> {
            if (error != null || text == null || text.isBlank()) {
                e.status.setText("Library source unavailable");
                return;
            }
            String path = URI.create(location.getUri()).getPath();
            String title = path.substring(path.lastIndexOf('/')+1);
            DocumentTab target;
            try { target=e.openReadOnlySource(title,location.getUri(),text); }
            catch (IOException ex) { e.error(ex); return; }
            var area=target.area;
            try {
                int start = textOffset(area,location.getRange().getStart());
                int end = textOffset(area,location.getRange().getEnd());
                area.select(start,Math.max(start,end));
                if (!symbol.isBlank() && (area.getSelectedText()==null || !area.getSelectedText().contains(symbol))) {
                    var match=java.util.regex.Pattern.compile("\\b"+java.util.regex.Pattern.quote(symbol)+"\\s*\\(").matcher(text);
                    if (match.find()) area.select(match.start(),match.start()+symbol.length());
                }
            } catch (Exception ignored) { area.setCaretPosition(0); }
            area.requestFocusInWindow();
            try { area.scrollRectToVisible(area.modelToView2D(area.getCaretPosition()).getBounds()); } catch(Exception ignored) {}
            e.status.setText("Opened " + title);
        },SwingUtilities::invokeLater);
    }

    private static int textOffset(org.fife.ui.rsyntaxtextarea.RSyntaxTextArea area, Position position) throws javax.swing.text.BadLocationException {
        return Math.min(area.getDocument().getLength(),area.getLineStartOffset(position.getLine()) + position.getCharacter());
    }
    void rename() {
        var d = e.current();
        if (d == null || d.readOnly() || d.path == null || d.server == null) {
            e.status.setText("Open an editable source file with language-server support");
            return;
        }
        var p = position(d);
        String source = d.area.getText();
        int revision = d.revision;
        int left = d.area.getCaretPosition(), right = left;
        while (left > 0 && Character.isJavaIdentifierPart(source.charAt(left - 1))) left--;
        while (right < source.length() && Character.isJavaIdentifierPart(source.charAt(right))) right++;
        String originalName = source.substring(left, right);
        String name = (String) JOptionPane.showInputDialog(e, "New symbol name",
                "Rename Symbol", JOptionPane.PLAIN_MESSAGE, null, null, originalName);
        if (name == null || name.isBlank() || name.equals(originalName)) return;
        if (!name.equals(name.strip()) || revision != d.revision) {
            e.status.setText("Invalid symbol name or changed document; retry rename");
            return;
        }
        try {
            Path root = WorkspaceRefactor.scope(e, d);
            WorkspaceRefactor.checkedPath(root, d.path.toUri().toString(), true);
            var snapshots = WorkspaceRefactor.snapshots(e, d);
            var server = d.server;
            long startedAt = System.currentTimeMillis();
            e.status.setText("Finding semantic changes across project...");
            var epoch = new java.util.concurrent.atomic.AtomicLong(-1);
            server.rename(source, p, name, epoch::set).whenCompleteAsync((edit, error) -> {
                if (d.server != server || !feedback.containsKey(d)) return;
                if (error != null) {
                    e.status.setText("Rename unavailable: " + Objects.toString(error.getCause(), error.toString()));
                    return;
                }
                if (edit == null) { e.status.setText("No safe rename available"); return; }
                try {
                    if (epoch.get() < 0 || epoch.get() != server.connectionGeneration()
                            || !root.equals(WorkspaceRefactor.scope(e,d)) || revision != d.revision)
                        throw new IOException("Project or document changed during rename");
                    var plan = WorkspaceRefactor.plan(root, edit, snapshots, startedAt);
                    if ("java".equalsIgnoreCase(d.language))
                        plan = WorkspaceRefactor.completeJavaTypeMove(root, plan, originalName, name);
                    if (plan.targets().isEmpty()) { e.status.setText("No changes"); return; }
                    if (!WorkspaceRefactor.preview(e, root, plan, "Rename Symbol: " + name)) {
                        e.status.setText("Rename cancelled; no changes made");
                        return;
                    }
                    if (epoch.get() != server.connectionGeneration())
                        throw new IOException("Language server reconnected while preview was open; retry rename.");
                    WorkspaceRefactor.apply(e, plan, d);
                } catch (Exception ex) { e.error(ex); }
            }, SwingUtilities::invokeLater);
        } catch (Exception ex) { e.error(ex); }
    }

    /** Explicit formatting route for a ready server that actually advertised document formatting. */
    void formatLanguageServer(){
        var d=e.current();
        if(d==null||d.readOnly()||d.path==null||d.server==null||!d.server.supports(ch.framedev.editor.LanguageServers.SemanticOperation.FORMATTING))return;
        var profile=e.profileName();var path=d.path;String before=d.area.getText();var options=new FormattingOptions(d.area.getTabSize(),d.area.getTabsEmulated());
        request(d,(service,id)->service.formatting(new DocumentFormattingParams(id,options)),edits->{
            if(!Objects.equals(profile,e.profileName())||d!=e.current()||!Objects.equals(path,d.path)||d.readOnly()||edits.size()>4096)return;
            long size=0;
            for(var edit:edits){if(edit==null||edit.getNewText()==null)return;size+=edit.getNewText().length();if(size>4_000_000)return;}
            // Validate the full batch before any change; apply as one undoable buffer edit.
            String after=WorkspaceRefactor.applyText(before,edits);if(after.equals(before)){e.status.setText("Already formatted");return;}
            replace(d,List.of(new Replacement(0,before.length(),after)));e.status.setText("Formatted with language server; save explicitly when ready");
        });
    }

    void format() { format(false); }

    void format(boolean choose) {
        var d = e.current();
        if (d == null || d.readOnly()) return;
        var available = e.formatters(d.language);
        ExtensionHost.FormatterEntry selected = null;
        if (!available.isEmpty()) {
            if (choose || available.size() > 1) {
                var names = new ArrayList<String>(); names.add("Built-in / language server");
                available.forEach(f -> names.add(f.title()));
                Object pick = JOptionPane.showInputDialog(e,"Select formatter","Format document with",JOptionPane.PLAIN_MESSAGE,null,names.toArray(),names.get(1));
                if (pick == null) return;
                int index = names.indexOf(pick);
                if (index>0) selected=available.get(index-1);
            } else selected=available.getFirst();
        }
        var formatter = selected;
        var source = d.area.getText();
        int revision = d.revision;
        String language = d.language;
        int width = d.area.getTabSize();
        e.status.setText("Formatting " + language + "…");
        record FormatResult(String text, Exception failure) {}
        ProjectTools.background(
                e,
                () -> {
                    try {
                        return new FormatResult(formatter == null ? SourceFormatter.format(language, source, width) : formatter.formatter().format(source,width),null);
                    } catch (NoSuchFileException missing) {
                        return new FormatResult(null,null);
                    } catch (Exception failure) {
                        return new FormatResult(null,failure);
                    }
                },
                formatted -> {
                    if (!feedback.containsKey(d)
                            || d.revision != revision
                            || !language.equals(d.language)
                            || (formatter != null && !e.formatters(language).contains(formatter))) {
                        e.status.setText("Formatting skipped · document changed");
                        return;
                    }
                    if (formatted.failure()!=null) {
                        e.status.setText("Formatting failed: " + language);
                        e.error(new IOException("Cannot format "+language+": "+Objects.toString(formatted.failure().getMessage(),formatted.failure().toString()),formatted.failure()));
                        return;
                    }
                    String result=formatted.text();
                    if (result == null) {
                        fallback(d);
                        return;
                    }
                    if (source.equals(result)) {
                        e.status.setText("Already formatted");
                        return;
                    }
                    int line = d.area.getCaretLineNumber(),
                            col =
                                    d.area.getCaretPosition()
                                            - d.area.getLineStartOffsetOfCurrentLine();
                    d.area.beginAtomicEdit();
                    try {
                        d.area.replaceRange(result, 0, source.length());
                        var lines = d.area.getDocument().getDefaultRootElement();
                        var row = lines.getElement(Math.min(lines.getElementCount() - 1, line));
                        d.area.setCaretPosition(
                                Math.min(row.getStartOffset() + col, row.getEndOffset() - 1));
                    } finally {
                        d.area.endAtomicEdit();
                    }
                    e.status.setText("Formatted · " + d.title());
                });
    }

    private void fallback(DocumentTab d) {
        // JSON/XML/YAML always have built-in implementations; never route a failed
        // parser through a lenient fallback that could modify invalid input.
        if (Set.of("JSON","XML","YAML").contains(d.language.toUpperCase(Locale.ROOT))) {
            e.status.setText("No applicable formatter for " + d.language);
            return;
        }
        int size = d.area.getTabSize();
        request(
                d,
                (s, id) ->
                        s.formatting(
                                new DocumentFormattingParams(
                                        id, new FormattingOptions(size, true))),
                edits -> apply(d, edits));
    }

    private void imports(DocumentTab d, CompletionItem item) {
        if (item.getAdditionalTextEdits() != null && !item.getAdditionalTextEdits().isEmpty()) {
            apply(d, item.getAdditionalTextEdits());
            return;
        }
        if (item.getData() == null || d.server == null) return;
        var server = d.server;
        long epoch = server.connectionGeneration();
        if (epoch < 0) return;
        int rev = d.revision;
        server.query(d.area.getText(), (s, id) -> {
                    if (epoch != server.connectionGeneration())
                        return CompletableFuture.failedFuture(new IllegalStateException("Completion server reconnected"));
                    return s.resolveCompletionItem(item);
                })
                .thenAcceptAsync(
                        resolved -> {
                            if (rev != d.revision
                                    || server != d.server
                                    || epoch != server.connectionGeneration()
                                    || !feedback.containsKey(d)
                                    || resolved == null) return;
                            if (resolved.getAdditionalTextEdits() != null)
                                apply(d, resolved.getAdditionalTextEdits());
                        },
                        SwingUtilities::invokeLater);
    }

    private void inspectJavaProject(){
        var d=e.current();var project=e.selectedProjectDirectory();
        if(d==null || d.server==null || !"java".equalsIgnoreCase(d.language) || project==null)return;
        if(inspectingJava){e.status.setText("Java project inspection already running");return;}
        var server=d.server;
        workspaceScopeInput=null; // refresh canonical root for an explicit new inspection
        inspectingJava=true;
        e.status.setText("Inspecting Java project using JDT LS...");
        currentFile.setSelected(false);update();e.terminals.panel("Problems",panel);
        server.inspectJavaWorkspace(d.area.getText()).whenCompleteAsync((result,error)->{
            inspectingJava=false;
            if(d.server!=server || !Objects.equals(project,e.selectedProjectDirectory()))return;
            update();
            if(error!=null){e.status.setText("Java project inspection failed; retry after server is ready");return;}
            e.status.setText(switch(result){
                case SUCCEED -> "Java inspection finished; showing reported diagnostics";
                case WITH_ERROR -> "Java inspection found errors; see Problems";
                case CANCELLED -> "Java inspection cancelled";
                case FAILED -> "Java inspection failed";
                case UNKNOWN -> "Java inspection returned an unknown status";
            });
        },SwingUtilities::invokeLater);
    }

    private void parameterInfo() {
        var d = e.current();
        if (d == null || !"java".equalsIgnoreCase(d.language)) return;
        var p = position(d);
        request(d, (service,id) -> service.signatureHelp(new SignatureHelpParams(id,p)), help -> {
            if (e.current() != d || !p.equals(position(d))) return;
            var labels = new StringJoiner("\n");
            if (help.getSignatures() != null) {
                int active = help.getActiveSignature() == null ? 0 : help.getActiveSignature();
                for (int i = 0; i < help.getSignatures().size(); i++) {
                    var info = help.getSignatures().get(i);
                    if (info == null || info.getLabel() == null) continue;
                    labels.add((i == active ? "> " : "  ") + info.getLabel());
                    Integer parameter = info.getActiveParameter() == null ? help.getActiveParameter() : info.getActiveParameter();
                    if (i == active && parameter != null && info.getParameters() != null
                            && parameter >= 0 && parameter < info.getParameters().size()) {
                        var label = info.getParameters().get(parameter).getLabel();
                        if (label != null && label.isLeft()) labels.add("Active parameter: " + label.getLeft());
                        else if (label != null && label.getRight() != null) {
                            int start = label.getRight().getFirst(), end = label.getRight().getSecond();
                            if (start >= 0 && end >= start && end <= info.getLabel().length())
                                labels.add("Active parameter: " + info.getLabel().substring(start,end));
                        }
                    }
                }
            }
            if (labels.length() == 0) { e.status.setText("No parameter information at caret"); return; }
            var area = new JTextArea(labels.toString(), Math.min(12, labels.toString().split("\n").length+1), 56);
            area.setName("javaSignatureInformation");
            area.setEditable(false);
            area.setLineWrap(true);
            area.setWrapStyleWord(true);
            area.setCaretPosition(0);
            JOptionPane.showMessageDialog(e, new JScrollPane(area), "Java parameter information", JOptionPane.INFORMATION_MESSAGE);
        });
    }

    // Accept the legacy LSP MarkedString response as well as current MarkupContent.
    @SuppressWarnings("deprecation")
    private void javaSymbolDocumentation() {
        var d = e.current();
        if (d == null || !"java".equalsIgnoreCase(d.language)) return;
        var p = position(d);
        request(d, (service,id) -> service.hover(new HoverParams(id,p)), hover -> {
            if (e.current() != d || !p.equals(position(d))) return;
            var content = hover.getContents();
            if (content == null) { e.status.setText("No symbol documentation at caret"); return; }
            var documentation = new StringJoiner("\n\n");
            if (content.isRight() && content.getRight() != null) {
                documentation.add(Objects.toString(content.getRight().getValue(),""));
            } else if (content.isLeft() && content.getLeft() != null) {
                for(var piece:content.getLeft()){
                    if(piece==null)continue;
                    if(piece.isLeft())documentation.add(Objects.toString(piece.getLeft(),""));
                    else if(piece.getRight()!=null)documentation.add(Objects.toString(piece.getRight().getValue(),""));
                }
            }
            if(documentation.toString().isBlank()){e.status.setText("No symbol documentation at caret");return;}
            // Server content is displayed as plain text; never execute or load markup.
            var area = new JTextArea(documentation.toString(), 16, 64);
            area.setName("javaSymbolDocumentation");
            area.setEditable(false);area.setLineWrap(true);area.setWrapStyleWord(true);area.setCaretPosition(0);
            JOptionPane.showMessageDialog(e,new JScrollPane(area),"Java symbol documentation",JOptionPane.INFORMATION_MESSAGE);
        });
    }

    /** Opt-in save and explicit paste only. Never apply multi-file or non-import changes automatically. */
    void automaticOrganizeImports(DocumentTab d,Runnable afterApplied){
        if(d==null||d.path==null||d.readOnly()||!"java".equalsIgnoreCase(d.language)||d.server==null)return;
        var server=d.server;var revision=d.revision;var project=e.selectedProjectDirectory();var path=d.path;
        if(server.connectionGeneration()<0){e.status.setText("Java server not ready; use Organize Imports manually");return;}
        long epoch=server.connectionGeneration(),started=System.currentTimeMillis();
        String original=d.area.getText();
        Path scope;
        try{scope=WorkspaceRefactor.scope(e,d);WorkspaceRefactor.checkedPath(scope,path.toUri().toString(),true);}
        catch(IOException invalid){return;}
        var snapshots=WorkspaceRefactor.snapshots(e,d);
        var context=new CodeActionContext(List.of());context.setOnly(List.of("source.organizeImports"));context.setTriggerKind(CodeActionTriggerKind.Invoked);
        var position=position(d);
        server.query(original,(svc,id)->svc.codeAction(new CodeActionParams(id,new Range(position,position),context)).thenCompose(values->{
            if(values==null)return CompletableFuture.completedFuture(null);
            var choices=QuickFixPlanner.choices(values,List.of(),"source.organizeImports",server.supportsCodeActionResolve());
            if(choices.size()!=1)return CompletableFuture.completedFuture(null);
            var choice=choices.getFirst();
            if(choice.edit()!=null)return CompletableFuture.completedFuture(choice.edit());
            return svc.resolveCodeAction(choice.unresolved()).thenApply(resolved->QuickFixPlanner.textEdit(resolved,null));
        }),8).whenCompleteAsync((edit,failure)->{
            if(e.current()!=d||d.server!=server||d.revision!=revision||!Objects.equals(path,d.path)||
                    !Objects.equals(project,e.selectedProjectDirectory())||server.connectionGeneration()!=epoch)return;
            if(failure!=null||edit==null){e.status.setText("Java imports not changed; use Organize Imports manually");return;}
            try{
                var plan=WorkspaceRefactor.plan(scope,edit,snapshots,started);
                if(plan.targets().isEmpty()&&plan.moves().isEmpty())return;
                if(!plan.moves().isEmpty()||plan.targets().size()!=1||!plan.targets().getFirst().path().equals(path.toRealPath())||
                        !JavaImportEdits.onlyImports(original,plan.targets().getFirst().after())){
                    e.status.setText("Review Java import changes with Organize Imports");return;
                }
                WorkspaceRefactor.apply(e,plan,d);afterApplied.run();
            }catch(IOException|RuntimeException unsafe){e.status.setText("Java import change not applied; use Organize Imports manually");}
        },SwingUtilities::invokeLater);
    }

    private void organizeJavaImports() {
        var d = e.current();
        if (d == null || !"java".equalsIgnoreCase(d.language) || d.readOnly()) return;
        var p = position(d);
        fix(d, List.of(), new Range(p,p), "source.organizeImports");
    }

    void fix() {
        var d = e.current();
        if (d == null || !feedback.containsKey(d)) return;
        var p = position(d);
        var issues=feedback.get(d).valid()?feedback.get(d).issues:List.<Diagnostic>of();
        Range selection=d.area.getSelectionStart()==d.area.getSelectionEnd()?null:
                new Range(positionAt(d,d.area.getSelectionStart()),positionAt(d,d.area.getSelectionEnd()));
        var target=QuickFixPlanner.at(issues,p,selection);
        fix(d,target.diagnostics(),target.range());
    }

    private static Position positionAt(DocumentTab d,int offset){
        var root=d.area.getDocument().getDefaultRootElement();
        int line=root.getElementIndex(offset);
        return new Position(line,offset-root.getElement(line).getStartOffset());
    }

    void fix(DocumentTab d, List<Diagnostic> diagnostics, Range range) {
        fix(d, diagnostics, range, null);
    }

    private void fix(DocumentTab d, List<Diagnostic> diagnostics, Range range, String only) {
        if(d.path==null || d.readOnly() || d.server==null)return;
        var selectedProject=e.selectedProjectDirectory();
        Path scope;
        try { scope=WorkspaceRefactor.scope(e,d); WorkspaceRefactor.checkedPath(scope,d.path.toUri().toString(),true); }
        catch(IOException ex){e.error(ex);return;}
        var snapshots=WorkspaceRefactor.snapshots(e,d);
        long startedAt=System.currentTimeMillis();
        Path root = ch.framedev.config.PythonInterpreters.workspace(e.projectDirectory(), d.path);
        var packages = new LinkedHashMap<String,ch.framedev.config.PythonPackageFixes.Fix>();
        request(
                d,
                (s, id) -> {
                    var context = new CodeActionContext(diagnostics);
                    context.setTriggerKind(CodeActionTriggerKind.Invoked);
                    if (only != null) context.setOnly(List.of(only));
                    var response=s.codeAction(new CodeActionParams(id, range, context));
                    return "python".equalsIgnoreCase(d.language)
                        ? response.handle((result,failure)->result==null?List.of():result)
                        : response;
                },
                values -> {
                    var actions = new LinkedHashMap<String, QuickFixPlanner.Choice>();
                    if ("python".equalsIgnoreCase(d.language)) {
                        try { for (var fix : ch.framedev.config.PythonPackageFixes.fixes(root, diagnostics)) packages.put(fix.title(), fix); }
                        catch (IOException failure) { e.notifyUser("Python requirements", failure.getMessage(), true); }
                    }
                    for(var choice:QuickFixPlanner.choices(values,diagnostics,only,d.server!=null&&d.server.supportsCodeActionResolve())){
                        String title=(choice.preferred()?"[Recommended] ":"")+choice.title();
                        actions.put(uniqueActionTitle(actions,title),choice);
                    }
                    for (String title : packages.keySet()) actions.putIfAbsent(title,null);
                    if (actions.isEmpty()) {
                        e.status.setText("No applicable text fixes");
                        return;
                    }
                    var server = d.server;
                    long epoch = server == null ? -1 : server.connectionGeneration();
                    int revision = d.revision;
                    var pick =
                            JOptionPane.showInputDialog(
                                    e,
                                    "Apply a fix",
                                    "Quick fixes",
                                    JOptionPane.PLAIN_MESSAGE,
                                    null,
                                    actions.keySet().toArray(),
                                    actions.keySet().iterator().next());
                    if (pick != null && server != null && d.server == server && epoch >= 0
                            && epoch == server.connectionGeneration() && revision == d.revision
                            && feedback.containsKey(d) && Objects.equals(selectedProject,e.selectedProjectDirectory())) {
                        if (actions.get(pick)==null && packages.containsKey(pick)) installPythonPackage(d,root,packages.get(pick));
                        else {
                            var choice=actions.get(pick);
                            if(choice==null)return;
                            java.util.function.BooleanSupplier current=()->server==d.server && epoch==server.connectionGeneration()
                                    && revision==d.revision && feedback.containsKey(d) && Objects.equals(selectedProject,e.selectedProjectDirectory());
                            if(choice.edit()!=null)reviewQuickFix(d,scope,snapshots,startedAt,pick.toString(),choice.edit(),current);
                            else if(choice.unresolved()!=null){
                                // Resolve only the user's selected action, never execute an arbitrary command.
                                request(d,(service,id)->service.resolveCodeAction(choice.unresolved()),resolved->{
                                    if(!current.getAsBoolean()){e.status.setText("Document changed; retry Quick Fix");return;}
                                    var edit=QuickFixPlanner.textEdit(resolved,null);
                                    if(edit==null){e.status.setText("Selected Quick Fix has no applicable text edit");return;}
                                    reviewQuickFix(d,scope,snapshots,startedAt,pick.toString(),edit,current);
                                });
                            }
                        }
                    }
                    else if (pick != null) e.status.setText("Document or language server changed; retry Quick Fix");
                });
    }

    private void reviewQuickFix(DocumentTab d,Path scope,Map<Path,WorkspaceRefactor.Snapshot> snapshots,long startedAt,
                                String title,WorkspaceEdit edit,java.util.function.BooleanSupplier current){
        try{
            if(!current.getAsBoolean())throw new IOException("Document or project changed during Quick Fix");
            var plan=WorkspaceRefactor.plan(scope,edit,snapshots,startedAt);
            if(!plan.moves().isEmpty())throw new IOException("Quick Fix does not support resource changes");
            if(plan.targets().isEmpty()){e.status.setText("No changes");return;}
            if(!WorkspaceRefactor.preview(e,scope,plan,"Quick Fix: "+title))return;
            if(!current.getAsBoolean())throw new IOException("Document or project changed during Quick Fix");
            WorkspaceRefactor.apply(e,plan,d);
        }catch(Exception ex){e.error(ex);}
    }

    private boolean installingPython;
    private void installPythonPackage(DocumentTab d, Path root, ch.framedev.config.PythonPackageFixes.Fix fix) {
        if (installingPython) { e.status.setText("Python installation already running"); return; }
        if ("".equals(fix.packagePin())) {
            String input=JOptionPane.showInputDialog(e,"Enter the exact trusted Python distribution name (or name==version). Import and distribution names can differ.");
            if(input==null)return;
            try { installPythonPackage(d,root,ch.framedev.config.PythonPackageFixes.distribution(fix,input)); }
            catch(IOException failure) { e.notifyUser("Python package",failure.getMessage(),true); }
            return;
        }
        installingPython=true;
        e.status.setText("Checking Python interpreter...");
        Thread.startVirtualThread(() -> {
            var selected = ch.framedev.config.PythonInterpreters.resolve(root,d.path);
            SwingUtilities.invokeLater(() -> {
                if (!e.isDisplayable()) { installingPython=false; return; }
                if (!selected.usable()) { installingPython=false; e.notifyUser("Python interpreter",selected.problem(),true,"Select interpreter",()->ServerManager.show(e,"python")); return; }
                if (JOptionPane.showConfirmDialog(e,"Run pip install " + String.join(" ",fix.arguments())+"?\nInterpreter: "+selected.executable()+"\nProject: "+root+"\nA newly installed distribution may be recorded in requirements.txt. Only proceed if you trust these packages and requirements.","Install Python dependencies",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) { installingPython=false; return; }
                e.projectStatus("Installing Python dependencies...",false);
                Thread.startVirtualThread(() -> {
                    Exception error=null;
                    try {
                        var current=ch.framedev.config.PythonInterpreters.resolve(root,d.path);
                        if (!current.usable() || !selected.executable().equals(current.executable())) throw new IOException("Interpreter changed. Retry Quick Fix.");
                        ch.framedev.config.PythonPackageFixes.install(current,fix);
                    } catch(Exception failure) { error=failure; }
                    var result=error;
                    SwingUtilities.invokeLater(()->{
                        installingPython=false;
                        if(!e.isDisplayable())return;
                        if(result==null) { e.refreshLanguageSupport(); e.projectStatus("Python dependencies installed; reindexing...",true); e.notifyUser("Python dependencies","Installation complete.",false); }
                        else { e.projectStatus("Python dependency installation failed",true); e.notifyUser("Python dependency installation failed",result.getMessage(),true); }
                    });
                });
            });
        });
    }
    static String uniqueActionTitle(Map<String, ?> actions, String title) {
        String result = title;
        for (int index = 2; actions.containsKey(result); index++) result = title + " (" + index + ")";
        return result;
    }

    void workspace(DocumentTab original, WorkspaceEdit edit) {
        var files = new LinkedHashMap<String, List<TextEdit>>();
        if (edit.getChanges() != null) files.putAll(edit.getChanges());
        if (edit.getDocumentChanges() != null)
            for (var change : edit.getDocumentChanges()) {
                if (change.isRight())
                    throw new IllegalArgumentException("This edit requires filesystem changes");
                var doc = change.getLeft();
                files.put(doc.getTextDocument().getUri(), doc.getEdits());
            }
        if (files.isEmpty()) {
            e.status.setText("No changes");
            return;
        }
        var changes = new LinkedHashMap<DocumentTab, List<Replacement>>();
        if (files.size() > 1
                && JOptionPane.showConfirmDialog(
                                e,
                                "Apply edits in " + files.size() + " tabs? Review before saving.",
                                "Project edits",
                                JOptionPane.OK_CANCEL_OPTION)
                        != 0) return;
        for (var entry : files.entrySet()) {
            var path = Path.of(URI.create(entry.getKey()));
            try {
                path = path.toRealPath();
            } catch (Exception ex) {
                e.error(ex);
                return;
            }
            if (!path.equals(original.path) && !path.startsWith(e.projectDirectory()))
                throw new IllegalArgumentException("Edit outside project: " + path);
            e.open(path);
            var d = e.current();
            if (!path.equals(d.path)) return;
            changes.put(d, prepare(d, entry.getValue()));
        }
        changes.forEach(CodeTools::replace);
        e.select(original);
    }

    record Replacement(int start, int end, String text) {}

    static List<Replacement> prepare(DocumentTab d, List<? extends TextEdit> edits) {
        var plan = new ArrayList<Replacement>();
        for (var edit : edits)
            plan.add(
                    new Replacement(
                            offset(d, edit.getRange().getStart()),
                            offset(d, edit.getRange().getEnd()),
                            edit.getNewText().replace("\r\n", "\n")));
        plan.sort(
                Comparator.comparingInt(Replacement::start)
                        .thenComparingInt(Replacement::end)
                        .reversed());
        int limit = d.area.getDocument().getLength();
        for (var item : plan) {
            if (item.end > limit || item.end < item.start)
                throw new IllegalArgumentException("Overlapping edits");
            limit = item.start;
        }
        return plan;
    }

    static void replace(DocumentTab d, List<Replacement> plan) {
        d.area.beginAtomicEdit();
        try {
            for (var item : plan) d.area.replaceRange(item.text, item.start, item.end);
        } finally {
            d.area.endAtomicEdit();
        }
    }

    static void apply(DocumentTab d, List<? extends TextEdit> edits) {
        replace(d, prepare(d, edits));
    }
}
