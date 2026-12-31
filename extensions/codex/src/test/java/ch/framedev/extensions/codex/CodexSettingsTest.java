package ch.framedev.extensions.codex;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.*;
import javax.swing.*;
import java.awt.*;
import java.util.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class CodexSettingsTest {
    @Test void optionsAreTakenFromReportedModelAndOnlyEffortChangesTurn(){
        var page=JsonParser.parseString("""
                {"data":[{"model":"fixture","displayName":"Fixture","defaultReasoningEffort":"high",
                "supportedReasoningEfforts":[{"reasoningEffort":"low","description":"Fast"},
                {"reasoningEffort":"high","description":"Thorough"},{"reasoningEffort":"low","description":"duplicate"},
                {"reasoningEffort":"bad\\nvalue"}]},{"model":"basic","displayName":"Basic"}]}
                """).getAsJsonObject();
        var choices=CodexModels.parse(page);assertEquals(2,choices.size());
        var choice=choices.getFirst();assertEquals("high",choice.defaultEffort());
        assertEquals(List.of("low","high"),choice.efforts().stream().map(CodexModels.Effort::id).toList());
        assertEquals("high",choice.supportedEffort("high"));assertEquals("",choice.supportedEffort("unsupported"));
        assertEquals("",choices.getLast().supportedEffort("high"));assertEquals("",CodexModels.AUTO.supportedEffort("high"));
        var params=new LinkedHashMap<>(CodexProcess.turnParams("thread","fixture",choice.supportedEffort("high")));
        assertEquals("high",params.remove("effort"));assertEquals(CodexProcess.turnParams("thread","fixture"),params);
        assertFalse(CodexProcess.turnParams("thread","fixture",choice.supportedEffort("unsupported")).containsKey("effort"));
    }
    @Test void themedSettingsOnlyExposesSupportedControlsAndNeverGrantsAccess(){
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        assertDoesNotThrow(()->CodexCancellationTest.edt(()->{
            var events=new ArrayList<String>();var owner=new JFrame("settings fixture");
            var dialog=new CodexSettingsDialog(owner,new CodexSettingsDialog.Listener(){
                public void action(CodexSettingsDialog.Action action){events.add(action.name());}
                public void model(String id){events.add("model="+id);}
                public void effort(String id){events.add("effort="+id);}
                public void zoom(int value){events.add("zoom="+value);}
                public void mode(boolean edit){events.add("edit="+edit);}
                public void access(boolean full){events.add("selection="+full);}
            });
            try{
                var model=new CodexModels.Choice("fixture","Fixture",List.of(new CodexModels.Effort("high","Thorough")),"high");
                dialog.update(new CodexSettingsDialog.State(false,false,true,true,"Offline","Automatic",List.of(),"","",100,false,false));
                dialog.setVisible(true);
                assertEquals(4,((JTabbedPane)find(dialog,"codexSettingsTabs")).getTabCount());
                assertTrue(find(dialog,"codexSettingsCONNECT").isEnabled());assertFalse(find(dialog,"codexSettingsLOGIN").isEnabled());
                assertFalse(find(dialog,"codexSettingsEffort").isEnabled());assertTrue(find(dialog,"codexSettingsAccess").isEnabled());
                assertTrue(events.isEmpty(),"updating controls must not execute actions");
                ((JButton)find(dialog,"codexSettingsCONNECT")).doClick(0);assertEquals(List.of("CONNECT"),events);events.clear();
                dialog.update(new CodexSettingsDialog.State(true,true,true,true,"Signed in","Verified fixture",List.of(model),"fixture","",100,true,false));
                var choice=(JComboBox<?>)find(dialog,"codexSettingsEffort");assertTrue(choice.isEnabled());assertEquals(2,choice.getItemCount());
                assertEquals(CodexModels.AUTO_EFFORT,choice.getSelectedItem());
                choice.setSelectedIndex(1);assertEquals(List.of("effort=high"),events);events.clear();
                var access=(JComboBox<?>)find(dialog,"codexSettingsAccess");assertTrue(access.isEnabled());
                access.setSelectedIndex(1);assertEquals(List.of("selection=true"),events,"a preference only; no protocol, account or access-grant action");
                events.clear();
                ((JSlider)find(dialog,"codexSettingsZoom")).setValue(140);assertEquals(List.of("zoom=140"),events);
                dialog.update(new CodexSettingsDialog.State(true,true,false,true,"Working","Verified fixture",List.of(model),"fixture","high",140,true,true));
                assertFalse(find(dialog,"codexSettingsAccess").isEnabled());assertFalse(find(dialog,"codexSettingsEffort").isEnabled());
            }finally{dialog.dispose();owner.dispose();}return null;
        }));
    }
    @Test void actualExtensionHeaderOpensDedicatedSettings(){
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        assertDoesNotThrow(()->CodexCancellationTest.edt(()->{
            var extension=new CodexExtension();var owner=new JFrame("Codex fixture");
            CodexCancellationTest.invoke(extension,"build");var panel=(JPanel)CodexCancellationTest.field(extension,"panel");
            owner.setContentPane(panel);owner.setSize(445,1000);owner.setVisible(true);
            try{
                ((JButton)find(panel,"codexSettings")).doClick(0);
                var dialog=(CodexSettingsDialog)CodexCancellationTest.field(extension,"settings");
                assertTrue(dialog.isShowing());assertTrue(find(dialog,"codexSettingsCONNECT").isEnabled());
                assertTrue(find(dialog,"codexSettingsAccess").isEnabled());
                ((JSlider)find(dialog,"codexSettingsZoom")).setValue(130);
                assertEquals(130,CodexCancellationTest.field(extension,"chatZoom"));
            }finally{extension.close();owner.dispose();}return null;
        }));
    }
    private static Component find(Container parent,String name){
        for(Component c:parent.getComponents()){
            if(name.equals(c.getName()))return c;
            if(c instanceof Container child){var result=find(child,name);if(result!=null)return result;}
        }
        return null;
    }
}
