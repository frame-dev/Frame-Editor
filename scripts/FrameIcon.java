package ch.framedev.ui;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;
import javax.swing.UIManager;

class FrameIcon {
    public static void main(String[] args) throws Exception {
        UIManager.put("Component.accentColor", new Color(0x83aaff));
        UIManager.put("Frame.secondary", new Color(0xd390ed));
        UIManager.put("Frame.canvas", new Color(0x181b27));
        int size = Integer.parseInt(args[0]);
        var image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        new Glyph("brand", size).paintIcon(new javax.swing.JLabel(), graphics, 0, 0);
        graphics.dispose();
        ImageIO.write(image, "png", new File(args[1]));
    }
}
