package ch.framedev.ui;

import org.junit.jupiter.api.Test;
import javax.swing.JPanel;
import java.awt.event.KeyEvent;
import static org.junit.jupiter.api.Assertions.*;

class DoubleShiftGestureTest {
    final DoubleShiftGesture gesture=new DoubleShiftGesture();
    final JPanel source=new JPanel();
    boolean key(int id,int code,long when,int location){
        return gesture.accept(new KeyEvent(source,id,when,0,code,KeyEvent.CHAR_UNDEFINED,location));
    }
    boolean press(long t){return key(KeyEvent.KEY_PRESSED,KeyEvent.VK_SHIFT,t,KeyEvent.KEY_LOCATION_LEFT);}
    boolean release(long t){return key(KeyEvent.KEY_RELEASED,KeyEvent.VK_SHIFT,t,KeyEvent.KEY_LOCATION_LEFT);}
    @Test void repeatedPressesAndLongHoldAreNotTwoTaps(){
        assertFalse(press(1000));for(int i=1;i<30;i++)assertFalse(press(1000+i*30));assertFalse(release(2000));
        assertFalse(press(2100));assertFalse(release(2150));
        assertFalse(press(2200));assertTrue(release(2250));
    }
    @Test void twoSeparateShortTapsTriggerOnce(){
        assertFalse(press(1000));assertFalse(release(1050));assertFalse(press(1100));assertTrue(release(1150));
        assertFalse(press(1200));assertFalse(release(1250));
    }
    @Test void chordAndFocusResetInvalidateGesture(){
        assertFalse(press(1000));assertFalse(key(KeyEvent.KEY_PRESSED,KeyEvent.VK_A,1010,KeyEvent.KEY_LOCATION_STANDARD));assertFalse(release(1020));
        assertFalse(press(1100));assertFalse(release(1150));gesture.reset();assertFalse(press(1200));assertFalse(release(1250));
        assertFalse(press(2000));assertFalse(release(2050));
    }
}