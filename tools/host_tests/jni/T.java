import com.astra.app.nat.Native;
import java.io.File;
import java.util.Arrays;
public class T {
    public static void main(String[] a) {
        Native n = new Native();
        double[] moon = n.astroMoonInfo(2461388.5);
        if (moon.length < 3 || !Double.isFinite(moon[0]) || moon[0] < 0 || moon[0] > 1) throw new AssertionError("Invalid moon data");
        System.out.println("moon illum " + moon[0] + " age " + moon[2]);
        double[] x = n.astroCrossings(0, 0, 0, -7.80, 110.37, 2461388.5, 2461389.5, -0.833);
        System.out.println("sun crossings " + x.length / 2);
        File[] fs = new File("/tmp/astra-tests/dng_be").listFiles((d, nm) -> nm.endsWith(".dng"));
        Arrays.sort(fs);
        String[] paths = new String[fs.length]; for (int i = 0; i < fs.length; i++) paths[i] = fs[i].getPath();
        int[] geom = {1200, 900, 1, 2, 0, 1, 64, 1023};
        int[] probe = n.probeDng(paths[0], geom);
        if (probe.length < 11 || probe[0] != 1 || probe[1] != geom[0] || probe[2] != geom[1]) throw new AssertionError("Invalid DNG probe");
        System.out.println("probe " + Arrays.toString(probe));
        String r = n.stackRun(paths, geom, new int[]{2, 1, 1, 1, 1, 0, 0, 0, 3, 150}, new float[]{3f, 0.4f, 0.02f, 1f}, "", "", "", "/tmp/astra-tests/jni_reg.txt", "/tmp/astra-tests/jni_out.tif", "/tmp/astra-tests/jni_out.prv");
        if (r.startsWith("ERROR")) throw new AssertionError(r);
        System.out.println("stack " + r.substring(0, Math.min(120, r.length())) + " progress=" + n.progress() + " stage=" + n.stage());
        int[] px = n.readPreview("/tmp/astra-tests/jni_out.prv");
        if (px.length < 3 || px[0] <= 0 || px[1] <= 0 || (long) px[0] * px[1] != px.length - 2) throw new AssertionError("Invalid preview");
        System.out.println("preview " + px[0] + "x" + px[1] + " pixels " + (px.length - 2));
        String trail = n.trailStack(paths, geom, new int[]{0, 1, 0, 2}, new float[]{0.97f, 0.7f}, "", "/tmp/astra-tests/j_max.f3", "/tmp/astra-tests/j_mean.f3");
        if (trail.startsWith("ERROR")) throw new AssertionError(trail);
        System.out.println("trail " + trail);
        String finish = n.trailFinish("/tmp/astra-tests/j_max.f3", "/tmp/astra-tests/j_mean.f3", new int[]{1, 1, 0, 1, 0}, new float[]{300, 225, 8, 60, 0, 0, 0, 0, 20, 1.2f, 1f}, "/tmp/astra-tests/j_out.tif", "/tmp/astra-tests/j_out.prv");
        if (finish.startsWith("ERROR")) throw new AssertionError(finish);
        System.out.println("finish " + finish);
    }
}
