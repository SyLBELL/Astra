package com.astra.app.nat;
public class Native {
    static { System.loadLibrary("astra_native"); }
    public native double[] astroBodyAltAz(int body, double jd, double lat, double lon, double ra, double dec);
    public native double[] astroCrossings(int body, double ra, double dec, double lat, double lon, double jd0, double jd1, double altDeg);
    public native double[] astroMoonInfo(double jd);
    public native int[] probeDng(String path, int[] fb);
    public native int buildMaster(String[] paths, int kind, String bias, String out, int[] geom, int threads);
    public native String stackRun(String[] paths, int[] geom, int[] ints, float[] floats, String dark, String flat, String bias, String regCache, String outTiff, String outPreview);
    public native String trailStack(String[] paths, int[] geom, int[] ints, float[] floats, String dark, String outMax, String outMean);
    public native String trailFinish(String maxPath, String meanPath, int[] ints, float[] floats, String outTiff, String outPreview);
    public native int[] readPreview(String path);
    public native int progress();
    public native String stage();
    public native void cancel(boolean f);
    public native void pause(boolean f);
    public native void reset();
}
