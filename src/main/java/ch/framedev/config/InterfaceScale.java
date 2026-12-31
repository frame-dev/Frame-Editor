package ch.framedev.config;

import java.nio.file.Files;
import java.util.List;

/** Application-only UI scale over AWT's native per-display DPI; fixed for one JVM startup. */
public final class InterfaceScale {
    public static final String KEY="uiScalePercent";
    public static final List<Integer> STEPS=List.of(50,75,85,100,110,125,150,175,200);
    private static int active=100;
    private InterfaceScale(){}
    public static int configured(Object value){
        return value instanceof Integer number&&STEPS.contains(number)?number:100;
    }
    public static boolean valid(Object value){return value instanceof Integer number&&STEPS.contains(number);}
    public static int activePercent(){return active;}
    public static void initialize(){
        int percent=100;
        try{
            var path=Yaml.HOME.resolve("settings.yml");
            if(Files.isRegularFile(path))percent=configured(Yaml.read(path).data().get(KEY));
        }catch(Exception ignored){/* Recovery/default preferences remain usable. */}
        active=percent;
        // FlatLaf's user scale is separate from Java2D's native monitor/DPI transform.
        System.setProperty("flatlaf.uiScale",percent+"%");
        System.setProperty("flatlaf.uiScale.allowScaleDown","true");
    }
    public static int px(int logical){return Math.round(logical*active/100f);}
    public static float px(float logical){return logical*active/100f;}
    public static int unscale(int scaled){return Math.round(scaled*100f/active);}
}
