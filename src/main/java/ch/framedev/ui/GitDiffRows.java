package ch.framedev.ui;

import java.util.*;
import java.util.regex.Pattern;
import javax.swing.table.AbstractTableModel;

/** Aligned unified patch rows, with actual old/new hunk line numbers. */
// Runtime-only Swing component; Frame persists data, not the live component graph.
@SuppressWarnings("serial")
final class GitDiffRows extends AbstractTableModel {
    private static final Pattern HUNK=Pattern.compile("^@@ -(\\d+)(?:,\\d+)? \\+(\\d+)(?:,\\d+)? @@.*$");
    record Cell(String text,GitDiffSyntax.Kind kind,List<GitDiffSyntax.Span> spans){
        static Cell empty(){return new Cell("",GitDiffSyntax.Kind.META,List.of());}
        static Cell before(GitDiffSyntax.Line line){return new Cell(line.text(),line.kind(),line.before());}
        static Cell after(GitDiffSyntax.Line line){return new Cell(line.text(),line.kind(),line.after());}
    }
    record Row(String oldNumber,Cell before,String newNumber,Cell after){}
    private final List<Row> rows;
    private GitDiffRows(List<Row> rows){this.rows=List.copyOf(rows);}
    static GitDiffRows model(String patch){return model(GitDiffSyntax.parse(patch,null));}
    static GitDiffRows model(GitDiffSyntax.View view){
        var rows=new ArrayList<Row>();var removed=new ArrayList<Row>();var added=new ArrayList<Row>();
        int left=0,right=0;
        for(var line:view.lines()){
            var header=HUNK.matcher(line.text());
            if(header.matches()){
                flush(rows,removed,added);try{left=Integer.parseInt(header.group(1));right=Integer.parseInt(header.group(2));}catch(NumberFormatException invalid){left=right=0;}
                rows.add(new Row("",Cell.before(line),"",Cell.after(line)));continue;
            }
            switch(line.kind()){
                case REMOVED -> removed.add(new Row(Integer.toString(left++),Cell.before(line),"",Cell.empty()));
                case ADDED -> added.add(new Row("",Cell.empty(),Integer.toString(right++),Cell.after(line)));
                case CONTEXT -> {flush(rows,removed,added);rows.add(new Row(Integer.toString(left++),Cell.before(line),Integer.toString(right++),Cell.after(line)));}
                case META -> {flush(rows,removed,added);rows.add(new Row("",Cell.before(line),"",Cell.after(line)));}
            }
        }
        flush(rows,removed,added);return new GitDiffRows(rows);
    }
    private static void flush(List<Row> rows,List<Row> removed,List<Row> added){
        for(int i=0;i<Math.max(removed.size(),added.size());i++){
            Row a=i<removed.size()?removed.get(i):new Row("",Cell.empty(),"",Cell.empty());
            Row b=i<added.size()?added.get(i):new Row("",Cell.empty(),"",Cell.empty());
            rows.add(new Row(a.oldNumber(),a.before(),b.newNumber(),b.after()));
        }
        removed.clear();added.clear();
    }
    Cell cell(int row,int col){Row r=rows.get(row);return col==1?r.before():col==3?r.after():Cell.empty();}
    @Override public int getRowCount(){return rows.size();}
    @Override public int getColumnCount(){return 4;}
    @Override public String getColumnName(int index){return switch(index){case 0->"Old #";case 1->"Before";case 2->"New #";default->"After";};}
    @Override public Object getValueAt(int row,int col){Row r=rows.get(row);return switch(col){case 0->r.oldNumber();case 1->r.before().text();case 2->r.newNumber();default->r.after().text();};}
}
