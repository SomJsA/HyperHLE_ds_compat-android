package org.touchhle.android;
import java.io.*;
import java.util.zip.*;

public class MarkerTexturesTest {
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    static void reject(File root, byte[] bytes) throws Exception {
        try { MarkerTextures.install(root, new ByteArrayInputStream(bytes)); throw new AssertionError(); }
        catch(IOException expected) {}
    }
    public static void main(String[] args) throws Exception {
        File root = new File(args[0]);
        check(root.mkdirs());
        check(MarkerTextures.tier(root, 2) == null);
        reject(root, new byte[]{1,2,3});
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bytes)) {
            z.putNextEntry(new ZipEntry("../bad"));
            z.write(0);
        }
        reject(root,bytes.toByteArray());
        check(!new File(root.getParentFile(),"bad").exists());
        if (args.length > 1) {
            try(InputStream in = new FileInputStream(args[1])) { MarkerTextures.install(root,in); }
            reject(root, new byte[0]);
            for(int n : MarkerTextures.TIERS) {
                File tier = MarkerTextures.tier(root,n);
                check(tier != null);
                System.out.println(n + "x PNGs: " + (tier.list().length-1));
            }
            check(MarkerTextures.tier(root, 8) == null);
            File example = MarkerTextures.tier(root,2).listFiles((d,n)->n.endsWith(".png"))[0];
            File temp = new File(root,"tmp.png");
            check(example.renameTo(temp));
            check(MarkerTextures.tier(root,2)==null);
            check(temp.renameTo(example));
        }
        System.out.println("Marker validation passed");
    }
}
