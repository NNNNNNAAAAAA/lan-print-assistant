package cn.lanprint.assistant;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.Arrays;

/** Generate files only, for decoding with a local PCL interpreter. */
public class LegacySample {
    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]);
        for (int version = 5; version <= 6; version++) for (int side = 0; side < 3; side++) {
            try (OutputStream out = new BufferedOutputStream(new FileOutputStream(
                    new File(dir,"sample-" + version + "-" + side + ".pcl")))) {
                LegacyRaster writer = new LegacyRaster(out,version == 6,true,0,side,2480,3508);
                byte[] line = new byte[2480];
                for (int p = 0; p < 2; p++) {
                    writer.page(p);
                    for (int y = 0; y < 3508; y++) {
                        Arrays.fill(line,(byte)255);
                        if (y >= 300 && y < 600) Arrays.fill(line,300 + 300*p,900 + 300*p,(byte)0);
                        if (y >= 2800 && y < 3000) Arrays.fill(line,1200,1800,(byte)127);
                        writer.row(line,y);
                    }
                    writer.endPage();
                }
                writer.finish();
            }
        }
    }
}
