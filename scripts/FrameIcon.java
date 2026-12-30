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
        if (args[1].endsWith(".ico")) { writeIco(new File(args[1])); return; }
        ImageIO.write(paint(size), "png", new File(args[1]));
    }
    private static BufferedImage paint(int size) {
        var image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        var graphics = image.createGraphics();
        new Glyph("brand", size).paintIcon(new javax.swing.JLabel(), graphics, 0, 0);
        graphics.dispose();
        return image;
    }
    private static void writeIco(File file) throws Exception {
        int[] sizes = {16, 24, 32, 48, 64, 256};
        var images = new java.util.ArrayList<byte[]>();
        for (int size : sizes) {
            var stream = new java.io.ByteArrayOutputStream();
            ImageIO.write(paint(size), "png", stream);
            images.add(stream.toByteArray());
        }
        try (var out = new java.io.DataOutputStream(new java.io.BufferedOutputStream(new java.io.FileOutputStream(file)))) {
            out.writeShort(Short.reverseBytes((short)0));
            out.writeShort(Short.reverseBytes((short)1));
            out.writeShort(Short.reverseBytes((short)sizes.length));
            int offset = 6 + 16 * sizes.length;
            for (int i=0;i<sizes.length;i++) {
                out.writeByte(sizes[i] == 256 ? 0 : sizes[i]); out.writeByte(sizes[i] == 256 ? 0 : sizes[i]);
                out.writeByte(0); out.writeByte(0);
                out.writeShort(Short.reverseBytes((short)1)); out.writeShort(Short.reverseBytes((short)32));
                out.writeInt(Integer.reverseBytes(images.get(i).length)); out.writeInt(Integer.reverseBytes(offset));
                offset += images.get(i).length;
            }
            for (byte[] image : images) out.write(image);
        }
    }
}