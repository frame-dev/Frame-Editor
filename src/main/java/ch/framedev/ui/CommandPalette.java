package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import javax.swing.*;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.*;
import java.awt.event.ActionEvent;
import java.util.*;
import java.util.List;

/** A keyboard-first view of the live action registry, including extension commands. */
final class CommandPalette {
    record Command(String id, String name, String category, String shortcut, Action action) {
        String searchable() { return name + " " + category + " " + id + " " + shortcut + " " + aliases(id); }
    }

    private final Editor editor;
    private final Deque<String> recent = new ArrayDeque<>();
    CommandPalette(Editor editor) { this.editor = editor; }

    List<Command> commands() {
        Map<String, String> categories = new HashMap<>();
        var menus = editor.config.layout.group("menus");
        for (String category : menus.data().keySet())
            for (String id : menus.list(category)) categories.putIfAbsent(id, category);
        return editor.actions.entrySet().stream()
                .filter(entry -> !entry.getKey().equals("palette") && entry.getValue().isEnabled())
                .map(entry -> new Command(entry.getKey(), String.valueOf(entry.getValue().getValue(Action.NAME))
                        .replaceFirst("\\.$", ""), categories.getOrDefault(entry.getKey(),
                        entry.getKey().startsWith("extension.") ? "Extension" : "Commands"),
                        Workspace.shortcut(entry.getValue()), entry.getValue()))
                .toList();
    }

    private static final Map<String,String> ALIASES=Map.ofEntries(
            Map.entry("quickOpen","quick open search everywhere find file go to file open file by name"),
            Map.entry("searchProject","find in files find text search workspace project search ripgrep"),
            Map.entry("find","find replace search in file"),
            Map.entry("git","source control version control scm diff stage unstage branches commit history"),
            Map.entry("definition","jump to definition goto"),Map.entry("implementation","jump to implementation implementations"),
            Map.entry("references","find usages usages references"),
            Map.entry("renameSymbol","refactor rename identifier symbol"),
            Map.entry("format","format code reformat beautify pretty print"),
            Map.entry("formatWith","choose formatter format using"),
            Map.entry("refreshDependencies","reload project sync dependencies maven gradle"),
            Map.entry("forceRefreshDependencies","force reload dependencies repair packages"),
            Map.entry("cleanWorkspace","clear cache clean reindex rebuild index"),
            Map.entry("extensions","plugins add ons marketplace install extension"),
            Map.entry("debug","debugger breakpoint step run debug"),
            Map.entry("testExplorer","tests test runner junit pytest"),
            Map.entry("runConfig","launch configurations run settings"),
            Map.entry("runProject","launch project build run"),
            Map.entry("servers","lsp language servers configure language"),
            Map.entry("recent","recent projects open workspace"),
            Map.entry("newTerminal","shell console terminal"),
            Map.entry("checkUpdates","update editor upgrade version"));
    static String aliases(String id){return ALIASES.getOrDefault(id,"");}
    static final int NONE=Integer.MAX_VALUE;
    private static final java.util.regex.Pattern MARKS=java.util.regex.Pattern.compile("\\p{M}+");
    private static final java.util.regex.Pattern CAMEL=java.util.regex.Pattern.compile("([\\p{Ll}\\d])([\\p{Lu}])");
    private static final java.util.regex.Pattern SEPARATORS=java.util.regex.Pattern.compile("[^\\p{L}\\p{N}]+");
    static String normalize(String value){
        if(value==null)return "";
        boolean ascii=true;for(int i=0;i<value.length();i++)if(value.charAt(i)>=128){ascii=false;break;}
        if(!ascii)value=MARKS.matcher(java.text.Normalizer.normalize(value,java.text.Normalizer.Form.NFKD)).replaceAll("");
        return value.toLowerCase(Locale.ROOT).strip();
    }
    static String words(String value){
        return SEPARATORS.matcher(normalize(CAMEL.matcher(value).replaceAll("$1 $2"))).replaceAll(" ").strip();
    }
    static String acronym(String value){
        var result=new StringBuilder();
        for(String part:words(value).split(" "))if(!part.isEmpty())result.append(part.charAt(0));
        return result.toString();
    }
    static String shortcutKey(String shortcut){
        return normalize(shortcut.replace("\u2318"," cmd ").replace("\u2325"," alt ").replace("\u21e7"," shift ").replace("\u2303"," ctrl "))
                .replace("control","ctrl").replace("command","cmd").replace("option","alt")
                .replaceAll("[^\\p{L}\\p{N}]","");
    }
    /** Ordered character match with distance penalty. Prevent one-letter fuzzy matches and huge gaps. */
    static int fuzzy(String target,String query){
        if(query.length()<3||query.length()>target.length())return NONE;
        int pos=0,first=-1,last=-1,gaps=0;
        for(int i=0;i<query.length();i++){
            int found=target.indexOf(query.charAt(i),pos);if(found<0)return NONE;
            if(first<0)first=found;else gaps+=found-last-1;
            last=found;pos=found+1;
        }
        if(gaps>query.length()*3||first>Math.max(12,query.length()*2))return NONE;
        return 150+first*2+gaps;
    }
    static int rank(Command command,String query){
        String name=normalize(command.name),q=normalize(query);
        if(q.startsWith(">"))q=q.substring(1).strip();
        if(q.isEmpty())return 0;
        if(q.length()>160)return NONE;
        String shortcut=shortcutKey(command.shortcut);
        if(name.equals(q))return 0;
        if(!shortcut.isEmpty()&&shortcut.equals(shortcutKey(query)))return 3;
        if(name.startsWith(q))return 10;
        if(name.contains(q))return 20+Math.min(8,name.indexOf(q));
        String id=words(command.id),category=normalize(command.category),alias=normalize(aliases(command.id));
        if(id.equals(q))return 12;
        if(category.equals(q))return 35;
        if(!alias.isEmpty()&&alias.contains(q))return 35+Math.min(8,alias.indexOf(q));
        if(acronym(command.name).startsWith(q)&&q.length()>=2)return 45;
        String full=normalize(command.searchable())+" "+id;
        String[] tokens=q.split("\\s+");
        if(tokens.length>1&&Arrays.stream(tokens).allMatch(full::contains)){
            int score=55;for(String token:tokens)if(!name.contains(token))score+=5;return score;
        }
        if(id.contains(q)||category.contains(q)||full.contains(q))return 80;
        if(tokens.length==1&&q.length()>=4){
            int best=fuzzy(name.replace(" ",""),q);
            for(String word:words(command.name).split(" "))best=Math.min(best,fuzzy(word,q));
            return best;
        }
        return NONE;
    }

    private record Ranked(Command command,int score,int recent){}
    static List<Command> filter(List<Command> commands,String query,List<String> recent){
        var order=new HashMap<String,Integer>();for(int i=0;i<recent.size();i++)order.putIfAbsent(recent.get(i),i);
        return commands.stream().filter(c->c.action.isEnabled()).map(c->new Ranked(c,rank(c,query),order.getOrDefault(c.id,Integer.MAX_VALUE)))
                .filter(c->c.score!=NONE).sorted(Comparator.comparingInt(Ranked::score).thenComparingInt(Ranked::recent)
                        .thenComparing(r->r.command.name,String.CASE_INSENSITIVE_ORDER).thenComparing(r->r.command.id))
                .map(Ranked::command).toList();
    }

    List<String> recent(){return List.copyOf(recent);}
    boolean invoke(Command selected){
        if(selected==null||editor.actions.get(selected.id)!=selected.action||!selected.action.isEnabled())return false;
        recent.remove(selected.id);recent.addFirst(selected.id);
        while(recent.size()>24)recent.removeLast();
        SwingUtilities.invokeLater(()->{
            if(editor.actions.get(selected.id)==selected.action&&selected.action.isEnabled())
                selected.action.actionPerformed(new ActionEvent(editor,ActionEvent.ACTION_PERFORMED,selected.id));
        });return true;
    }

    void show() {
        var dialog = new JDialog(editor, "Command Palette", true);
        var panel = new JPanel(new BorderLayout(0, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(px(12), px(12), px(12), px(12)));
        var field = new JTextField();
        field.putClientProperty("JTextField.placeholderText", "Commands, aliases, category or shortcut");
        field.getAccessibleContext().setAccessibleName("Search commands");
        var list = new JList<Command>();
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFixedCellHeight(px(32));
        list.getAccessibleContext().setAccessibleName("Available commands");
        var row = new DockStyle.Row();
        row.setBorder(BorderFactory.createEmptyBorder(px(3), px(10), px(3), px(10)));
        list.setCellRenderer((source, command, index, selected, focus) -> {
            row.setBackground(selected ? source.getSelectionBackground() : source.getBackground());
            row.name.setText(command.category + "  >  " + command.name);
            row.name.putClientProperty("html.disable",true);row.detail.putClientProperty("html.disable",true);
            row.detail.setText(command.shortcut);
            row.name.setForeground(selected ? source.getSelectionForeground() : source.getForeground());
            var muted = UIManager.getColor("Frame.muted");
            row.detail.setForeground(selected ? source.getSelectionForeground() : muted == null ? source.getForeground() : muted);
            return row;
        });
        var info = Workspace.label("", 12, Font.PLAIN);
        Runnable refresh = () -> {
            var old=list.getSelectedValue();
            var matches = filter(commands(), field.getText(), recent());
            list.setListData(matches.toArray(Command[]::new));
            if (!matches.isEmpty()){
                if(old!=null&&matches.contains(old)&&field.getText().isBlank())list.setSelectedValue(old,true);
                else list.setSelectedIndex(0);
            }
            info.setText(matches.isEmpty() ? "No matching commands" : matches.size() + " commands  ·  ↑ ↓ select  ·  Enter run  ·  Esc close");
        };
        Runnable accept = () -> {
            var selected = list.getSelectedValue();
            if(invoke(selected))dialog.dispose();
        };
        field.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { refresh.run(); }
            public void removeUpdate(DocumentEvent e) { refresh.run(); }
            public void changedUpdate(DocumentEvent e) { refresh.run(); }
        });
        for (var key : List.of("UP", "DOWN", "PAGE_UP", "PAGE_DOWN")) {
            field.getInputMap().put(KeyStroke.getKeyStroke(key), key);
            field.getActionMap().put(key, new AbstractAction() {
                public void actionPerformed(ActionEvent event) {
                    if (list.getModel().getSize() == 0) return;
                    int delta = switch (key) {
                        case "UP" -> -1;
                        case "DOWN" -> 1;
                        case "PAGE_UP" -> -Math.max(1, list.getVisibleRowCount());
                        default -> Math.max(1, list.getVisibleRowCount());
                    };
                    int i = Math.clamp(list.getSelectedIndex() + delta, 0, list.getModel().getSize() - 1);
                    list.setSelectedIndex(i);
                    list.ensureIndexIsVisible(i);
                }
            });
        }
        field.addActionListener(e -> accept.run());
        list.getInputMap().put(KeyStroke.getKeyStroke("ENTER"), "activate");
        list.getActionMap().put("activate", new AbstractAction() {
            public void actionPerformed(ActionEvent e) { accept.run(); }
        });
        list.addMouseListener(new java.awt.event.MouseAdapter() {
            public void mouseClicked(java.awt.event.MouseEvent e) {
                int i = list.locationToIndex(e.getPoint());
                if (e.getClickCount() == 2 && i >= 0 && list.getCellBounds(i, i).contains(e.getPoint())) {list.setSelectedIndex(i);accept.run();}
            }
        });
        panel.add(field, BorderLayout.NORTH);
        panel.add(new JScrollPane(list));
        panel.add(info, BorderLayout.SOUTH);
        dialog.setContentPane(panel);
        dialog.setSize(Math.max(240, Math.min(660, editor.getWidth())), Math.max(180, Math.min(420, editor.getHeight())));
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(), KeyStroke.getKeyStroke("ESCAPE"),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.setLocationRelativeTo(editor);
        refresh.run();
        SwingUtilities.invokeLater(field::requestFocusInWindow);
        dialog.setVisible(true);
    }
}
