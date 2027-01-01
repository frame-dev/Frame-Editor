package ch.framedev.theme;

import javax.swing.*;
import javax.swing.plaf.ColorUIResource;
import java.awt.*;

/** Semantic chrome colors derived from the selected palette, never written back to theme YAML. */
public final class ThemePalette {
    private ThemePalette(){}
    public static Color mix(Color from,Color to,double weight){
        double w=Math.clamp(weight,0,1);
        return new Color((int)Math.round(from.getRed()*(1-w)+to.getRed()*w),
                (int)Math.round(from.getGreen()*(1-w)+to.getGreen()*w),
                (int)Math.round(from.getBlue()*(1-w)+to.getBlue()*w));
    }
    public static double contrast(Color foreground,Color background){
        double f=luminance(foreground),b=luminance(background);
        return (Math.max(f,b)+.05)/(Math.min(f,b)+.05);
    }
    private static double luminance(Color c){
        return .2126*linear(c.getRed())+.7152*linear(c.getGreen())+.0722*linear(c.getBlue());
    }
    private static double linear(int value){
        double s=value/255.;return s<=.04045?s/12.92:Math.pow((s+.055)/1.055,2.4);
    }
    public static Color readable(Color preferred,Color background){
        return contrasting(preferred,background,4.5);
    }
    public static Color contrasting(Color preferred,Color background,double minimum){
        if(preferred==null)preferred=Color.GRAY;
        if(background==null||contrast(preferred,background)>=minimum)return preferred;
        Color target=contrast(Color.WHITE,background)>contrast(Color.BLACK,background)?Color.WHITE:Color.BLACK;
        for(int step=1;step<=20;step++){
            Color candidate=mix(preferred,target,step/20.);
            if(contrast(candidate,background)>=minimum)return candidate;
        }
        return target;
    }
    public static Color ui(String key,Color fallback){
        Color value=UIManager.getColor(key);
        return value==null?fallback:value;
    }
    public static Color surface(){return ui("Panel.background",Color.WHITE);}
    public static Color foreground(){return ui("Panel.foreground",Color.BLACK);}
    public static Color muted(Color background){return readable(ui("Frame.muted",foreground()),background);}
    public static Color outline(Color background){return contrasting(ui("Component.borderColor",foreground()),background,3.0);}
    static void put(String key,Color color){UIManager.put(key,new ColorUIResource(color));}
}