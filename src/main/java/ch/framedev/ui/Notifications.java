package ch.framedev.ui;

import javax.swing.*;
import static ch.framedev.config.InterfaceScale.px;
import ch.framedev.extensions.NotificationContent;
import java.awt.*;
import java.awt.event.*;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Objects;

/** In-window, non-modal notifications. Never requests text-editor focus. */
final class Notifications {
    record Notice(String title, String message, boolean error, String actionLabel,
                  Runnable action, Instant time, int repeats, NotificationContent.Format format) {
        String text() { return title + (repeats > 1 ? " (" + repeats + ")" : "") + " — " + message; }
    }
    private final Editor editor;
    private final ArrayDeque<Notice> history = new ArrayDeque<>();
    private final JButton bell = new JButton("Notifications");
    private final JPanel card = new JPanel(new BorderLayout(px(8), px(8)));
    private final NoticeCards cards = new NoticeCards();
    private final JLabel countLabel = new JLabel();
    private final JButton clearAll = new JButton("Clear all");
    private final JPanel center = new JPanel(new BorderLayout(px(8), px(8)));
    private final Timer timeout = new Timer(11000, e -> dismiss());
    private int unread;
    private boolean closed,pendingToast;
    private final ComponentAdapter windowVisibility=new ComponentAdapter(){@Override public void componentShown(ComponentEvent e){if(pendingToast&&!closed&&latest!=null)showToast(latest);}};
    private Notice latest;
    private final ComponentAdapter resize = new ComponentAdapter() {
        @Override public void componentResized(ComponentEvent e) { position(); }
    };

    Notifications(Editor editor) {
        this.editor = editor;
        bell.setFocusable(true);
        bell.setName("notificationsButton");
        bell.getAccessibleContext().setAccessibleName("Open notifications");
        cards.setFocusable(true);
        cards.setName("notificationHistory");
        cards.getAccessibleContext().setAccessibleName("Notification history");
        bell.setMargin(new Insets(px(1),px(6),px(1),px(6)));
        bell.setToolTipText("Open notification center");
        bell.addActionListener(e -> show());
        bell.putClientProperty("JButton.buttonType", "toolBarButton");
        card.setName("frameNotification");
        card.setVisible(false);
        timeout.setRepeats(false);editor.addComponentListener(windowVisibility);
        center.addHierarchyListener(event->{if((event.getChangeFlags()&HierarchyEvent.SHOWING_CHANGED)!=0&&centerShowing()){dismiss();unread=0;updateBell();}});
        center.setName("notificationCenter");
        center.setBorder(BorderFactory.createEmptyBorder(px(10),px(10),px(10),px(10)));
        var header=new JPanel(new BorderLayout(px(6),px(4)));header.setOpaque(false);
        var title=new JLabel("Notifications");title.setName("notificationCenterTitle");title.setFont(title.getFont().deriveFont(Font.BOLD, title.getFont().getSize2D()+px(2f)));
        countLabel.setName("notificationCount");countLabel.setForeground(UIManager.getColor("Label.disabledForeground"));
        var labels=new JPanel();labels.setOpaque(false);labels.setLayout(new BoxLayout(labels,BoxLayout.Y_AXIS));
        labels.add(title);labels.add(countLabel);
        header.add(labels,BorderLayout.CENTER);
        clearAll.putClientProperty("JButton.buttonType","toolBarButton");
        clearAll.addActionListener(e->{history.clear();unread=0;updateBell();dismiss();refreshHistory();});
        header.add(clearAll,BorderLayout.EAST);center.add(header,BorderLayout.NORTH);
        var scroll=new JScrollPane(cards,ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setBorder(BorderFactory.createEmptyBorder());scroll.getVerticalScrollBar().setUnitIncrement(px(16));
        center.add(scroll,BorderLayout.CENTER);
        refreshHistory();
    }

    // Runtime-only Swing component; Frame persists data, not the live component graph.
    @SuppressWarnings("serial")
    private static final class NoticeCards extends JPanel implements Scrollable {
        NoticeCards(){setLayout(new BoxLayout(this,BoxLayout.Y_AXIS));setOpaque(false);}
        public Dimension getPreferredScrollableViewportSize(){return new Dimension(px(340),px(450));}
        public int getScrollableUnitIncrement(Rectangle visible,int orientation,int direction){return px(16);}
        public int getScrollableBlockIncrement(Rectangle visible,int orientation,int direction){return Math.max(px(16),visible.height-px(32));}
        public boolean getScrollableTracksViewportWidth(){return true;}
        public boolean getScrollableTracksViewportHeight(){return false;}
    }
    private JComponent historyCard(Notice n){
        var item=new JPanel(new BorderLayout(px(6),px(6)));item.setName("notificationHistoryCard");
        var bg=UIManager.getColor("TextArea.background");if(bg!=null)item.setBackground(bg);
        var edge=UIManager.getColor("Component.borderColor");if(edge==null)edge=Color.GRAY;
        item.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(edge,1,true),BorderFactory.createEmptyBorder(px(9),px(10),px(9),px(10))));
        var title=new JLabel();title.putClientProperty("html.disable",true);title.setText((n.error?"Error  |  ":"Info  |  ")+n.title+(n.repeats>1?" ("+n.repeats+")":""));
        title.setName(n.error?"notificationErrorTitle":"notificationTitle");title.setFont(title.getFont().deriveFont(Font.BOLD));
        title.setToolTipText("Notification: "+n.title);
        if(n.error&&UIManager.getColor("Actions.Red")!=null)title.setForeground(UIManager.getColor("Actions.Red"));
        var time=new JLabel(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss").withZone(java.time.ZoneId.systemDefault()).format(n.time));
        time.setName("notificationTime");var small=UIManager.getColor("Label.disabledForeground");if(small!=null)time.setForeground(small);
        var labels=new JPanel();labels.setOpaque(false);labels.setLayout(new BoxLayout(labels,BoxLayout.Y_AXIS));labels.add(title);labels.add(time);
        var header=new JPanel(new BorderLayout(px(6),0));header.setOpaque(false);header.add(labels,BorderLayout.CENTER);
        var remove=new JButton("×");remove.setName("dismissHistoryNotice");remove.setToolTipText("Remove this notification");remove.getAccessibleContext().setAccessibleName("Remove notification");remove.putClientProperty("JButton.buttonType","toolBarButton");
        remove.addActionListener(e->{if(history.removeFirstOccurrence(n)){if(latest==n)dismiss();unread=Math.min(unread,history.size());updateBell();refreshHistory();}});
        header.add(remove,BorderLayout.EAST);item.add(header,BorderLayout.NORTH);
        JComponent body;
        if(n.format()==NotificationContent.Format.PLAIN){var plain=new JTextArea(n.message);plain.setEditable(false);plain.setOpaque(false);plain.setLineWrap(true);plain.setWrapStyleWord(true);plain.setRows(Math.clamp(n.message.length()/38+1,1,7));body=plain;}
        else {var rich=RichContentView.render(new NotificationContent(n.format(),n.message));rich.setOpaque(false);body=rich;}
        var content=new JScrollPane(body,ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        content.setBorder(BorderFactory.createEmptyBorder());content.setOpaque(false);content.getViewport().setOpaque(false);
        int lines=Math.clamp(n.message.length()/38+1+(int)n.message.chars().filter(c->c=='\n').count(),1,8);
        content.setPreferredSize(new Dimension(px(180),px(Math.max(24,lines*19+6))));item.add(content,BorderLayout.CENTER);
        var actions=new JPanel(new FlowLayout(FlowLayout.RIGHT,px(5),0));actions.setOpaque(false);
        var copy=new JButton("Copy");copy.addActionListener(e->copyNotice(n,copy));actions.add(copy);
        if(n.action!=null){var action=new JButton();action.putClientProperty("html.disable",true);action.setText(Objects.requireNonNullElse(n.actionLabel,"Open action"));action.addActionListener(e->perform(n));actions.add(action);}
        item.add(actions,BorderLayout.SOUTH);
        item.setAlignmentX(Component.LEFT_ALIGNMENT);item.setMaximumSize(new Dimension(Integer.MAX_VALUE,item.getPreferredSize().height));
        return item;
    }
    void register() { editor.actions.register("notifications", "Notifications", this::show); }
    JButton button() { return bell; }
    List<Notice> history() { return List.copyOf(history); }

    void post(String title,String message,boolean error,String label,Runnable action){
        postRich(title,NotificationContent.plain(message),error,label,action);
    }
    void postRich(String title,NotificationContent content,boolean error,String label,Runnable action) {
        Objects.requireNonNull(content);
        if(!SwingUtilities.isEventDispatchThread()){
            String postedTitle=title;
            SwingUtilities.invokeLater(()->postRich(postedTitle,content,error,label,action));return;
        }
        if(closed)return;
        title=Objects.requireNonNullElse(title,"Frame Editor");
        String message=content.source();
        if(message.length()>16000)message=message.substring(0,16000)+"…";
        Instant now = Instant.now();
        Notice previous = history.peekFirst();
        int repeats = 1;
        if (previous != null && previous.title.equals(title) && previous.message.equals(message)
                && previous.format==content.format() && previous.error == error && previous.time.plusSeconds(5).isAfter(now)) {
            history.removeFirst();
            repeats = previous.repeats + 1;
        } else unread++;
        latest = new Notice(title,message,error,label,action,now,repeats,content.format());
        history.addFirst(latest);
        while (history.size() > 100) history.removeLast();
        updateBell();
        if(centerShowing()){refreshHistory();unread=0;updateBell();dismiss();}
        else showToast(latest);
    }

    private void updateBell() { bell.setText(unread == 0 ? "Notifications" : "Notifications (" + unread + ")"); }

    private boolean centerShowing(){return center.isShowing()&&center.getWidth()>0&&center.getHeight()>0;}
    private void showToast(Notice n){
        if(centerShowing()){dismiss();return;}
        if(!editor.isShowing()||editor.getLayeredPane().getWidth()<=0){pendingToast=true;return;}
        pendingToast=false;render(n);
    }

    private Color palette(String key,Color fallback){return editor.config==null?fallback:editor.config.theme.color(key);}
    private static Color mix(Color first,Color second,double amount){
        return new Color((int)(first.getRed()*(1-amount)+second.getRed()*amount),(int)(first.getGreen()*(1-amount)+second.getGreen()*amount),(int)(first.getBlue()*(1-amount)+second.getBlue()*amount));
    }
    private void styleCenter(Component component,Color bg,Color fg){
                if(component instanceof JLabel label){
            Color tone=fg;
            if("notificationTime".equals(label.getName())||"notificationCount".equals(label.getName()))tone=mix(bg,fg,.75);
            if("notificationErrorTitle".equals(label.getName())&&UIManager.getColor("Actions.Red")!=null)tone=UIManager.getColor("Actions.Red");
            label.setForeground(tone);
        }
        if(component instanceof JButton button){
            button.setForeground(fg);button.setBackground(mix(bg,fg,.10));
            button.putClientProperty("JButton.buttonType","toolBarButton");
        }
        if(component instanceof JPanel panel&&"notificationHistoryCard".equals(panel.getName())){
            panel.setBackground(mix(bg,fg,.065));panel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(mix(bg,fg,.24),1,true),BorderFactory.createEmptyBorder(px(10),px(11),px(10),px(11))));
        }
        if(component instanceof Container container)for(Component child:container.getComponents())styleCenter(child,bg,fg);
    }
    void applyTheme(){
        SwingUtilities.updateComponentTreeUI(center);
        refreshHistory();
        if(card.isVisible()&&latest!=null)render(latest);
    }
    private void applyCenterPalette(){
        Color bg=palette("sidebar",UIManager.getColor("Panel.background")),fg=palette("foreground",UIManager.getColor("Label.foreground"));
        if(bg!=null&&fg!=null){center.setBackground(bg);styleCenter(center,bg,fg);}
    }

    private void render(Notice n) {
        card.removeAll();
        var background = UIManager.getColor("Panel.background");
        var border = UIManager.getColor("Component.borderColor");
        if (background != null) card.setBackground(background);
        if (border == null) border = Color.GRAY;
        card.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createLineBorder(border),
                BorderFactory.createEmptyBorder(px(10),px(12),px(10),px(12))));
        var heading = new JLabel((n.error ? "Error · " : "Info · ") + n.title);
        heading.putClientProperty("html.disable", true);
        heading.setFont(heading.getFont().deriveFont(Font.BOLD));
        if (n.error && UIManager.getColor("Actions.Red") != null) heading.setForeground(UIManager.getColor("Actions.Red"));
        var close = new JButton("×");
        close.setFocusable(false);
        close.setMargin(new Insets(0,px(4),0,px(4)));
        close.setToolTipText("Dismiss notification");
        close.addActionListener(e -> dismiss());
        var top = new JPanel(new BorderLayout(px(5),0)); top.setOpaque(false);
        top.add(heading); top.add(close, BorderLayout.EAST);
        card.add(top, BorderLayout.NORTH);
        JComponent body;
        if(n.format()==NotificationContent.Format.PLAIN){
            var plain=new JTextArea(n.message);plain.setEditable(false);plain.setOpaque(false);
            plain.setLineWrap(true);plain.setWrapStyleWord(true);plain.setRows(3);
            // A plain message may begin with <html>; use literal display for the
            // body and avoid Swing interpreting its tooltip as markup.
            plain.setToolTipText("Notification: "+n.message);body=plain;
        }else body=RichContentView.render(new NotificationContent(n.format(),n.message()));
        body.setFocusable(false);
        var scroll = new JScrollPane(body);
        scroll.setBorder(null); scroll.setOpaque(false); scroll.getViewport().setOpaque(false);
        card.add(scroll);
        if (n.error || n.action != null) {
            var bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT,px(4),0)); bottom.setOpaque(false);
            if (n.error) {
                var copy = new JButton("Copy error"); copy.setFocusable(false);
                copy.addActionListener(e -> copyNotice(n, copy)); bottom.add(copy);
            }
            if (n.action != null) {
                var button = new JButton();button.putClientProperty("html.disable",true);button.setText(Objects.requireNonNullElse(n.actionLabel, "Open"));
                button.setFocusable(false); button.addActionListener(e -> { dismiss(); perform(n); });
                bottom.add(button);
            }
            card.add(bottom, BorderLayout.SOUTH);
        }
        if (card.getParent() == null) {
            editor.getLayeredPane().add(card, JLayeredPane.POPUP_LAYER);
            editor.getLayeredPane().addComponentListener(resize);
        }
        var layer=editor.getLayeredPane();
        layer.setLayer(card,JLayeredPane.POPUP_LAYER.intValue()+10,0);
        layer.moveToFront(card);
        position();
        card.setVisible(true); card.revalidate(); layer.repaint(card.getBounds());
        timeout.setInitialDelay(n.error ? 16000 : 11000); timeout.restart();
    }

    private static void copyNotice(Notice n, JButton button) {
        if (n == null) return;
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new java.awt.datatransfer.StringSelection(n.text()), null);
            button.setText("Copied");
        } catch (IllegalStateException | SecurityException unavailable) { button.setText("Copy unavailable"); }
    }

    private void perform(Notice n) {
        if (n == null || n.action == null) return;
        try { n.action.run(); }
        catch (RuntimeException ex) { editor.notifyUser("Notification action failed", ex.toString(), true); }
    }

    private void position() {
        int w = editor.getLayeredPane().getWidth(), h = editor.getLayeredPane().getHeight();
        int width = Math.min(px(420), Math.max(px(180), w-px(24)));
        int desired = latest != null && latest.format()!=NotificationContent.Format.PLAIN ? px(210) : latest != null && latest.action != null ? px(166) : px(132);
        int height = Math.min(desired, Math.max(px(75), h-px(35)));
        card.setBounds(Math.max(0, w-width-px(12)), Math.max(0, h-height-px(32)), width, height);
    }
    private void dismiss() { pendingToast=false;timeout.stop();card.setVisible(false); }
    private void refreshHistory() {
        cards.removeAll();countLabel.setText(history.size()+" notification"+(history.size()==1?"":"s"));clearAll.setEnabled(!history.isEmpty());
        if(history.isEmpty()){var empty=new JLabel("You're all caught up.");empty.setBorder(BorderFactory.createEmptyBorder(px(12),px(2),px(12),px(2)));empty.setAlignmentX(Component.LEFT_ALIGNMENT);cards.add(empty);}
        else for(Notice notice:history){cards.add(historyCard(notice));cards.add(Box.createVerticalStrut(px(8)));}
        applyCenterPalette();cards.revalidate();cards.repaint();
    }
    private void show() {
        dismiss(); unread = 0; updateBell(); refreshHistory();
        if(!editor.terminals.docks.hasPreference("Notifications"))editor.terminals.docks.pin("Notifications",DockManager.Position.RIGHT);
        SwingUtilities.updateComponentTreeUI(center);editor.terminals.panel("Notifications", center);applyCenterPalette();cards.requestFocusInWindow();
    }
    void close() {
        closed = true; dismiss();editor.removeComponentListener(windowVisibility);
        editor.getLayeredPane().removeComponentListener(resize);
        if (card.getParent() != null) card.getParent().remove(card);
        history.clear(); cards.removeAll();
    }
}
