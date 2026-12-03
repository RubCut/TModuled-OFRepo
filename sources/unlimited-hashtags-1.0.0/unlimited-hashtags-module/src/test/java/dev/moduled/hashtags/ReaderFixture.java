package dev.moduled.hashtags;

/** Unobfuscated names deliberately differ from the host: selection must use signatures. */
public class ReaderFixture {
    int calls;
    public static ReaderFixture singleton() { return new ReaderFixture(); }
    public boolean bool(int group, String key, boolean fallback, boolean sticky) { calls++; return true; }
    public boolean another(int group, int slot, String key, boolean fallback, boolean sticky) { calls++; return true; }
    public boolean simple(String key, boolean fallback) { calls++; return true; }
    public int integer(int group, int fallback, String key, boolean sticky) { calls++; return 5; }
    public int detailed(int group, int slot, int fallback, String key, boolean sticky) { return fallback; }
    public int number(int group, String key) { return 5; }
    public long longValue(int group, long fallback, String key, boolean sticky) { return fallback; }
    public float floatValue(int group, String key, boolean sticky, float fallback) { return fallback; }
    public double doubleValue(double fallback, int group, String key, boolean sticky) { return fallback; }
    public boolean twoKeys(String key, String extra) { return true; }
    public Object objectValue(String key, Object fallback) { return fallback; }
    public Boolean boxed(String key, boolean fallback) { return fallback; }
    public static boolean staticTrap(String key, boolean fallback) { return true; }

    public static class Renamed {
        public static Renamed otherSingletonName() { return new Renamed(); }
        public boolean b(int group, String key, boolean fallback, boolean sticky) { return true; }
        public int i(int group, int fallback, String key, boolean sticky) { return fallback; }
        public int j(int group, int slot, int fallback, String key, boolean sticky) { return fallback; }
        public int n(int group, String key) { return 5; }
        public long l(int group, long fallback, String key, boolean sticky) { return fallback; }
        public float f(int group, String key, boolean sticky, float fallback) { return fallback; }
        public double d(double fallback, int group, String key, boolean sticky) { return fallback; }
    }

    public static class Incomplete {
        public static Incomplete instance() { return new Incomplete(); }
        public boolean b(int group, String key, boolean fallback, boolean sticky) { return true; }
    }
}
