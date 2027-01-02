package ch.framedev.ui;

import javax.swing.*;
import java.awt.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import static ch.framedev.config.InterfaceScale.px;

/** Review exact changes and optionally select optional dependency branches; no network/process before approval. */
final class ExtensionDependencyReview {
    private ExtensionDependencyReview(){}
    static ExtensionDependencyPlan.Plan show(Window owner,Function<Boolean,ExtensionDependencyPlan.Plan> plan){
        var dialog=new JDialog(owner,"Review extension dependency plan",Dialog.ModalityType.APPLICATION_MODAL);
        var optional=new JCheckBox("Include optional dependencies (explicit opt-in)");optional.setName("dependencyOptional");
        var report=new JTextArea(18,68);report.setEditable(false);report.setLineWrap(true);report.setWrapStyleWord(true);report.setName("dependencyPlanReport");
        var apply=new JButton("Apply reviewed dependencies");apply.setName("dependencyApply");var cancel=new JButton("Cancel");cancel.setName("dependencyCancel");
        var current=new AtomicReference<ExtensionDependencyPlan.Plan>();var accepted=new AtomicReference<ExtensionDependencyPlan.Plan>();
        Runnable refresh=()->{var value=plan.apply(optional.isSelected());current.set(value);report.setText(value.report());report.setCaretPosition(0);apply.setEnabled(value.applicable());};
        optional.addActionListener(e->refresh.run());apply.addActionListener(e->{if(current.get()!=null&&current.get().applicable()){accepted.set(current.get());dialog.dispose();}});cancel.addActionListener(e->dialog.dispose());
        var buttons=new JPanel(new GridLayout(1,2,px(8),0));buttons.add(apply);buttons.add(cancel);
        var panel=new JPanel(new BorderLayout(0,px(8)));panel.setBorder(BorderFactory.createEmptyBorder(px(12),px(12),px(12),px(12)));panel.add(optional,BorderLayout.NORTH);panel.add(new JScrollPane(report),BorderLayout.CENTER);panel.add(buttons,BorderLayout.SOUTH);
        dialog.setContentPane(panel);dialog.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);dialog.setSize(px(760),px(500));dialog.setMinimumSize(new Dimension(px(460),px(320)));dialog.setLocationRelativeTo(owner);
        dialog.getRootPane().getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_ESCAPE,0),"cancelPlan");
        dialog.getRootPane().getActionMap().put("cancelPlan",new AbstractAction(){public void actionPerformed(java.awt.event.ActionEvent e){dialog.dispose();}});
        refresh.run();dialog.setVisible(true);return accepted.get();
    }
}
