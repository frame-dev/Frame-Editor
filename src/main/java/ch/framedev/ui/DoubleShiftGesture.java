package ch.framedev.ui;

import java.awt.event.KeyEvent;

/** Detect two complete short Shift taps, not auto-repeat key-down events or chords. */
final class DoubleShiftGesture {
    private static final long MAX_TAP=350, MAX_GAP=350;
    private long pressed=-1, firstReleased=-1;
    private int location;
    private boolean invalid;

    void reset(){pressed=-1;firstReleased=-1;invalid=false;}
    boolean accept(KeyEvent event){
        int id=event.getID();
        if(id!=KeyEvent.KEY_PRESSED&&id!=KeyEvent.KEY_RELEASED)return false;
        if(event.getKeyCode()!=KeyEvent.VK_SHIFT){
            if(id==KeyEvent.KEY_PRESSED){firstReleased=-1;if(pressed>=0)invalid=true;}
            return false;
        }
        long now=event.getWhen();
        if(id==KeyEvent.KEY_PRESSED){
            if(pressed>=0){
                if(location!=event.getKeyLocation())invalid=true;
                return false;
            }
            pressed=now;location=event.getKeyLocation();
            invalid=event.isControlDown()||event.isAltDown()||event.isMetaDown()||event.isAltGraphDown();
            if(firstReleased>=0&&(now<firstReleased||now-firstReleased>MAX_GAP))firstReleased=-1;
            return false;
        }
        if(pressed<0)return false;
        long duration=now-pressed;
        boolean tap=!invalid&&location==event.getKeyLocation()&&duration>=0&&duration<=MAX_TAP;
        pressed=-1;invalid=false;
        if(!tap){firstReleased=-1;return false;}
        if(firstReleased>=0&&now>=firstReleased&&now-firstReleased<=MAX_GAP){firstReleased=-1;return true;}
        firstReleased=now;return false;
    }
}