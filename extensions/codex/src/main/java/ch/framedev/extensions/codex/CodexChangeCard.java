package ch.framedev.extensions.codex;

import static ch.framedev.config.InterfaceScale.px;
import javax.swing.*;
import java.awt.*;
import java.util.HashMap;

/** Compact latest-turn file statistics at the bottom of the Codex conversation. EDT only. */
final class CodexChangeCard extends JPanel {
    private static final int COLLAPSED=3,EXPANDED=6;
    private final JPanel shell=CodexUi.card(new BorderLayout(px(5),px(3)),7);
    private final JLabel title=CodexUi.label("File changes",CodexUi.Tone.NORMAL,12,true);
    private final DeltaLabel added=new DeltaLabel(true),deleted=new DeltaLabel(false);
    private final JLabel unknown=CodexUi.label("",CodexUi.Tone.WARNING,10,true);
    private final JLabel status=CodexUi.label("",CodexUi.Tone.MUTED,10,false);
    private final JPanel rows=new JPanel();
    private final JScrollPane list=CodexUi.scroll(rows);
    private final JButton more=CodexUi.button("",false);
    private CodexChangeSummary.Report report;
    private boolean expanded;
    CodexChangeCard(){
        super(new BorderLayout());setName("codexEditedFilesSummary");setOpaque(false);
        var heading=CodexUi.transparent(new BorderLayout(px(4),0));title.setName("codexEditedFilesTitle");heading.add(title,BorderLayout.CENTER);
        var totals=CodexUi.transparent(new FlowLayout(FlowLayout.TRAILING,px(4),0));added.setName("codexEditedFilesAdded");deleted.setName("codexEditedFilesDeleted");unknown.setName("codexEditedFilesUnknown");
        totals.add(added);totals.add(deleted);totals.add(unknown);heading.add(totals,BorderLayout.EAST);shell.add(heading,BorderLayout.NORTH);
        rows.setName("codexEditedFileRows");rows.setOpaque(false);rows.setLayout(new BoxLayout(rows,BoxLayout.Y_AXIS));
        list.setOpaque(false);list.getViewport().setOpaque(false);list.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        list.getVerticalScrollBar().setUnitIncrement(px(20));shell.add(list,BorderLayout.CENTER);
        status.setName("codexEditedFilesStatus");more.setName("codexEditedFilesMore");more.addActionListener(e->{expanded=!expanded;rebuildRows();});
        var footer=CodexUi.transparent(new BorderLayout(px(4),0));footer.add(status,BorderLayout.CENTER);footer.add(more,BorderLayout.EAST);
        shell.add(footer,BorderLayout.SOUTH);add(shell);setVisible(false);
    }
    void clear(){report=null;expanded=false;rows.removeAll();setVisible(false);revalidate();repaint();}
    void update(CodexChangeSummary.Report value){
        report=value;expanded=false;
        if(value==null){clear();return;}
        int n=value.rows().size();title.setText((value.truncated()?"At least ":"")+n+(n==1?" file":" files")+(value.fullAccess()?" reported":" proposed"));
        title.setToolTipText(value.title());
        boolean known=n==0&&!value.fullAccess()||n>value.unknown();
        added.setText("+"+value.added());deleted.setText("-"+value.deleted());
        added.setVisible(known);deleted.setVisible(known);
        boolean partial=value.unknown()>0||value.truncated();
        unknown.setVisible(partial||!known);
        unknown.setText(value.unknown()>0?value.unknown()+" unknown":value.truncated()||!known?"?":"");
        String label=partial?"Known counts only. ":"";
        added.setToolTipText(label+"Added lines");deleted.setToolTipText(label+"Deleted lines");
        unknown.setToolTipText("Unknown or incomplete file-change counts; no estimated values.");
        status.setText(value.fullAccess()?(value.completed()?"Live patch reports only":"Incomplete turn; patch reports only"):"Staged - review required");
        status.setToolTipText(value.explanation()+(value.truncated()?" Additional reports omitted at display limit.":""));
        if(n==0){
            status.setText(value.fullAccess()?"No completed file-change reports":"No proposed file changes");
            status.setToolTipText(value.explanation());
        }
        setVisible(true);rebuildRows();
    }
    void proposalStatus(String detail){
        if(report==null||report.fullAccess())return;
        status.setText(detail);status.setToolTipText(detail+" Counts above refer to the original staged proposal.");
    }
    private void rebuildRows(){
        if(report==null)return;
        rows.removeAll();int n=report.rows().size(),limit=expanded?n:Math.min(n,COLLAPSED);
        var names=new HashMap<String,Integer>();for(var r:report.rows())names.merge(r.displayName(),1,Integer::sum);
        for(int i=0;i<limit;i++){
            var row=report.rows().get(i);
            var item=CodexUi.transparent(new BorderLayout(px(5),0));item.setName("codexEditedFileRow");
            String filename=row.displayName();
            if(names.getOrDefault(filename,0)>1)filename=disambiguate(row.path(),filename);
            if(filename.length()>52)filename=filename.substring(0,24)+"..."+filename.substring(filename.length()-25);
            var name=CodexUi.label(filename,CodexUi.Tone.NORMAL,11,false);name.setToolTipText("Path: "+row.path());item.add(name);
            var badges=CodexUi.transparent(new FlowLayout(FlowLayout.TRAILING,px(4),0));
            if(row.counts()!=null){
                var plus=new DeltaLabel(true);plus.setText("+"+row.counts().added());plus.setToolTipText(row.detail());
                var minus=new DeltaLabel(false);minus.setText("-"+row.counts().deleted());minus.setToolTipText(row.detail());
                badges.add(plus);badges.add(minus);
            }else{
                var missing=CodexUi.label("?",CodexUi.Tone.WARNING,11,true);missing.setToolTipText(row.detail());badges.add(missing);
            }
            item.add(badges,BorderLayout.EAST);item.setMaximumSize(new Dimension(Integer.MAX_VALUE,px(23)));item.setPreferredSize(new Dimension(150,px(23)));
            rows.add(item);
        }
        list.setVisible(n>0);list.setPreferredSize(new Dimension(180,px(23)*Math.min(limit,EXPANDED)));
        more.setVisible(n>COLLAPSED);more.setText(expanded?"Show less":"+"+(n-COLLAPSED)+" more");
        rows.revalidate();rows.repaint();revalidate();repaint();
    }
    private static String disambiguate(String path,String name){
        int last=Math.max(path.lastIndexOf('/'),path.lastIndexOf('\\'));
        if(last<=0)return name;
        String parent=path.substring(0,last);int previous=Math.max(parent.lastIndexOf('/'),parent.lastIndexOf('\\'));
        return name+" ("+parent.substring(previous+1)+")";
    }
    private static final class DeltaLabel extends JLabel {
        private boolean positive,ready;
        DeltaLabel(boolean positive){this.positive=positive;ready=true;putClientProperty("html.disable",Boolean.TRUE);restyle();}
        private void restyle(){
            if(!ready)return;
            var fallback=positive?new Color(45,151,113):new Color(220,82,87);
            setForeground(CodexUi.readable(CodexUi.palette(positive?"Actions.Green":"Actions.Red",fallback),CodexUi.surface()));
            Font font=UIManager.getFont("Label.font");if(font!=null)setFont(font.deriveFont(Font.BOLD,px(11f)));
        }
        @Override public void updateUI(){super.updateUI();restyle();}
    }
}
