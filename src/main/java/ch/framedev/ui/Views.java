package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.config.Yaml;
import ch.framedev.config.Platform;
import ch.framedev.editor.DocumentTab;
import ch.framedev.syntax.CodeArea;

import ch.framedev.syntax.Formats;

import java.awt.*;
import java.awt.event.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;

import javax.swing.*;
import javax.swing.Timer;

final class Views {
    private final Editor e;
    final JTabbedPane other = new JTabbedPane();
    JTabbedPane active;
    final JPanel container = new JPanel(new BorderLayout());
    final JSplitPane split = new JSplitPane();
    private final JPanel crumbs = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 2));
    private final JPanel editorHeader = new JPanel(new BorderLayout(px(4),0));
    private final JPanel previewModes = new JPanel(new FlowLayout(FlowLayout.TRAILING,px(2),0));
    private final Map<PreviewMode,JToggleButton> modeButtons = new EnumMap<>(PreviewMode.class);
    private final Map<DocumentTab,PreviewMode> documentModes = new IdentityHashMap<>();
    private final JPanel previewCard = new JPanel(new BorderLayout());
    private final JLabel previewTitle = new JLabel("Live preview");
    private final JButton activeWebsite=new JButton("Run website (JS)");
    private JScrollPane previewScroll;
    private ActiveWebPreview web;
    private Path approvedWebsiteRoot,approvedProjectRoot;
    private final Timer websiteRefresh=new Timer(240,event->refreshWebsite());
    enum PreviewMode { CODE, PREVIEW, SIDE }
    private PreviewMode activeMode=PreviewMode.CODE;
    private final MiniMap map = new MiniMap();
    private MarkdownPreview.Pane html;
    private ch.framedev.theme.Theme previewTheme;
    private final JSplitPane preview = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
    private final JPanel stages = new JPanel(new BorderLayout());
    private final Timer refresh = new Timer(240, a -> render());
    private boolean showing;
    String diagnosticState(){
        if(web!=null)return web.diagnosticState()+(showing?"":"; hidden");
        return showing?"Static preview visible":"Preview inactive";
    }
    boolean diagnosticPreviewAvailable(){return supportsPreview(e.current());}
    void openDiagnosticPreview(){if(diagnosticPreviewAvailable())setMode(PreviewMode.SIDE);}
    private boolean rendering, disposed;
    private final Timer minimapRefresh = new Timer(90, e -> map.repaint());
    private DocumentTab visible;
    private Path path;
    private Component dragging;
    private Point pressed;
    private long epoch;
    private final Set<DocumentTab> pinned=Collections.newSetFromMap(new IdentityHashMap<>());
    private boolean movingTabs;
    private double dividerRatio=.5;
    private Double pendingDivider;
    boolean pinned(DocumentTab d){return pinned.contains(d);}
    String tabTitle(DocumentTab d){return (pinned(d)?"[Pinned] ":"")+d.title();}
    void removed(DocumentTab d){pinned.remove(d);documentModes.remove(d);if(web!=null&&web.watches(d.path))websiteRefresh.restart();}
    double splitRatio(){return dividerRatio;}
    void restoreDivider(double ratio){
        dividerRatio=Double.isFinite(ratio)&&ratio>=.1&&ratio<=.9?ratio:.5;
        pendingDivider=dividerRatio;
        SwingUtilities.invokeLater(this::applyPendingDivider);
    }
    private void applyPendingDivider(){
        if(pendingDivider==null||split.getParent()==null||!split.isShowing())return;
        int size=split.getOrientation()==JSplitPane.HORIZONTAL_SPLIT?split.getWidth():split.getHeight();
        if(size<=split.getDividerSize())return;
        double requested=pendingDivider;
        split.setDividerLocation(requested);
        // Ignore the intermediate automatic divider updates during split creation.
        dividerRatio=requested;
        pendingDivider=null;
    }    private int pinnedCount(JTabbedPane group){
        int count=0;
        while(count<group.getTabCount() && pinned(e.documents.get(group.getComponentAt(count))))count++;
        return count;
    }
    void setPinned(DocumentTab d,boolean value){
        if(d==null||!e.documents.containsValue(d)||pinned(d)==value)return;
        var group=group(d);
        if(value)pinned.add(d);else pinned.remove(d);
        // Move the changed tab to the partition boundary while preserving all other order.
        int index=0;
        for(int i=0;i<group.getTabCount();i++){
            var tab=e.documents.get(group.getComponentAt(i));
            if(tab!=d && pinned(tab))index++;
        }
        move(d,group,index);
        e.sessions.changed();
    }
    private void selectAdjacent(int delta){
        if(active.getTabCount()==0)return;
        active.setSelectedIndex(Math.floorMod(active.getSelectedIndex()+delta,active.getTabCount()));
        var d=e.current();if(d!=null)d.area.requestFocusInWindow();
    }
    private void moveAdjacent(int delta){
        var d=e.current();if(d==null)return;
        var group=group(d);int position=group.indexOfComponent(d.pane),next=position+delta;
        if(next<0||next>=group.getTabCount())return;
        if(pinned(d)!=pinned(e.documents.get(group.getComponentAt(next))))return;
        move(d,group,next);
    }
    boolean paletteAvailable(String id){
        var d=e.current();
        return switch(id){
            case "preview" -> d!=null&&previewModes.isVisible();
            case "previewCode" -> d!=null&&previewModes.isVisible()&&activeMode!=PreviewMode.CODE;
            case "previewOnly" -> d!=null&&previewModes.isVisible()&&activeMode!=PreviewMode.PREVIEW;
            case "previewSide" -> d!=null&&previewModes.isVisible()&&activeMode!=PreviewMode.SIDE;
            case "splitRight","splitDown","moveOtherGroup" -> d!=null&&(active.getTabCount()>1||split.getParent()!=null);
            case "unsplit" -> split.getParent()!=null;
            case "focusOtherGroup" -> (active==e.tabs?other:e.tabs).getTabCount()>0;
            case "nextTab","previousTab" -> active.getTabCount()>1;
            case "moveTabLeft","moveTabRight" -> {
                if(d==null)yield false;
                var group=group(d);int next=group.indexOfComponent(d.pane)+(id.equals("moveTabLeft")?-1:1);
                yield next>=0&&next<group.getTabCount()&&pinned(d)==pinned(e.documents.get(group.getComponentAt(next)));
            }
            case "focusBreadcrumbs" -> crumbs.isShowing()&&crumbs.getComponentCount()>0;
            default -> false;
        };
    }
    private void focusOtherGroup(){
        var target=active==e.tabs?other:e.tabs;
        if(target.getTabCount()==0)return;
        var d=e.documents.get(target.getSelectedComponent());if(d!=null){e.select(d);d.area.requestFocusInWindow();}
    }
    private void moveOtherGroup(){
        var d=e.current();if(d==null)return;
        if(split.getParent()==null){
            if(active.getTabCount()<2){e.status.setText("Open another file before moving to a new group");return;}
            split(JSplitPane.HORIZONTAL_SPLIT,true);return;
        }
        move(d,active==e.tabs?other:e.tabs,-1);collapse();
    }

    Views(Editor e) {
        this.e = e;
        active = e.tabs;
        refresh.setRepeats(false);
        minimapRefresh.setRepeats(false);
        split.setResizeWeight(.5);
        split.addComponentListener(new ComponentAdapter(){
            @Override public void componentResized(ComponentEvent event){SwingUtilities.invokeLater(Views.this::applyPendingDivider);}
            @Override public void componentShown(ComponentEvent event){SwingUtilities.invokeLater(Views.this::applyPendingDivider);}
        });
        split.addPropertyChangeListener(JSplitPane.DIVIDER_LOCATION_PROPERTY,event->{
            if(pendingDivider!=null||split.getParent()==null||!split.isShowing())return;
            int available=(split.getOrientation()==JSplitPane.HORIZONTAL_SPLIT?split.getWidth():split.getHeight())-split.getDividerSize();
            if(available<=0)return;
            double ratio=(double)split.getDividerLocation()/available;
            if(ratio>=.1&&ratio<=.9){dividerRatio=ratio;e.sessions.changed();}
        });
        preview.setResizeWeight(.55);
        container.addComponentListener(
                new ComponentAdapter() {
                    public void componentResized(ComponentEvent ev) {
                        fit();
                    }
                });
        crumbs.setBorder(BorderFactory.createEmptyBorder(px(3), px(8), px(3), px(8)));
        var buttons = new ButtonGroup();
        for (var mode : PreviewMode.values()) {
            String title=switch(mode){case CODE->"Code";case PREVIEW->"Preview";case SIDE->"Side by side";};
            var button=new JToggleButton(title);button.setName("editorPreviewMode"+mode.name());
            button.putClientProperty("JButton.buttonType","roundRect");button.setMargin(new Insets(px(2),px(6),px(2),px(6)));
            button.getAccessibleContext().setAccessibleName(switch(mode){case CODE->"Code only";case PREVIEW->"Preview only";case SIDE->"Code and preview side by side";});
            button.addActionListener(event->setMode(mode));buttons.add(button);previewModes.add(button);modeButtons.put(mode,button);
        }
        modeButtons.get(PreviewMode.CODE).setSelected(true);previewModes.setVisible(false);
        previewTitle.setName("editorLivePreviewTitle");previewTitle.setBorder(BorderFactory.createEmptyBorder(px(5),px(9),px(5),px(9)));
        previewTitle.getAccessibleContext().setAccessibleName("Live preview title");
        var previewHeader=new JPanel(new BorderLayout());previewHeader.add(previewTitle);activeWebsite.setName("runActiveWebsitePreview");activeWebsite.setVisible(false);activeWebsite.addActionListener(event->toggleActiveWebsite());previewHeader.add(activeWebsite,BorderLayout.EAST);
        previewCard.add(previewHeader,BorderLayout.NORTH);
        if(!deferHiddenPreview(Platform.MAC,java.io.File.separatorChar))ensurePreviewPane();
        stages.add(e.tabs);
        editorHeader.add(crumbs);editorHeader.add(previewModes,BorderLayout.EAST);container.add(editorHeader,BorderLayout.NORTH);
        container.add(stages);
        container.add(map, BorderLayout.EAST);websiteRefresh.setRepeats(false);
    }

    void register() {
        var a = e.actions;
        a.register("splitRight", "Split right", () -> split(JSplitPane.HORIZONTAL_SPLIT, true));
        a.register("splitDown", "Split below", () -> split(JSplitPane.VERTICAL_SPLIT, true));
        a.register("unsplit", "Merge editor groups", this::merge);
        a.register("pinTab","Pin / unpin current tab",()->{var d=e.current();if(d!=null)setPinned(d,!pinned(d));});
        a.register("nextTab","Next editor tab",()->selectAdjacent(1));
        a.register("previousTab","Previous editor tab",()->selectAdjacent(-1));
        a.register("moveTabLeft","Move tab left",()->moveAdjacent(-1));
        a.register("moveTabRight","Move tab right",()->moveAdjacent(1));
        a.register("focusOtherGroup","Focus other editor group",this::focusOtherGroup);
        a.register("moveOtherGroup","Move current tab to other group",this::moveOtherGroup);
        a.register("preview", "Toggle live preview", () -> setMode(activeMode==PreviewMode.CODE?PreviewMode.SIDE:PreviewMode.CODE));
        a.register("previewCode","Show source only",()->setMode(PreviewMode.CODE));
        a.register("previewOnly","Show live preview only",()->setMode(PreviewMode.PREVIEW));
        a.register("previewSide","Show source and preview side by side",()->setMode(PreviewMode.SIDE));
        a.register("icons", "File icons…", this::icons);
        a.register(
                "clearCarets",
                "Clear extra cursors",
                () -> ((CodeArea) e.current().area).clearCarets());
        a.register("focusBreadcrumbs","Focus file breadcrumbs",()->{if(crumbs.isShowing())for(var c:crumbs.getComponents())if(c instanceof JButton b){b.requestFocusInWindow();break;}});
        toggle("rainbow", "Rainbow brackets");
        toggle("guides", "Indent guides");
        toggle("minimap", "Minimap");
        toggle("breadcrumbs", "Breadcrumbs");
    }

    private void toggle(String id, String name) {
        e.actions.register(
                id,
                name,
                () -> {
                    var prefs = e.config.settings;
                    prefs.data().put(id, !prefs.flag(id));
                    settings();
                    e.documents.values().forEach(this::style);
                    refresh();
                });
    }

    void theme(ch.framedev.theme.Theme theme) {
        map.invalidateImage();
        SwingUtilities.updateComponentTreeUI(container);
        if (preview.getParent() == null) SwingUtilities.updateComponentTreeUI(preview);
        if (other.getParent() == null) SwingUtilities.updateComponentTreeUI(other);
        if(previewCard.getParent()==null)SwingUtilities.updateComponentTreeUI(previewCard);
        var bg = UIManager.getColor("Frame.canvas");
        crumbs.setBackground(bg);editorHeader.setBackground(bg);previewModes.setBackground(bg);
        previewTheme=theme;
        if(html!=null)html.palette(theme);
        updatePreviewControls(e.current());
    }

    // Paired measurements confirmed a startup benefit on Windows/macOS; Linux
    // first use regressed without a reliable startup win, so retain eager readiness.
    static boolean deferHiddenPreview(boolean mac,char separator) {return mac||separator=='\\';}

    /** The hidden preview does not parse HTML/style sheets until explicitly opened on measured platforms. */
    private void ensurePreviewPane() {
        if(html!=null)return;
        html=new MarkdownPreview.Pane();
        var theme=previewTheme!=null?previewTheme:e.config==null?null:e.config.theme;
        if(theme!=null)html.palette(theme);
        previewScroll=new JScrollPane(html);previewScroll.setName("editorLivePreviewScroll");
        previewScroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        previewCard.add(previewScroll,BorderLayout.CENTER);
    }

    private void fit() {
        if (e.config == null) return;
        map.setVisible(
                e.config.settings.flag("minimap") && container.getWidth() >= 560 && !showing);
    }

    void settings() {
        var prefs = e.config.settings;
        for (String key : List.of("minimap", "breadcrumbs", "guides", "rainbow"))
            e.actions.get(key).putValue(Action.SELECTED_KEY, prefs.flag(key));
        fit();
        crumbs.setVisible(prefs.flag("breadcrumbs"));updatePreviewControls(e.current());
        Glyph.custom = e.config.icons;
        for (var d : e.documents.values())
            group(d).setIconAt(
                            group(d).indexOfComponent(d.pane),
                            Glyph.file(d.title().replace(" •", "")));
        if (e.explorer.directory() != null) e.explorer.refresh(null);
        visible = null;
    }

    private void icons() {
        var ext = new JTextField(12);
        var icon = new JComboBox<>(Glyph.choices.toArray(String[]::new));
        if (JOptionPane.showConfirmDialog(
                        e,
                        new Object[] {"File extension", ext, "Icon", icon},
                        "File icons",
                        JOptionPane.OK_CANCEL_OPTION)
                != 0) return;
        try {
            String key = ext.getText().strip().replaceFirst("^\\.", "").toLowerCase(Locale.ROOT);
            if (key.isBlank()) return;
            var file = Yaml.HOME.resolve("icons.yml");
            var data = Yaml.read(file);
            if (icon.getSelectedIndex() == 0) data.data().remove(key);
            else data.data().put(key, icon.getSelectedItem());
            Sessions.write(file, data.dump());
            e.reload();
        } catch (Exception ex) {
            e.error(ex);
        }
    }

    void style(DocumentTab d) {
        if (e.current() == d) map.invalidateImage();
        d.area.setPaintTabLines(e.config.settings.flag("guides"));
        ((CodeArea) d.area).rainbow(e.config.settings.flag("rainbow"));
    }

    JTabbedPane group(DocumentTab d) {
        return other.indexOfComponent(d.pane) >= 0 ? other : e.tabs;
    }

    void init(JTabbedPane group) {
        group.setMinimumSize(new Dimension(px(80), px(60)));
        group.setTabLayoutPolicy(JTabbedPane.SCROLL_TAB_LAYOUT);
        group.putClientProperty("JTabbedPane.tabType", "card");
        group.putClientProperty("JTabbedPane.tabClosable", true);
        group.putClientProperty("JTabbedPane.showTabSeparators", false);
        group.putClientProperty("JTabbedPane.tabHeight", 42);
        group.putClientProperty(
                "JTabbedPane.tabCloseCallback",
                (java.util.function.IntConsumer)
                        i -> {
                            if(i<0||i>=group.getTabCount())return;
                            var tab=e.documents.get(group.getComponentAt(i));
                            if(pinned(tab)){e.status.setText("Pinned tab: unpin it or choose Close explicitly");return;}
                            active = group;
                            group.setSelectedIndex(i);
                            e.actions.get("close").actionPerformed(null);
                        });
        group.addChangeListener(
                a -> {
                    if (e.backgroundInteractiveOpen() || movingTabs) return;
                    if (group.getSelectedIndex() >= 0) active = group;
                    e.status();
                });
        var drag =
                new MouseAdapter() {
                    public void mousePressed(MouseEvent a) {
                        int i = group.indexAtLocation(a.getX(), a.getY());
                        if (i < 0) return;
                        e.interactiveSelectionIntent();
                        active = group;
                        e.status();
                        if (SwingUtilities.isLeftMouseButton(a)) {
                            pressed = a.getPoint();
                            dragging = group.getComponentAt(i);
                        }
                    }

                    public void mouseDragged(MouseEvent a) {
                        if (dragging != null && pressed.distance(a.getPoint()) > 6)
                            group.setCursor(Cursor.getPredefinedCursor(Cursor.MOVE_CURSOR));
                    }

                    public void mouseReleased(MouseEvent a) {
                        group.setCursor(Cursor.getDefaultCursor());
                        var c = dragging;
                        dragging = null;
                        if (c == null
                                || !e.documents.containsKey(c)
                                || pressed.distance(a.getPoint()) < 6) return;
                        for (var target : List.of(e.tabs, other)) {
                            var p = SwingUtilities.convertPoint(group, a.getPoint(), target);
                            if (!target.isShowing() || !target.contains(p)) continue;
                            int i = target.indexAtLocation(p.x, p.y);
                            move(e.documents.get(c), target, i);
                            collapse();
                            break;
                        }
                    }
                };
        group.addMouseListener(new MouseAdapter(){
            private void menu(MouseEvent event){
                if(!event.isPopupTrigger())return;
                int i=group.indexAtLocation(event.getX(),event.getY());
                if(i<0)return;
                var d=e.documents.get(group.getComponentAt(i));if(d==null)return;
                e.select(d);
                var popup=new JPopupMenu();
                var pin=new JMenuItem(pinned(d)?"Unpin tab":"Pin tab");
                pin.addActionListener(a->setPinned(d,!pinned(d)));popup.add(pin);
                for(String id:List.of("moveTabLeft","moveTabRight","moveOtherGroup","focusOtherGroup","close"))
                    popup.add(new JMenuItem(e.actions.get(id)));
                popup.show(group,event.getX(),event.getY());
            }
            public void mousePressed(MouseEvent e){menu(e);}
            public void mouseReleased(MouseEvent e){menu(e);}
        });
        group.addMouseListener(drag);
        group.addMouseMotionListener(drag);
    }

    void install(DocumentTab d) {
        d.area.addFocusListener(
                new FocusAdapter() {
                    public void focusGained(FocusEvent event) {
                        if (e.documents.containsKey(d.pane)) {
                            active = group(d);
                            e.status();
                        }
                    }
                });
        d.pane.getViewport().addChangeListener(a -> { if (map.isShowing() && e.current() == d) map.repaint(); });
    }

    void move(DocumentTab d, JTabbedPane dest, int index) {
        if(d==null)return;
        var from=group(d);int old=from.indexOfComponent(d.pane);if(old<0)return;
        var icon=from.getIconAt(old);var tip=from.getToolTipTextAt(old);
        movingTabs=true;
        try{
            from.remove(d.pane);
            int boundary=pinnedCount(dest);
            int desired=index<0?dest.getTabCount():Math.clamp(index,0,dest.getTabCount());
            desired=pinned(d)?Math.min(desired,boundary):Math.max(desired,boundary);
            dest.insertTab(tabTitle(d),icon,d.pane,tip,desired);
            dest.setSelectedComponent(d.pane);
        }finally{movingTabs=false;}
        e.select(d);d.area.requestFocusInWindow();e.sessions.changed();
    }
    void split(int orientation, boolean relocate) {
        split.setOrientation(orientation);
        if (split.getParent() == null) {
            stages.removeAll();
            split.setLeftComponent(e.tabs);
            split.setRightComponent(other);
            stages.add(split);
        }
        stages.revalidate();
        stages.repaint();
        restoreDivider(dividerRatio);
        e.sessions.changed();
        if (!relocate) {
            active = other;
            return;
        }
        var target = active == e.tabs ? other : e.tabs;
        if (active.getTabCount() > 1) move(e.current(), target, -1);
        else if (target.getTabCount() == 0) {
            active = target;
            e.open(null);
        }
    }

    void collapse() {
        if (e.tabs.getTabCount() == 0 || other.getTabCount() == 0) merge();
    }

    void merge() {
        var current = e.current();
        while (other.getTabCount() > 0) move(e.documents.get(other.getComponentAt(0)), e.tabs, -1);
        if (split.getParent() != null) {
            split.setLeftComponent(null);
            split.setRightComponent(null);
            stages.removeAll();
            stages.add(e.tabs);
            stages.revalidate();
            stages.repaint();
        }
        active = e.tabs;
        if (current != null) e.select(current);
        e.sessions.changed();
    }

    void refresh() {
        var d = e.current();
        if(web!=null&&!Objects.equals(approvedProjectRoot,e.selectedProjectDirectory()))stopActiveWebsite();
        updatePreviewControls(d);
        if (d == null) {
            visible = null;path=null;crumbs.removeAll();applyMode(web!=null?activeMode:PreviewMode.CODE,false);
            return;
        }
        var wanted=web!=null?activeMode:supportsPreview(d)?documentModes.getOrDefault(d,PreviewMode.CODE):PreviewMode.CODE;
        boolean selectionChanged=visible!=d||!Objects.equals(path,d.path);
        if(!selectionChanged){if(wanted!=activeMode)applyMode(wanted,true);return;}
        visible = d;
        path = d.path;
        crumbs.removeAll();
        if (path != null) {
            Path root = e.explorer.directory();
            if (root==null || !path.startsWith(root)) root = path.getParent();
            Path cursor = root;
            crumb(root);
            for (Path part : root.relativize(path)) {
                cursor = cursor.resolve(part);
                crumbs.add(new JLabel("›"));
                crumb(cursor);
            }
        }
        crumbs.revalidate();
        crumbs.repaint();
        epoch++;if(map.isShowing()&&!minimapRefresh.isRunning())minimapRefresh.start();applyMode(wanted,true);
    }

    static boolean markdown(DocumentTab d){
        if(d==null)return false;
        String ext=d.path==null?"":Formats.extension(d.path.getFileName().toString());
        return "MARKDOWN".equalsIgnoreCase(d.language)||Set.of("md","markdown","mkd","mdown").contains(ext);
    }
    private boolean supportsPreview(DocumentTab d){
        if(d==null)return false;
        String ext=d.path==null?"":Formats.extension(d.path.getFileName().toString());
        return web!=null||markdown(d)||websiteDocument(d)!=null;
    }
    private static String extension(DocumentTab d){return d==null||d.path==null?"":Formats.extension(d.path.getFileName().toString());}
    private static boolean websiteHtml(DocumentTab tab){return tab!=null&&tab.path!=null&&Set.of("html","htm","xhtml").contains(extension(tab));}
    private DocumentTab websiteDocument(DocumentTab d){
        if(websiteHtml(d))return d;
        if(d==null||d.path==null||!Set.of("css","js","mjs").contains(extension(d)))return null;
        Path target=d.path.toAbsolutePath().normalize();
        for(var tab:e.documents.values())if(websiteHtml(tab)&&tab.area.getDocument().getLength()<=500_000){
            try{for(var link:org.jsoup.Jsoup.parse(tab.area.getText()).select("link[href],script[src]")){
                var uri=java.net.URI.create(link.hasAttr("href")?link.attr("href"):link.attr("src"));
                if(!uri.isAbsolute()&&uri.getAuthority()==null&&uri.getPath()!=null&&!uri.getPath().isBlank()&&!Path.of(uri.getPath()).isAbsolute()&&target.equals(tab.path.toAbsolutePath().getParent().resolve(uri.getPath()).normalize()))return tab;
            }}catch(RuntimeException ignored){}
        }return null;
    }
    void stopActiveWebsite(){
        websiteRefresh.stop();
        if(web!=null){epoch++;web.close();previewCard.remove(web);web=null;if(previewScroll!=null)previewCard.add(previewScroll,BorderLayout.CENTER);}
        approvedWebsiteRoot=null;approvedProjectRoot=null;activeWebsite.setText("Run website (JS)");updatePreviewControls(e.current());previewCard.revalidate();previewCard.repaint();
        if(!disposed&&showing){var document=e.current();if(!supportsPreview(document))applyMode(PreviewMode.CODE,true);else{previewTitle.setText("Live preview: "+document.title());render();}}
    }
    private void toggleActiveWebsite(){
        if(web!=null){stopActiveWebsite();return;}
        var document=websiteDocument(e.current());if(document==null)return;
        Path root=e.selectedProjectDirectory();if(root==null)root=document.path.toAbsolutePath().getParent();
        if(JOptionPane.showConfirmDialog(container,"Run HTML, CSS and JavaScript from this trusted website root?\n"+root+"\n\nOnly allowlisted local site files will be served. JavaScript may attempt network requests; this is not a guaranteed network sandbox. Never run untrusted sites. Approval lasts only for this preview session.","Run trusted local website",JOptionPane.OK_CANCEL_OPTION,JOptionPane.WARNING_MESSAGE)!=JOptionPane.OK_OPTION)return;
        startActiveWebsite(root,document);
    }
    /** Called after explicit Run consent; synthetic integration tests use this hook. */
    void startActiveWebsite(Path root,DocumentTab document){
        if(web!=null||document==null||!websiteHtml(document))return;
        try{
            epoch++;web=new ActiveWebPreview(root);var opened=web;
            opened.engine().whenComplete((engine,failure)->{if(failure!=null)SwingUtilities.invokeLater(()->{if(web==opened){stopActiveWebsite();e.status.setText("Active website engine failed to start.");}});});
            approvedWebsiteRoot=root.toAbsolutePath().normalize();approvedProjectRoot=e.selectedProjectDirectory();
            if(previewScroll!=null)previewCard.remove(previewScroll);previewCard.add(web,BorderLayout.CENTER);activeWebsite.setText("Stop website (JS)");
            previewTitle.setText("Active website (JavaScript on)");
            updatePreviewControls(e.current());previewCard.revalidate();previewCard.repaint();
            web.load(document.path,websiteBuffers());
        }catch(Exception|LinkageError failure){stopActiveWebsite();e.status.setText("Active website preview is unavailable: "+failure.getClass().getSimpleName());}
    }
    private Map<Path,String> websiteBuffers(){
        Map<Path,String> buffers=new LinkedHashMap<>();
        for(var tab:e.documents.values())if(tab.path!=null&&Set.of("html","htm","xhtml","css","js","mjs").contains(extension(tab))&&tab.area.getDocument().getLength()<=ActiveWebSite.MAX_TEXT&&buffers.size()<ActiveWebSite.MAX_BUFFERS)buffers.put(tab.path,tab.area.getText());
        return buffers;
    }
    private void refreshWebsite(){
        if(web==null)return;
        if(!Objects.equals(approvedProjectRoot,e.selectedProjectDirectory())){stopActiveWebsite();return;}
        web.update(websiteBuffers());
    }
    private void updatePreviewControls(DocumentTab document){
        boolean enabled=supportsPreview(document);previewModes.setVisible(enabled);
        activeWebsite.setVisible(showing&&(web!=null||websiteDocument(document)!=null));
        var action=e.actions.get("preview");String key=action==null?"":Workspace.shortcut(action);
        for(var entry:modeButtons.entrySet()){
            String label=switch(entry.getKey()){case CODE->"Show source code only";case PREVIEW->"Show live rendered preview only";case SIDE->"Show source and live preview side by side";};
            entry.getValue().setToolTipText(key.isBlank()?label:label+" (toggle live preview: "+key+")");
        }
        editorHeader.setVisible(crumbs.isVisible()||enabled);
    }
    private void setMode(PreviewMode mode){
        var document=e.current();if(!supportsPreview(document)){
            e.status.setText("Live preview is available for Markdown and HTML documents.");return;
        }
        documentModes.put(document,mode);applyMode(mode,false);
    }
    private void applyMode(PreviewMode mode,boolean selectionChanged){
        boolean modeChanged=activeMode!=mode;
        activeMode=mode;showing=mode!=PreviewMode.CODE;
        var button=modeButtons.get(mode);if(button!=null)button.setSelected(true);
        var action=e.actions.get("preview");if(action!=null)action.putValue(Action.SELECTED_KEY,showing);
        if(!modeChanged&&!selectionChanged)return;

        activeWebsite.setVisible(showing&&(web!=null||websiteDocument(e.current())!=null));
        epoch++;refresh.stop();
        if(modeChanged){
            var layout=(BorderLayout)container.getLayout();Component center=layout.getLayoutComponent(BorderLayout.CENTER);
            if(center!=null)container.remove(center);
            preview.setLeftComponent(null);preview.setRightComponent(null);
            switch(mode){
                case CODE -> container.add(stages,BorderLayout.CENTER);
                case PREVIEW -> container.add(previewCard,BorderLayout.CENTER);
                case SIDE -> {preview.setLeftComponent(stages);preview.setRightComponent(previewCard);container.add(preview,BorderLayout.CENTER);SwingUtilities.invokeLater(()->{if(activeMode==PreviewMode.SIDE)preview.setDividerLocation(.55);});}
            }
        }
        if(showing&&web==null){
            ensurePreviewPane();
            var document=e.current();String name=document==null?"Document":document.title();previewTitle.setText("Live preview · "+name);previewTitle.setToolTipText(name);
            if(selectionChanged)html.display(new MarkdownPreview.Rendered("<p>Rendering live preview…</p>",Map.of()));
            render();
        }
        fit();container.revalidate();container.repaint();
    }

    private void crumb(Path p) {
        var button =
                new JButton(p.getFileName() == null ? p.toString() : p.getFileName().toString());
        button.putClientProperty("JButton.buttonType", "toolBarButton");
        button.setMargin(new Insets(px(2), px(5), px(2), px(5)));
        button.setToolTipText(p.toString());
        button.getAccessibleContext().setAccessibleName("Navigate to "+p);

        button.addActionListener(
                a -> {
                    if (!e.visible) e.actions.get("explorer").actionPerformed(null);
                    e.explorer.refresh(p);
                });
        crumbs.add(button);
    }

    void changed(DocumentTab d) {
        if(web!=null&&d.path!=null&&Set.of("html","htm","xhtml","css","js","mjs").contains(extension(d)))websiteRefresh.restart();
        if (e.current() == d) {
            epoch++;
            if (showing) refresh.restart();
            if (map.isShowing() && !minimapRefresh.isRunning()) minimapRefresh.start();
        }
    }

    static String markup(String source, boolean markdown) {
        return MarkdownPreview.render(source,markdown,null,null).html();
    }

    private void render() {
        if (disposed || web!=null || !showing || e.current() == null) return;
        ensurePreviewPane();
        var page=websiteDocument(e.current());

        if(page!=null&&page!=e.current()){html.display(new MarkdownPreview.Rendered("<p>Run the trusted website to preview linked CSS or JavaScript.</p>",Map.of()));return;}
        if(rendering)return;
        long id = ++epoch;
        var d = e.current();
        if (d.area.getDocument().getLength() > 1_000_000) {
            html.display(new MarkdownPreview.Rendered("<p>Live preview paused for this large document.</p>",Map.of()));
            return;
        }
        rendering = true;
        String source = d.area.getText();
        boolean markdown = markdown(d);
        Path document=d.path,project=e.selectedProjectDirectory();
        Thread.startVirtualThread(() -> {
            MarkdownPreview.Rendered result;
            try { result = MarkdownPreview.render(source,markdown,document,project); }
            catch (RuntimeException ex) { result = null; }
            final MarkdownPreview.Rendered rendered = result;
            SwingUtilities.invokeLater(() -> {
                rendering = false;
                if (disposed || !showing) return;
                if (epoch != id || e.current() != d) {
                    refresh.restart();
                    return;
                }
                if (rendered == null) {
                    html.display(new MarkdownPreview.Rendered("<p>Could not render the live preview.</p>",Map.of()));
                    return;
                }
                html.display(rendered);
            });
        });
    }

    void close() {
        disposed = true;stopActiveWebsite();ActiveWebPreview.shutdownRuntime();
        refresh.stop();
        minimapRefresh.stop();
        map.invalidateImage();
        epoch++;
    }

    // Runtime-only Swing component; Frame persists data, not the live component graph.
    @SuppressWarnings("serial")
    private final class MiniMap extends JComponent {
        private java.awt.image.BufferedImage image;
        private DocumentTab imageTab;
        private long imageRevision = -1;
        private String imageSyntax;
        private void invalidateImage() { image = null; imageTab = null; }
        MiniMap() {
            setPreferredSize(new Dimension(px(76), px(1)));
            var mouse =
                    new MouseAdapter() {
                        public void mousePressed(MouseEvent a) {
                            mouseDragged(a);
                        }

                        public void mouseDragged(MouseEvent a) {
                            var d = e.current();
                            if (d == null) return;
                            var v = d.pane.getViewport();
                            int top =
                                    (int)
                                                    (a.getY()
                                                            * (double) d.area.getHeight()
                                                            / Math.max(
                                                                    1,
                                                                    Math.min(
                                                                            getHeight(),
                                                                            d.area.getLineCount()
                                                                                    * 4)))
                                            - v.getHeight() / 2;
                            v.setViewPosition(
                                    new Point(
                                            0,
                                            Math.max(
                                                    0,
                                                    Math.min(
                                                            top,
                                                            d.area.getHeight() - v.getHeight()))));
                        }
                    };
            addMouseListener(mouse);
            addMouseMotionListener(mouse);
        }

        protected void paintComponent(Graphics g) {
            var d = e.current();
            if (d == null) return;
            var a = d.area;
            int h = getHeight(), n = a.getLineCount();
            int width = getWidth(), height = h;
            if (width <= 0 || height <= 0) return;
            h = Math.min(height, Math.max(1, n * 4));
            String syntax = a.getSyntaxEditingStyle();
            if (image == null || imageTab != d || imageRevision != d.revision ||
                    !Objects.equals(imageSyntax, syntax) || image.getWidth() != width || image.getHeight() != height) {
                image = new java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_RGB);
                imageTab = d;
                imageRevision = d.revision;
                imageSyntax = syntax;
                Graphics2D raster = image.createGraphics();
                try {
                    raster.setColor(a.getBackground());
                    raster.fillRect(0, 0, width, height);
                    int limit = Math.min(72, width);
                    for (int i = 0; i < Math.min(h, n); i++) {
                        int row = n > h ? (int)((long)i * n / h) : i;
                        int x = 5;
                        for (var token = a.getTokenListForLine(row);
                             token != null && token.isPaintable() && x < limit; token = token.getNextToken()) {
                            int length = token.length();
                            if (!token.isWhitespace()) {
                                raster.setColor(a.getForegroundForToken(token));
                                raster.fillRect(x, (int)((long)row * h / n),
                                        Math.min(limit - x, Math.max(1, length - 1)), h / n > 2 ? 2 : 1);
                            }
                            x += length;
                        }
                    }
                } finally { raster.dispose(); }
            }
            g.drawImage(image, 0, 0, null);
            var rect = a.getVisibleRect();
            var c = Glyph.accent();
            g.setColor(new Color(c.getRed(), c.getGreen(), c.getBlue(), 60));
            int total = Math.max(1, a.getHeight());
            if (rect.height < total)
                g.fillRect(0, rect.y * h / total, getWidth(), Math.max(4, rect.height * h / total));
        }
    }
}
