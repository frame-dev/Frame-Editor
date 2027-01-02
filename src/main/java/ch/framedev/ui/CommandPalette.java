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
        String description(){
            var entry=PaletteCatalog.entry(id);
            return entry==null?Objects.toString(action.getValue(Action.SHORT_DESCRIPTION),"Extension command"):entry.description();
        }
        String commandAliases(){
            var contributed=action.getValue(Workspace.EXTENSION_COMMAND_ALIASES);
            return contributed instanceof List<?> values?String.join(" ",values.stream().filter(String.class::isInstance).map(String.class::cast).toList()):aliases(id);
        }
        String displayDescription(){
            String conflict=Objects.toString(action.getValue(Workspace.EXTENSION_SHORTCUT_CONFLICT),"");
            return conflict.isEmpty()?description():description()+" | "+conflict;
        }
        String searchable() { return name + " " + category + " " + id + " " + shortcut + " " + commandAliases()+" "+description(); }
    }

    private final Editor editor;
    private final Deque<String> recent = new ArrayDeque<>();
    private String recentProfile;
    CommandPalette(Editor editor) { this.editor = editor; }

    List<Command> commands() {
        return editor.actions.entrySet().stream()
                .filter(entry -> PaletteCatalog.known(entry.getKey()) && entry.getValue().isEnabled()
                        && PaletteCatalog.available(editor,entry.getKey()))
                .map(entry -> {
                    String id=entry.getKey();var metadata=PaletteCatalog.entry(id);var action=entry.getValue();
                    return new Command(id,metadata==null?Objects.toString(action.getValue(Action.NAME),id):metadata.title(),
                            metadata==null?extensionCategory(action):metadata.category(),Workspace.shortcut(action),action);
                }).toList();
    }

    static String extensionCategory(Action action){
        String category=Objects.toString(action.getValue(Workspace.EXTENSION_COMMAND_CATEGORY),"");
        return category.isBlank()?"Extension":"Extension / "+category;
    }
    static String aliases(String id){var metadata=PaletteCatalog.entry(id);return metadata==null?"":metadata.aliases();}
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
        String id=words(command.id),category=normalize(command.category),alias=normalize(command.commandAliases());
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

    List<String> recent(){
        String profile=editor.profileName();
        if(!Objects.equals(profile,recentProfile)){recent.clear();recentProfile=profile;}
        return List.copyOf(recent);
    }
    private boolean current(Command selected){
        return selected!=null&&editor.actions.get(selected.id)==selected.action&&selected.action.isEnabled()
                &&PaletteCatalog.available(editor,selected.id);
    }
    boolean invoke(Command selected){
        if(!current(selected))return false;
        String profile=editor.profileName();var document=editor.current();var project=editor.selectedProjectDirectory();
        SwingUtilities.invokeLater(()->{
            if(Objects.equals(profile,editor.profileName())&&document==editor.current()
                    &&Objects.equals(project,editor.selectedProjectDirectory())&&current(selected)){
                recent();
                recent.remove(selected.id);recent.addFirst(selected.id);
                while(recent.size()>24)recent.removeLast();
                selected.action.actionPerformed(new ActionEvent(editor,ActionEvent.ACTION_PERFORMED,selected.id));
            }
        });return true;
    }

    void show() {
        var dialog = new JDialog(editor, "Command Palette", true);
        var panel = new JPanel(new BorderLayout(0, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(px(12), px(12), px(12), px(12)));
        var field = new JTextField();
        field.putClientProperty("JTextField.placeholderText", "Commands, descriptions, aliases, category or shortcut");
        field.setName("commandPaletteSearch");
        field.getAccessibleContext().setAccessibleName("Search commands");
        var list = new JList<Command>();
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setName("commandPaletteResults");
        list.setFixedCellHeight(px(32));
        list.getAccessibleContext().setAccessibleName("Available commands");
        var row = new DockStyle.Row();
        row.setBorder(BorderFactory.createEmptyBorder(px(3), px(10), px(3), px(10)));
        list.setCellRenderer((source, command, index, selected, focus) -> {
            row.setBackground(selected ? source.getSelectionBackground() : source.getBackground());
            row.name.setText(command.category + "  >  " + command.name);
            row.name.putClientProperty("html.disable",true);row.detail.putClientProperty("html.disable",true);
            row.detail.setText(command.shortcut);
            row.setToolTipText("Command: "+command.displayDescription());
            row.name.setForeground(selected ? source.getSelectionForeground() : source.getForeground());
            var muted = UIManager.getColor("Frame.muted");
            row.detail.setForeground(selected ? source.getSelectionForeground() : muted == null ? source.getForeground() : muted);
            return row;
        });
        var info = Workspace.label("", 12, Font.PLAIN);
        var description=Workspace.label("",12,Font.PLAIN);
        description.setName("commandPaletteDescription");
        description.putClientProperty("html.disable",true);
        description.getAccessibleContext().setAccessibleName("Selected command description");
        var lastMatches=new ArrayList<Command>();
        var lastQuery=new String[]{null};
        Runnable selectedDescription=()->{
            var selected=list.getSelectedValue();String text=selected==null?"":selected.displayDescription();
            description.setText(text);description.setToolTipText(text.isEmpty()?null:"Command: "+text);
        };
        list.addListSelectionListener(event->selectedDescription.run());
        Runnable refresh = () -> {
            var old=list.getSelectedValue();
            var query=field.getText();
            var matches=filter(commands(),query,recent());
            boolean changedQuery=!Objects.equals(lastQuery[0],query);
            if(!lastMatches.equals(matches)||changedQuery){
                lastMatches.clear();lastMatches.addAll(matches);lastQuery[0]=query;
                list.setListData(matches.toArray(Command[]::new));
                if(!matches.isEmpty()){
                    if(!changedQuery&&old!=null&&matches.contains(old))list.setSelectedValue(old,true);
                    else list.setSelectedIndex(0);
                }
            }
            selectedDescription.run();
            info.setText(matches.isEmpty()?"No matching commands":matches.size()+" commands  |  Arrow keys select  |  Enter run  |  Esc close");
        };
        Runnable accept = () -> {
            var selected = list.getSelectedValue();
            if(invoke(selected))dialog.dispose();else refresh.run();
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
        var footer=new JPanel(new BorderLayout(0,4));footer.add(description,BorderLayout.NORTH);footer.add(info,BorderLayout.SOUTH);
        panel.add(footer, BorderLayout.SOUTH);
        dialog.setContentPane(panel);
        dialog.setSize(Math.max(240, Math.min(660, editor.getWidth())), Math.max(180, Math.min(420, editor.getHeight())));
        dialog.getRootPane().registerKeyboardAction(e -> dialog.dispose(), KeyStroke.getKeyStroke("ESCAPE"),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.setLocationRelativeTo(editor);
        refresh.run();
        SwingUtilities.invokeLater(field::requestFocusInWindow);
        var liveRefresh=new javax.swing.Timer(600,event->refresh.run());
        liveRefresh.start();try{dialog.setVisible(true);}finally{liveRefresh.stop();dialog.dispose();}
    }
}
