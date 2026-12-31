package ch.framedev.editor;

import static ch.framedev.config.InterfaceScale.px;

import org.fife.ui.autocomplete.Completion;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import javax.swing.*;
import javax.swing.event.*;
import java.awt.*;
import java.awt.event.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Linux/Wayland completion overlay. Never creates a native popup window or takes keyboard focus. */
final class InlineCompletionPopup {
    private final RSyntaxTextArea area;
    private final JList<Completion> list = new JList<>();
    private final JScrollPane panel = new JScrollPane(list);
    private final JPanel overlay = new JPanel(new BorderLayout());
    private final JLabel grip = new JLabel("↘", SwingConstants.RIGHT);
    private Dimension customSize;
    private final Supplier<List<Completion>> choices;
    private final Consumer<Completion> accept;
    private final java.util.function.Function<Completion, java.util.concurrent.CompletableFuture<String>> docs;
    private final JTextArea documentation = new JTextArea();
    private final JScrollPane documentationPane = new JScrollPane(documentation);
    private boolean docsOpen;
    private long docsTicket;
    private String docsSelection;
    private java.util.concurrent.CompletableFuture<String> docsRequest;
    private final Map<KeyStroke, Object> old = new HashMap<>();
    private final Map<KeyStroke, String> keys = new LinkedHashMap<>();
    private InputMap bindings;
    private JLayeredPane layer;
    private boolean pendingRefresh;
    private Runnable interaction=()->{};

    private final FocusAdapter focus = new FocusAdapter() {
        @Override public void focusLost(FocusEvent e) { hide(); }
    };
    private final CaretListener caret = e -> refreshLater();
    private final DocumentListener changes = new DocumentListener() {
        public void insertUpdate(DocumentEvent e) { refreshLater(); }
        public void removeUpdate(DocumentEvent e) { refreshLater(); }
        public void changedUpdate(DocumentEvent e) {}
    };

    InlineCompletionPopup(RSyntaxTextArea area, ListCellRenderer<? super Completion> renderer,
            Supplier<List<Completion>> choices, Consumer<Completion> accept,
            java.util.function.Function<Completion, java.util.concurrent.CompletableFuture<String>> docs) {
        this.area = area;
        this.choices = choices;
        this.accept = accept;
        this.docs = docs;
        documentation.setName("completionDocumentationText");
        documentationPane.setName("completionDocumentation");
        documentation.setEditable(false); documentation.setFocusable(false);
        documentation.setLineWrap(true); documentation.setWrapStyleWord(true);
        documentation.setBorder(BorderFactory.createEmptyBorder(px(8), px(10), px(8), px(10)));
        documentationPane.setFocusable(false);documentationPane.getVerticalScrollBar().setFocusable(false);
        documentationPane.getHorizontalScrollBar().setFocusable(false);
        list.setCellRenderer((items, value, index, selected, focus) -> {
            Component cell = renderer.getListCellRendererComponent(items, value, index, selected, focus);
            // The editor must retain focus; FlatLaf otherwise uses its inactive selection palette.
            cell.setBackground(selected ? items.getSelectionBackground() : items.getBackground());
            cell.setForeground(selected ? items.getSelectionForeground() : items.getForeground());
            if (cell instanceof JComponent c) c.setOpaque(true);
            return cell;
        });
        overlay.setFocusable(false);
        overlay.add(panel, BorderLayout.CENTER);
        grip.setFocusable(false);
        grip.setCursor(Cursor.getPredefinedCursor(Cursor.SE_RESIZE_CURSOR));
        grip.setToolTipText("Drag to resize completion");
        grip.setBorder(BorderFactory.createEmptyBorder(0, px(4), px(1), px(5)));
        overlay.add(grip, BorderLayout.SOUTH);
        var resize = new MouseAdapter() {
            private Point origin;
            private Dimension size;
            @Override public void mousePressed(MouseEvent event) {
                origin = event.getLocationOnScreen();
                size = overlay.getSize();
            }
            @Override public void mouseDragged(MouseEvent event) {
                if (origin == null || layer == null) return;
                var at = event.getLocationOnScreen();
                customSize = new Dimension(Math.clamp(size.width + at.x - origin.x, 180, Math.max(180, layer.getWidth())),
                        Math.clamp(size.height + at.y - origin.y, 64, Math.max(64, layer.getHeight())));
                show(choices.get());
            }
        };
        grip.addMouseListener(resize);
        grip.addMouseMotionListener(resize);
        list.setName("completionChoices");
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.addListSelectionListener(event -> { if (!event.getValueIsAdjusting() && docsOpen) showDocumentation(); });
        list.setLayoutOrientation(JList.VERTICAL);
        list.setFocusable(false);
        list.setFixedCellHeight(px(28));
        panel.setBorder(BorderFactory.createEmptyBorder());
        panel.setFocusable(false);
        panel.getVerticalScrollBar().setFocusable(false);
        panel.getHorizontalScrollBar().setFocusable(false);
        panel.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        var color = UIManager.getColor("Component.borderColor");
        overlay.setBorder(BorderFactory.createLineBorder(color == null ? java.awt.Color.GRAY : color));
        list.addMouseListener(new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e){interaction.run();}
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) choose();
            }
        });
        area.addFocusListener(focus);
        area.addCaretListener(caret);
        area.getDocument().addDocumentListener(changes);
    }

    boolean visible() { return layer != null && overlay.getParent() == layer; }

    void show(List<Completion> results) {
        if (results.isEmpty() || !area.isShowing() || !area.isFocusOwner()
                || area.getRootPane() == null) { hide(); return; }
        try {
            var rect = area.modelToView2D(area.getCaretPosition());
            if (rect == null) { hide(); return; }
            JLayeredPane root = area.getRootPane().getLayeredPane();
            if (root.getWidth() < 50 || root.getHeight() < 50) { hide(); return; }
            Point point = SwingUtilities.convertPoint(area, (int) rect.getX(),
                    (int) (rect.getY() + rect.getHeight()), root);
            list.setFont(area.getFont());
            list.setBackground(area.getBackground());
            list.setForeground(area.getForeground());
            Color accent = UIManager.getColor("@accentColor");
            if (accent == null) accent = UIManager.getColor("Component.focusColor");
            if (accent == null) accent = new Color(117, 74, 195);
            // Strong, visible selection even on a non-focusable list.
            list.setSelectionBackground(accent);
            double light = (accent.getRed() * .299 + accent.getGreen() * .587 + accent.getBlue() * .114);
            list.setSelectionForeground(light > 150 ? Color.BLACK : Color.WHITE);
            grip.setForeground(area.getForeground());
            overlay.setBackground(area.getBackground());
            panel.getViewport().setBackground(area.getBackground());
            int rowHeight = Math.max(px(25), list.getFontMetrics(list.getFont()).getHeight() + px(8));
            list.setFixedCellHeight(rowHeight);
            int preferred = px(180);
            for (int i = 0; i < Math.min(results.size(), 20); i++) {
                Component cell = list.getCellRenderer().getListCellRendererComponent(list, results.get(i), i, false, false);
                preferred = Math.max(preferred, cell.getPreferredSize().width + px(24));
            }
            int width = Math.min(customSize == null ? Math.clamp(preferred, px(260), px(620)) : customSize.width, root.getWidth());
            int naturalHeight = Math.min(8, results.size()) * rowHeight + grip.getPreferredSize().height + px(3);
            int height = Math.min(customSize == null ? naturalHeight : customSize.height, root.getHeight());
            int x = Math.clamp(point.x, 0, root.getWidth() - width);
            int y = point.y + height <= root.getHeight() ? point.y
                    : Math.max(0, point.y - (int) rect.getHeight() - height);
            var selected = list.getSelectedValue();
            list.setListData(results.toArray(Completion[]::new));
            if (selected != null) {
                int i = 0;
                for (; i < results.size(); i++)
                    if (selected.getInputText().equals(results.get(i).getInputText()) && Objects.equals(selected.toString(), results.get(i).toString())) break;
                list.setSelectedIndex(i < results.size() ? i : 0);
            } else list.setSelectedIndex(0);
            if (!visible() || layer != root) {
                hide();
                layer = root;
                layer.add(overlay, JLayeredPane.POPUP_LAYER);
                installBindings();
            }
            overlay.setBounds(x, y, width, height);
            list.ensureIndexIsVisible(list.getSelectedIndex());
            overlay.revalidate();
            overlay.repaint();
            if (docsOpen) showDocumentation();
            layer.repaint();
        } catch (javax.swing.text.BadLocationException ignored) { hide(); }
    }

    private void refreshLater() {
        if (!visible() || pendingRefresh) return;
        pendingRefresh = true;
        SwingUtilities.invokeLater(() -> {
            pendingRefresh = false;
            if (visible()) show(choices.get());
        });
    }

    private void choose() {
        Completion selected = list.getSelectedValue();
        if (selected != null) {
            hide();
            accept.accept(selected);
        }
    }

    void onInteraction(Runnable callback){interaction=Objects.requireNonNull(callback);}
    private void move(int delta) {
        interaction.run();
        int size = list.getModel().getSize();
        if (size == 0) return;
        list.setSelectedIndex(Math.clamp(list.getSelectedIndex() + delta, 0, size - 1));
        list.ensureIndexIsVisible(list.getSelectedIndex());
        if (docsOpen) showDocumentation();
    }

    private void showDocumentation() {
        if (!visible() || list.getSelectedValue() == null) return;
        docsOpen = true;
        Completion selected = list.getSelectedValue();
        if (documentationPane.getParent() != layer) layer.add(documentationPane, JLayeredPane.POPUP_LAYER);
        documentation.setFont(area.getFont());
        documentation.setForeground(area.getForeground());
        documentation.setBackground(area.getBackground());
        int width = Math.min(px(370), Math.max(px(180), layer.getWidth() / 2));
        int height = Math.min(Math.max(px(150), overlay.getHeight()), layer.getHeight());
        int right = overlay.getX() + overlay.getWidth() + 5;
        int x, y;
        if (right + width <= layer.getWidth()) {
            x = right; y = overlay.getY();
        } else if (overlay.getX() >= width + 5) {
            x = overlay.getX() - width - 5; y = overlay.getY();
        } else {
            // Narrow windows: keep the list visible by placing documentation above or below.
            x = Math.min(overlay.getX(), Math.max(0,layer.getWidth()-width));
            int below = layer.getHeight() - (overlay.getY()+overlay.getHeight()+5);
            int above = overlay.getY()-5;
            if (below >= above) { y=overlay.getY()+overlay.getHeight()+5; height=Math.min(height, Math.max(0,below)); }
            else { height=Math.min(height, Math.max(0,above)); y=overlay.getY()-height-5; }
        }
        y=Math.clamp(y,0,Math.max(0,layer.getHeight()-height));
        documentationPane.setBounds(x, y, width, height);
        String key = selected.getInputText() + "|" + selected.toString() + "|" + selected.getSummary();
        if (!key.equals(docsSelection)) {
            invalidateDocumentation();
            docsSelection = key;
            documentation.setText("Loading documentation...");
            long ticket = docsTicket;
            var pending = docs.apply(selected);
            docsRequest = pending;
            pending.whenCompleteAsync((text,error) -> {
                if (docsRequest == pending) docsRequest = null;
                if (!docsOpen || ticket != docsTicket || !visible()) return;
                documentation.setText(error != null || text == null || text.isBlank() ? "No documentation available." : text);
                documentation.setCaretPosition(0);
            }, SwingUtilities::invokeLater);
        }
        documentationPane.revalidate();
        layer.repaint();
    }

    void invalidateDocumentation() {
        docsSelection = null; docsTicket++;
        if (docsRequest != null) { docsRequest.cancel(false); docsRequest = null; }
    }

    private void hideDocumentation() {
        docsOpen = false;
        invalidateDocumentation();
        var parent = documentationPane.getParent();
        if (parent != null) { parent.remove(documentationPane); parent.repaint(); }
    }

    private void installBindings() {
        bindings = area.getInputMap();
        bind("UP", () -> move(-1));
        bind("DOWN", () -> move(1));
        bind("PAGE_UP", () -> move(-6));
        bind("PAGE_DOWN", () -> move(6));
        bind("RIGHT", this::showDocumentation);
        bind("LEFT", this::hideDocumentation);
        bind("ENTER", this::choose);
        bind("TAB", this::choose);
        bind("ESCAPE", this::hide);
    }

    private void bind(String key, Runnable action) {
        KeyStroke stroke = KeyStroke.getKeyStroke(key);
        String id = "frame.inlineCompletion." + key;
        if (bindings.keys() != null && Arrays.asList(bindings.keys()).contains(stroke))
            old.put(stroke, bindings.get(stroke));
        keys.put(stroke, id);
        bindings.put(stroke, id);
        area.getActionMap().put(id, new AbstractAction() {
            public void actionPerformed(ActionEvent e) { if (visible()) action.run(); }
        });
    }

    boolean hide() {
        if (!visible()) return false;
        hideDocumentation();
        // Restore only our own mappings. Preserve shortcuts changed by another component.
        keys.forEach((stroke, id) -> {
            if (Objects.equals(bindings.get(stroke), id)) {
                if (old.containsKey(stroke)) bindings.put(stroke, old.get(stroke));
                else bindings.remove(stroke);
            }
            area.getActionMap().remove(id);
        });
        keys.clear();
        old.clear();
        bindings = null;
        var parent = layer;
        layer = null;
        parent.remove(overlay);
        parent.repaint();
        return true;
    }

    void dispose() {
        hide();
        area.removeFocusListener(focus);
        area.removeCaretListener(caret);
        area.getDocument().removeDocumentListener(changes);
    }
}
